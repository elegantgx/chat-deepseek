package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.net.Session
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.settings.SettingsRepository
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.di.AttachmentsDir
import com.elegantgx.deepseek.di.ClientLog
import com.elegantgx.deepseek.di.StagingDir
import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 一次「连上服务器」之后，界面与数据层之间唯一的那层接线。
 *
 * **为什么是进程级（`@Singleton`）而不是 ViewModel**：这里的 [ChatStore] 装着正在流的回复、
 * 在途的附件上传和草稿。网页端对应物是模块级 zustand 单例——切标签页、最小化窗口，流照跑。
 * 挂到 ViewModel 上等于把「网络流 + 上传」的寿命缩短到「某个导航目标还活着」：按一次返回键
 * （navigation-compose 会 clear 该目标的 ViewModel）流就被取消，助手消息停在半句、
 * 收尾没落盘（服务端没有副本），上传则可能已经落了文件却没记下 id。`LocalServer` 已经是
 * 同一个理由下的进程级单例（Activity 重建实测 5 次 onCreate，ipc 只拉起 1 次），这里沿用同一个判据。
 *
 * 边界刻意画死：只持有数据层的东西，**不持有 Context/Activity，也不存任何界面状态**
 * （焦点、滚动位置、哪个弹窗开着都留在 Compose 里），所以之后照设计稿重做界面碰不到它。
 *
 * 换服务器/换账号是**硬重置**（见产品文档 §3）：[closeCurrent] 取消整棵连接作用域（在途流与上传
 * 一起中止），再按新目标重建，不做多档案现场缓存。`chatState` 那条常驻流单独挂在 [appScope] 上，
 * 不会被重置连坐。
 */
@Singleton
class ChatRuntime @Inject constructor(
    private val local: LocalServer,
    private val sessions: SessionManager,
    private val profiles: ProfileStore,
    private val resolver: LocalTargetResolver,
    @AttachmentsDir private val localFiles: LocalFiles,
    @StagingDir private val stagingFiles: LocalFiles,
    /** 诊断日志落盘位置；写失败不影响任何流程（排查手段不该成为失败原因）。 */
    @ClientLog private val logFile: File,
) {

    /** 常驻作用域：只跑 `chatState` 的转发，连接怎么重置都不该把它一起杀掉。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(RuntimeState())

    /** 界面订阅的连接状态（登录中/需要登录/已就绪）。 */
    val state: StateFlow<RuntimeState> = _state.asStateFlow()

    private val _store = MutableStateFlow<ChatStore?>(null)

    /** 当前连接的状态层；没连上时是 null，动作类调用从这里拿。 */
    val store: StateFlow<ChatStore?> = _store.asStateFlow()

    /**
     * 当前连接的会话快照。界面只订阅这一条：换服务器时它自动切到新 store 的流，
     * 不需要界面自己记「现在订的是哪个 store」。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val chatState: StateFlow<ChatState> = _store
        .flatMapLatest { it?.state ?: flowOf(ChatState()) }
        .stateIn(appScope, SharingStarted.Eagerly, ChatState())

    /** 发送路径要同步读到的开关；登录后按服务端设置填一次。 */
    private val settingsFlow = MutableStateFlow(GenerationSettings())

    /** 每条连接一棵作用域：硬重置只 cancel 这一棵。 */
    private var connection: CoroutineScope? = null

    private val gate = Mutex()

    /**
     * 冷启动决策：有存活的凭据就恢复登录态，否则去登录页。
     *
     * 重复调用是安全的（Activity 重建、进程内 `am start` 再来一次）：已经 Ready 就直接返回，
     * 这正是把 store 放进程级换来的东西——重建不该重连、更不该重拉列表。
     */
    suspend fun boot() = withContext(Dispatchers.IO) {
        if (_state.value.phase == RuntimeState.Phase.Ready) {
            return@withContext
        }
        gate.withLock {
            if (_state.value.phase == RuntimeState.Phase.Ready || _state.value.busy) {
                return@withLock
            }
            attempt {
                log("boot：恢复登录态")
                val candidate = lastUsed() ?: run {
                    _state.update { it.copy(phase = RuntimeState.Phase.NeedsConnect) }
                    return@attempt
                }
                when (candidate.profile.kind) {
                    ServerProfile.Kind.LOCAL -> restoreLocal(candidate)
                    ServerProfile.Kind.REMOTE -> restoreRemote(candidate)
                }
            }
        }
    }

    /**
     * 连本机。顺序照着自检里验过的那条路：
     * 1. 数据目录还没 Owner 就先建（全新的 App 数据目录是空的，不建就永远登不进去）；
     * 2. 服务没跑就起（`listen` 用 `127.0.0.1:0`，端口每次由内核分配，所以地址只能问 ipc）；
     * 3. 数据面登录（cookie + CSRF 走 `/api/v1`）。
     *
     * 建 Owner 与「HTTP 登录」用的是同一组用户名密码，少一次输入：CLI 那条路也是建完就算登录态。
     */
    suspend fun connectLocal(username: String, password: String) = withContext(Dispatchers.IO) {
        gate.withLock {
            if (_state.value.busy) {
                return@withLock
            }
            attempt {
                // 校验放在 attempt 里面：入口抛异常会直接打死调用方的协程（表现为闪退），
                // 用户填错字段不该是崩溃，而是一句 error。
                val name = username.trim()
                require(name.isNotEmpty()) { "用户名不能为空" }
                require(password.isNotEmpty()) { "密码不能为空" }
                log("connectLocal：user=$name")
                closeCurrent()
                val ipc = local.client()
                val who = rpcResult(ipc.call("auth.whoami"))
                if (!who.optBoolean("initialized")) {
                    rpcResult(
                        ipc.call(
                            "auth.setup",
                            JSONObject().put("username", name).put("password", password),
                        ),
                    )
                }
                val target = startLocalService()
                    ?: throw IllegalStateException("本机服务没起来：ipc 没有回报监听地址")
                // 必须先有档案/账号这一行，CredentialStore.save 只更新已有行，不会替你建。
                seed(ProfileIds.LOCAL, ServerProfile.Kind.LOCAL, "本机", null, ProfileIds.OWNER, name)
                val session = sessions.login(target, ProfileIds.LOCAL, ProfileIds.OWNER, name, password)
                finish(target, ProfileIds.LOCAL, ProfileIds.OWNER, "本机", session)
            }
        }
    }

    /** 连远程：origin 由用户填、存档；App 不代管远程服务，只登录 + 用 API。 */
    suspend fun connectRemote(origin: String, username: String, password: String) =
        withContext(Dispatchers.IO) {
            gate.withLock {
                if (_state.value.busy) {
                    return@withLock
                }
                attempt {
                    log("connectRemote：origin=${origin.trim()}")
                    val canonical = normalizeOrigin(origin)
                    val name = username.trim()
                    require(name.isNotEmpty()) { "用户名不能为空" }
                    require(password.isNotEmpty()) { "密码不能为空" }
                    val host = URI(canonical).authority
                        ?: throw IllegalArgumentException("地址里没有主机名")
                    closeCurrent()
                    val target = ServerTarget.Remote(canonical)
                    val profileId = "remote:$host"
                    // 远程账号用用户名当 accountId：同一台服务器上换账号登录时不会互相覆盖凭据。
                    seed(profileId, ServerProfile.Kind.REMOTE, host, canonical, name, name)
                    val session = sessions.login(target, profileId, name, name, password)
                    finish(target, profileId, name, host, session)
                }
            }
        }

    /**
     * 退出登录：先掐断连接（流与上传一起停），再尽力通知服务端并清本地凭据。
     *
     * 档案/账号行故意保留：下次登录能预填用户名，Web 也是「退出不删账号」。
     */
    suspend fun logout() = withContext(Dispatchers.IO) {
        gate.withLock {
            if (_state.value.busy) {
                return@withLock
            }
            val current = _state.value
            // busy 必须盖住这次网络请求：否则用户趁「登出请求在飞」的空档点了连接，
            // 后到的 logout 会把这个账号刚写下的新 cookie 清掉（看起来像登录成功又被踢）。
            _state.update { it.copy(busy = true, error = null) }
            try {
                log("logout：profile=${current.profileId} account=${current.accountId}")
                closeCurrent()
                val target = current.target
                val profileId = current.profileId
                val accountId = current.accountId
                if (target != null && profileId != null && accountId != null) {
                    // 断网也别把用户卡在已登录里：本地凭据清掉才算真的退出。
                    runCatching { sessions.logout(target, profileId, accountId) }
                }
                _state.update {
                    it.copy(
                        phase = RuntimeState.Phase.NeedsConnect,
                        username = "",
                        hasApiKey = false,
                        serverLabel = "",
                        target = null,
                        profileId = null,
                        accountId = null,
                    )
                }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    // ---- 内部 ----

    /**
     * 统一的忙碌/失败包装：所有入口只在这里改 [RuntimeState.phase] 与 `error`，
     * 免得每个分支各写一套、总有漏掉 busy 的时候。
     */
    private suspend fun attempt(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("✗ ${explain(e)}")
            _state.update {
                it.copy(phase = RuntimeState.Phase.NeedsConnect, error = explain(e))
            }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    /** 杀掉当前连接：在途流、上传、草稿一起中止（硬重置的「硬」就在这里）。 */
    private fun closeCurrent() {
        _store.value = null
        connection?.cancel()
        connection = null
        settingsFlow.value = GenerationSettings()
    }

    private fun freshScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also { connection = it }

    private suspend fun restoreLocal(candidate: Candidate) {
        val target = startLocalService()
        if (target == null) {
            _state.update {
                it.copy(
                    phase = RuntimeState.Phase.NeedsConnect,
                    error = "本机服务没起来，请重新连接",
                )
            }
            return
        }
        val session = sessions.restore(target, candidate.profile.id, candidate.account.id)
        if (session == null) {
            log("restore：登录态已失效，回到连接页")
            _state.update {
                it.copy(phase = RuntimeState.Phase.NeedsConnect, error = "登录已过期，请重新登录")
            }
            return
        }
        finish(target, candidate.profile.id, candidate.account.id, "本机", session)
    }

    private suspend fun restoreRemote(candidate: Candidate) {
        val origin = candidate.profile.origin
        if (origin.isNullOrBlank()) {
            _state.update { it.copy(phase = RuntimeState.Phase.NeedsConnect) }
            return
        }
        val target = ServerTarget.Remote(origin)
        val session = sessions.restore(target, candidate.profile.id, candidate.account.id)
        if (session == null) {
            log("restore：登录态已失效，回到连接页")
            _state.update {
                it.copy(phase = RuntimeState.Phase.NeedsConnect, error = "登录已过期，请重新登录")
            }
            return
        }
        finish(target, candidate.profile.id, candidate.account.id, URI(origin).authority ?: origin, session)
    }

    /**
     * 起服务并拿到真实监听地址。已经 running 就不重启（重启会打断正在答的流）。
     *
     * `service.start` 在并发/已运行时可能报错，所以失败后以 `system.status` 为准再判一次，
     * 而不是把「已经起来了」误报成错误。
     */
    private suspend fun startLocalService(): ServerTarget? {
        val ipc = local.client()
        val service = rpcResult(ipc.call("system.status")).getJSONObject("service")
        if (service.optString("state") != "running") {
            runCatching { rpcResult(ipc.call("service.start")) }
        }
        // 真实地址只问这一个地方（端口每次启动都变），别在别处再读一次 status。
        return resolver.resolve()
    }

    /**
     * 连上之后的统一收尾：读设置 → 建 store → 拉会话列表 → 置 Ready。
     *
     * 顺序是有意的：**先 init 再发布**，界面不会先看到「已连接 + 空列表」再跳一下。
     * `init` 自己把失败吞成 `initError`，这里把它翻成异常，让用户看到原因而不是一个空列表。
     */
    private suspend fun finish(
        target: ServerTarget,
        profileId: String,
        accountId: String,
        label: String,
        session: Session,
    ) {
        closeCurrent()
        val api = sessions.client(target, profileId, accountId)
        val snapshot = SettingsRepository(api).load()
        val settings = GenerationSettings(
            thinking = snapshot.preferences.thinking,
            search = snapshot.preferences.search,
            locale = snapshot.preferences.locale ?: systemLocale(),
        )
        settingsFlow.value = settings
        val store = ChatStore(
            backend = ChatRepository(api),
            scope = freshScope(),
            replySource = ReplySource(api::streamMessage),
            settings = settingsFlow,
            ids = { UUID.randomUUID().toString() },
            uploads = FileUploader(api::uploadFile),
            localFiles = localFiles,
            stagingFiles = stagingFiles,
        )
        store.init()
        if (store.state.value.initError) {
            // 列表拉不回来就当没连上：留着一个没有列表的 store 只会让界面显示「0 条会话」，
            // 看起来像账号被清空（实际是网络/权限问题）。
            connection?.cancel()
            connection = null
            throw IllegalStateException("登录成功，但会话列表读不出来")
        }
        log("finish：$label ${target.baseUrl} user=${session.user.username} 会话=${store.state.value.sessions.size}")
        // 服务端给的用户名才是真相（Owner 可能被改名）；顺手记下「上次用的是这个账号」。
        rememberAccount(profileId, accountId, session.user.username)
        _store.value = store
        _state.update {
            it.copy(
                phase = RuntimeState.Phase.Ready,
                busy = false,
                error = null,
                serverLabel = label,
                username = session.user.username,
                hasApiKey = session.hasApiKey,
                settings = settings,
                target = target,
                profileId = profileId,
                accountId = accountId,
            )
        }
    }

    private fun seed(
        profileId: String,
        kind: ServerProfile.Kind,
        displayName: String,
        origin: String?,
        accountId: String,
        username: String,
    ) {
        profiles.update { book ->
            val existing = book.profile(profileId)
            val accounts = existing?.accounts.orEmpty()
            val next = if (accounts.any { it.id == accountId }) {
                accounts.map { if (it.id == accountId) it.copy(username = username) else it }
            } else {
                accounts + Account(id = accountId, username = username)
            }
            val profile = (existing ?: ServerProfile(profileId, kind, displayName)).copy(
                kind = kind,
                displayName = displayName,
                origin = origin,
                accounts = next,
                lastUsedAccountId = accountId,
            )
            book.copy(profiles = book.profiles.filterNot { it.id == profileId } + profile)
        }
    }

    private fun rememberAccount(profileId: String, accountId: String, username: String) {
        profiles.update { book ->
            book.copy(
                profiles = book.profiles.map { profile ->
                    if (profile.id != profileId) {
                        profile
                    } else {
                        profile.copy(
                            lastUsedAccountId = accountId,
                            accounts = profile.accounts.map { account ->
                                if (account.id == accountId) account.copy(username = username) else account
                            },
                        )
                    }
                },
            )
        }
    }

    /** 最近用过的、还有凭据的账号；同一时间只有一个（UI 不做多账号切换）。 */
    private fun lastUsed(): Candidate? = profiles.load().profiles
        .flatMap { profile ->
            profile.accounts
                .filter { it.credential != null }
                .map { Candidate(profile, it) }
        }
        .maxByOrNull { it.account.lastUsedAt }

    /**
     * 地址规范化：缺协议补 https；**明文 http 只允许回环**。
     * 明文远程会被网络安全策略直接拦掉（产品文档 §7），提前说清楚比让请求莫名失败好。
     */
    private fun normalizeOrigin(raw: String): String {
        val text = raw.trim().trimEnd('/')
        require(text.isNotEmpty()) { "远程地址不能为空" }
        val withScheme = if (text.startsWith("http://") || text.startsWith("https://")) {
            text
        } else {
            "https://$text"
        }
        val uri = runCatching { URI(withScheme) }.getOrElse { throw IllegalArgumentException("地址格式不对：$withScheme") }
        val host = uri.host
        require(!host.isNullOrBlank()) { "地址里没有主机名：$withScheme" }
        if (uri.scheme == "http") {
            // URI.getHost() 对 IPv6 会带方括号，两种写法都认。
            require(host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]") {
                "明文 HTTP 只允许本机回环，远程请用 https://"
            }
        }
        return withScheme
    }

    private fun systemLocale(): String = when (Locale.getDefault().language) {
        "en" -> "en-US"
        else -> "zh-CN"
    }

    /** 追加一行诊断日志；超过 64 KB 就清空重来（不做轮转，排查只需要最近一段）。 */
    private fun log(line: String) {
        runCatching {
            if (logFile.length() > LOG_LIMIT) {
                logFile.writeText("")
            }
            logFile.appendText("[runtime] $line\n")
        }
    }

    private fun explain(e: Throwable): String = when (e) {
        is ApiException ->
            if (e.isNetwork) e.message ?: "连不上服务器" else e.message ?: "请求失败（${e.status}）"
        is IllegalArgumentException -> e.message ?: "参数不对"
        else -> "${e.javaClass.simpleName}: ${e.message ?: "未知错误"}"
    }

    private data class Candidate(val profile: ServerProfile, val account: Account)

    private object ProfileIds {
        const val LOCAL = "local"
        const val OWNER = "owner"
    }

    private companion object {
        const val LOG_LIMIT = 64 * 1024L
    }
}
