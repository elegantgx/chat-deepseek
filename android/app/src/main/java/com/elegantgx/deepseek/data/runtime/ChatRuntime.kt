package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.admin.AdminResult
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.admin.RestoreOutcome
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.connection.BootOutcome
import com.elegantgx.deepseek.data.connection.ConnectionPort
import com.elegantgx.deepseek.data.connection.IpcFacts
import com.elegantgx.deepseek.data.connection.LoginOutcome
import com.elegantgx.deepseek.data.connection.ProbeOutcome
import com.elegantgx.deepseek.data.connection.ServeEntry
import com.elegantgx.deepseek.data.connection.Server
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.files.ScalingFileUploader
import com.elegantgx.deepseek.data.history.ExportedArchive
import com.elegantgx.deepseek.data.history.FIXED_TEXT_RESOLVER
import com.elegantgx.deepseek.data.history.FileZipSource
import com.elegantgx.deepseek.data.history.ResolveText
import com.elegantgx.deepseek.data.history.ImportProgress
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.net.Session
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileBook
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import com.elegantgx.deepseek.data.text.logText
import com.elegantgx.deepseek.data.text.requireUi
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.data.settings.SettingsRepository
import com.elegantgx.deepseek.data.settings.SettingsSnapshot
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.di.AttachmentsDir
import com.elegantgx.deepseek.di.ClientLog
import com.elegantgx.deepseek.di.StagingDir
import com.elegantgx.deepseek.ipc.IpcError
import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 连接层的**执行器**：所有会摸进程、摸网络、摸磁盘的动作都在这里，
 * 但「什么时候该做」不在这里——那由 [com.elegantgx.deepseek.data.connection.ConnectionMachine]
 * 的出口表和命令表决定，两者都是纯函数、都有测试。
 *
 * 为什么这层还是进程级（`@Singleton`）而不是 ViewModel：这里的 [ChatStore] 装着正在流的回复、
 * 在途的附件上传和草稿。网页端对应物是模块级 zustand 单例——切标签页、最小化窗口，流照跑。
 * 挂到 ViewModel 上等于把「网络流 + 上传」的寿命缩短到「某个导航目标还活着」：按一次返回键
 * （navigation-compose 会 clear 该目标的 ViewModel）流就被取消，助手消息停在半句、
 * 收尾没落盘（服务端没有副本），上传则可能已经落了文件却没记下 id。`LocalServer` 已经是
 * 同一个理由下的进程级单例（Activity 重建实测 5 次 onCreate，ipc 只拉起 1 次），这里沿用同一个判据。
 *
 * 边界：只持有数据层的东西，不持有 Context/Activity，也不存任何界面状态
 * （焦点、滚动位置、哪个弹窗开着都留在 Compose 里）。
 *
 * 换服务器/换账号是**硬重置**（见产品文档 §3）：[closeCurrent] 取消整棵连接作用域
 * （在途流与上传一起中止），再按新目标重建，不做多档案现场缓存。`chatState` 那条常驻流
 * 单独挂在 [appScope] 上，不会被重置连坐。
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
    private val admin: LocalAdmin,
) : ConnectionPort {

    /** 常驻作用域：只跑 `chatState` 的转发，连接怎么重置都不该把它一起杀掉。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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

    /** 「现在连着谁」的记账。不是界面状态，随 store 同生共死；聊天页页头与发送路径要读。 */
    private val _info = MutableStateFlow(ConnectionInfo())

    val info: StateFlow<ConnectionInfo> = _info.asStateFlow()

    /** 发送路径要同步读到的开关；登录后按服务端设置填一次。 */
    private val settingsFlow = MutableStateFlow(GenerationSettings())

    /**
     * 当前账号的设置通道。和 [store] 同生共死：换服务器/登出后置空，
     * 界面再点「保存」只会得到一句「还没连上服务器」，而不是把设置写进上一个账号。
     */
    private var settingsRepo: SettingsRepository? = null
    private var apiClient: ApiClient? = null

    /** 每条连接一棵作用域：硬重置只 cancel 这一棵。 */
    private var connection: CoroutineScope? = null

    /**
     * 06 创建完 Owner 之后、09 启动服务之前要用的那组凭据。
     *
     * 为什么必须记在内存里：建 Owner 走的是 ipc（`auth.setup`），它不会给数据面留下 cookie；
     * 而登录 `/api/v1` 必须等 `serve` 起来、拿到动态端口之后才能发。中间隔着 08、09 两屏，
     * 用户不会再输一次密码。兑现一次就清空，不落盘、不进 `UiState`。
     */
    private var pendingOwner: Credentials? = null

    // ---- ConnectionPort：执行器本体 ----

    override suspend fun boot(): BootOutcome = withContext(Dispatchers.IO) {
        // 启动只打一份「磁盘上有什么」，排查「登录态没了」时第一眼要能分清
        // 「档案本被清空」和「有账号但凭据失效」——否则两种都长成「让我重新登录」。
        val book = profiles.load()
        log("boot：恢复登录态（档案 ${book.profiles.size} 个）")
        // 选的是「上次用过的那台」，**不看它还有没有 cookie**：登出只清当前服务器的凭据，
        // 这台仍然是用户最后在用的；下一台哪怕还有凭据也不能顶上来（否则冷启动会悄悄换服务器）。
        val candidate = pickLastUsed(book)
        if (candidate == null) {
            return@withContext if (book.profiles.isEmpty()) {
                log("boot：档案本是空的")
                BootOutcome.NoProfile
            } else {
                log("boot：有档案，但没有账号")
                BootOutcome.NoCredential
            }
        }
        log(
            "boot：候选 ${candidate.profile.kind} ${candidate.profile.id}/${candidate.account.id}" +
                "（凭据有效=${candidate.account.hasLiveCredential()}）",
        )
        // 兜底：不管是哪条分支抛出来的（以前远程 openStore 抛 IOException 会一路冒到
        // 执行器的 `Effect.Boot` 兜底，被画成 05「本机启动失败」），按候选的服务器类型
        // 翻成对应的事实，至少不会把远程失败说成本机失败。
        try {
            when (candidate.profile.kind) {
                ServerProfile.Kind.LOCAL -> bootLocal(candidate)
                ServerProfile.Kind.REMOTE -> bootRemote(candidate)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("✗ 冷启动异常（${candidate.profile.kind}）：${explain(e)}")
            when (candidate.profile.kind) {
                ServerProfile.Kind.LOCAL -> BootOutcome.IpcFailed
                ServerProfile.Kind.REMOTE -> BootOutcome.NetworkFailed(
                    Server.Remote(candidate.profile.origin.orEmpty()),
                )
            }
        }
    }

    /**
     * 进入本机：起 ipc 问清事实；**服务在跑就顺手把数据面会话恢复出来**。
     *
     * 为什么不能只问 ipc：`auth.whoami` 的 `authenticated` 是控制面的登录态，聊天用的是
     * `/api/v1` 的 cookie，两套 token 互不通用。拿它当「登录了没」，切回本机就永远被赶去 46。
     * 这里问的是「磁盘上的会话还能不能用」，能用就说明这台拿来就能聊。
     */
    override suspend fun startIpc(): IpcFacts? = withContext(Dispatchers.IO) {
        // ipc 本身起不来才算「进不了本机」；后面的会话恢复失败只说明「要重新登录」，
        // 别把两种失败都画成 05。
        val facts = try {
            ipcFacts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("✗ ipc：${explain(e)}")
            return@withContext null
        }
        if (!facts.initialized || !facts.serveRunning) {
            return@withContext facts
        }
        // 已经连着本机（比如从设置里点回选服务器又选本机）：别为了一次探测
        // 把正在流的 store 拆掉重建。
        if (_store.value != null && _info.value.target is ServerTarget.Local) {
            return@withContext facts.copy(sessionReady = true)
        }
        val ready = try {
            val target = resolver.resolve()
            val accountId = lastLocalAccountId()
            if (target == null || accountId == null) {
                false
            } else {
                val session = restoreSession(target, ProfileIds.LOCAL, accountId)
                session != null &&
                    openStore(target, ProfileIds.LOCAL, accountId, UiText.res(R.string.android_local), session)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("✗ 恢复本机会话：${explain(e)}")
            false
        }
        facts.copy(sessionReady = ready)
    }

    override suspend fun closeLocal() = withContext(Dispatchers.IO) {
        val hadIpc = local.peek() != null
        val stopped = stopServeQuietly()
        runCatching { local.close() }
        closeCurrent()
        // 「离开本机时服务真的停了」是产品文档 §8.1 的不变量之一，静默就等于没验过。
        log("closeLocal：serve 已停=$stopped，ipc=$hadIpc")
        Unit
    }

    /**
     * 首次使用的头两步。目录由 DI 的 `mkdirs()` 建好，库是 ipc 第一次打开数据目录时建的，
     * 所以「能问到 `auth.whoami`」就是这两步都成了——不需要另造一个初始化 RPC。
     */
    override suspend fun initLocalData(): Boolean = withContext(Dispatchers.IO) {
        try {
            ipcFacts()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("✗ 初始化：${explain(e)}")
            false
        }
    }

    override suspend fun createOwner(username: String, password: String): LoginOutcome =
        withContext(Dispatchers.IO) {
            guard {
                val name = username.trim()
                requireUi(name.isNotEmpty(), UiText.res(R.string.android_username_empty))
                requireUi(password.isNotEmpty(), UiText.res(R.string.android_password_empty))
                log("createOwner：user=$name")
                closeCurrent()
                val ipc = local.client()
                rpcResult(
                    ipc.call(
                        "auth.setup",
                        JSONObject().put("username", name).put("password", password),
                    ),
                )
                // auth.setup 的响应没有 user.id；先问一次 account.list 的 self。
                // 拿不到也照样进 09：09 的 HTTP 登录会用真实 user.id 补档案，
                // 这里不再为「暂时不知道 ID」造占位槽。
                val accountId = runCatching { selfAccountId(ipc) }.getOrNull()
                if (accountId != null) {
                    seed(ProfileIds.LOCAL, ServerProfile.Kind.LOCAL, "本机", null, accountId, name)
                }
                // 真正登录要等 serve 起来；这组凭据留给 09 的「启动服务」兑现。
                pendingOwner = Credentials(name, password)
                LoginOutcome.Ok
            }
        }

    override suspend fun startServe(): ServeEntry = withContext(Dispatchers.IO) {
        enterLocal(restart = false)
    }

    override suspend fun restartServe(): ServeEntry = withContext(Dispatchers.IO) {
        enterLocal(restart = true)
    }

    /**
     * 24 屏的「恢复并重启」：停 serve → 用备份替换数据目录 → 重钉 `:0` → 重新起 serve。
     *
     * 为什么恢复不能只调一次 `backup.restore`：那条 RPC 要求服务停着，而「恢复并重启」
     * 结束时服务又该是跑着的。中间还必须在起服务前把 `listen` 重钉成 `:0`——备份里的
     * `config.json` 可能是旧的固定端口，直接起会和别的程序抢，也违背本机只监听回环的约束。
     *
     * 失败时按「服务还在不在跑」分流：还在跑就保留现场（24 贴红字），已经停了就关掉旧 store，
     * 由界面落 09。不能让 24 显示「运行中」而服务其实已经倒了。
     */
    suspend fun restoreBackupAndRestart(file: String): RestoreOutcome = withContext(Dispatchers.IO) {
        log("restore：$file")
        val ipc = runCatching { local.client() }.getOrNull()
        try {
            // 先停服务再恢复；不在这里 closeCurrent，失败且服务没停时旧 store 还能用。
            stopServeQuietly()
            when (val restored = admin.restoreBackup(file)) {
                is AdminResult.Failed -> {
                    val running = ipc?.let { serviceRunning(it) } ?: false
                    if (!running) closeCurrent()
                    log("✗ 恢复备份：${restored.message}（serve 在跑=$running）")
                    RestoreOutcome.Failed(restored.message, running)
                }
                is AdminResult.Ok -> {
                    closeCurrent()
                    local.pinEphemeralListen()
                    when (enterLocal(restart = false)) {
                        ServeEntry.Started -> RestoreOutcome.Started
                        ServeEntry.NeedLogin -> RestoreOutcome.NeedLogin
                        ServeEntry.Failed -> RestoreOutcome.Failed(
                            UiText.res(R.string.android_backup_restored_serve_failed),
                            false,
                        )
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 界面直接调这个方法，异常不能漏出去打死协程（表现为闪退）。
            val running = ipc?.let { runCatching { serviceRunning(it) }.getOrDefault(false) } ?: false
            if (!running) closeCurrent()
            log("✗ 恢复备份异常：${explain(e)}（serve 在跑=$running）")
            RestoreOutcome.Failed(UiText.raw(explain(e)), running)
        }
    }

    override suspend fun stopServe(): Boolean = withContext(Dispatchers.IO) {
        val stopped = runCatching {
            val ipc = local.client()
            if (serviceRunning(ipc)) rpcResult(ipc.call("service.stop"))
            true
        }.getOrElse {
            log("✗ service.stop：${explain(it)}")
            false
        }
        // 端口随进程消失，继续拿着旧 store 只会发到死人身上。
        closeCurrent()
        stopped
    }

    override suspend fun probe(origin: String): ProbeOutcome = withContext(Dispatchers.IO) {
        val canonical = runCatching { normalizeOrigin(origin) }.getOrElse {
            log("✗ 探测地址：${explain(it)}")
            return@withContext ProbeOutcome.Failed
        }
        val started = System.nanoTime()
        val ok = runCatching { sessions.probe(ServerTarget.Remote(canonical)) }.getOrElse {
            log("✗ 探测 $canonical 失败（${elapsedMs(started)}ms）：${explain(it)}")
            return@withContext ProbeOutcome.Failed
        }
        log("探测 $canonical：${if (ok) "通" else "不通"}（${elapsedMs(started)}ms）")
        if (ok) ProbeOutcome.Ok else ProbeOutcome.Failed
    }

    override suspend fun login(server: Server, username: String, password: String): LoginOutcome =
        withContext(Dispatchers.IO) {
            guard {
                val name = username.trim()
                requireUi(name.isNotEmpty(), UiText.res(R.string.android_username_empty))
                requireUi(password.isNotEmpty(), UiText.res(R.string.android_password_empty))
                when (server) {
                    Server.Local ->
                        // 46 只在服务已经跑起来时出现；走到 false 说明服务中途倒了，
                        // 或者登录成功了但会话列表读不出来——两种都该让用户知道是服务的问题。
                        requireUi(
                            loginLocal(name, password),
                            UiText.res(R.string.android_local_service_no_response),
                        )
                    is Server.Remote -> loginRemote(server.origin, name, password)
                }
                LoginOutcome.Ok
            }
        }

    override suspend fun closeSession() = withContext(Dispatchers.IO) {
        closeCurrent()
        Unit
    }

    override suspend fun logout() = withContext(Dispatchers.IO) {
        val current = _info.value
        log("logout：profile=${current.profileId} account=${current.accountId}")
        closeCurrent()
        stopServeQuietly()
        // Android 上 ipc 退出不再删会话文件（登录态跟着数据目录走），
        // 所以「退出登录」必须显式吊销管理面，否则文件里的 token 还能再用 12 小时。
        // 先 peek：在远程上退出登录不该顺手拉起一个本机 ipc；本地失联时 client() 会换一个，
        // 让新 ipc 读文件把旧会话吊销掉。
        if (local.peek() != null) {
            runCatching { rpcResult(local.client().call("auth.logout")) }
        }
        runCatching { local.close() }
        val target = current.target
        val profileId = current.profileId
        val accountId = current.accountId
        if (target != null && profileId != null && accountId != null) {
            // 断网也别把用户卡在已登录里：本地凭据清掉才算真的退出。
            runCatching { sessions.logout(target, profileId, accountId) }
        }
        pendingOwner = null
        _info.value = ConnectionInfo()
        Unit
    }

    // ---- 账号与设置（13 / 27–36 用）----

    /**
     * 基于**服务端当前值**改偏好再整包写回。
     *
     * 不能拿界面手上那份直接 PUT：`preferences` 是整包替换，Web 写的 `location`、
     * `ttsVoice` 这些 Android 不认识的键会被一起抹掉。先 load 再改，未知键才留得住。
     */
    suspend fun updatePreferences(update: (Preferences) -> Preferences): Preferences =
        withContext(Dispatchers.IO) {
            val repo = requireSettings()
            val saved = repo.save(update(repo.load().preferences))
            applySettings(saved)
            saved.preferences
        }

    /**
     * 改用户名：服务端成功后同步本机记账（界面显示 + 下次冷启动的账号名）。
     * 返回服务端确认后的名字（已去首尾空白）。
     */
    suspend fun changeUsername(username: String): String = withContext(Dispatchers.IO) {
        val name = username.trim()
        requireApi().changeUsername(name)
        val info = _info.value
        _info.value = info.copy(username = name)
        if (info.profileId != null && info.accountId != null) {
            rememberAccount(info.profileId, info.accountId, name)
        }
        log("账号：用户名已改为 $name")
        name
    }

    /** 改密码。当前密码错时抛 401 `invalid_credentials`，界面必须当作业务错误而不是会话过期。 */
    suspend fun changePassword(currentPassword: String, newPassword: String) =
        withContext(Dispatchers.IO) {
            requireApi().changePassword(currentPassword, newPassword)
            log("账号：密码已修改")
        }

    /**
     * 保存 API Key：**先让服务端拿它请求一次 DeepSeek**，通过才落库。
     *
     * 这和网页端 `useApiKeyForm` 的顺序一致。只存不验的话，输错一位也会显示「已配置」，
     * 直到下一次聊天才炸——那时错误已经离输入框很远了。
     */
    suspend fun saveApiKey(apiKey: String): Boolean = withContext(Dispatchers.IO) {
        val repo = requireSettings()
        repo.verifyApiKey(apiKey)
        val has = repo.setApiKey(apiKey)
        _info.value = _info.value.copy(hasApiKey = has)
        has
    }

    suspend fun clearApiKey(): Boolean = withContext(Dispatchers.IO) {
        val has = requireSettings().clearApiKey()
        _info.value = _info.value.copy(hasApiKey = has)
        has
    }

    /** 导出全部会话：字节与文件名交给界面，由它写进系统文件选择器给的位置。 */
    /**
     * 导出全部会话。[resolve] 由界面层传入（按导出时的界面语言取 `UiText`），
     * 归档里的错误/拒绝模板因此写的是用户当时看到的话（与网页端一致）。
     */
    suspend fun exportHistory(
        resolve: ResolveText = FIXED_TEXT_RESOLVER,
    ): ExportedArchive = withContext(Dispatchers.IO) {
        requireStore().exportHistory(resolve)
    }

    /** 从用户选中的归档导入。文件由界面先拷到应用目录（SAF 的流不能随机读）。 */
    suspend fun importHistory(file: File, onProgress: ImportProgress? = null): Int =
        withContext(Dispatchers.IO) {
            FileZipSource(file).use { requireStore().importHistory(it, onProgress) }
        }

    /** 清空历史：会话逐条删除 + `DELETE /files`（`ChatStore.clearHistory` 的语义）。 */
    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        requireStore().clearHistory()
        Unit
    }

    /**
     * 朗读：服务端 TTS 返回 24 kHz/单声道/16-bit 裸 PCM 的字节流。
     * 惰性流：界面点「朗读」之前不会发请求；没连上服务器时抛 [IllegalStateException]。
     */
    fun synthesizeSpeech(text: String): Flow<ByteArray> = requireApi().synthesizeSpeech(text)

    /**
     * 语音输入：把一段 WAV 交给服务端 ASR，返回识别出的文字。
     * 与 TTS 一样在数据层收口——界面只负责录音与把文字填进草稿。
     */
    suspend fun transcribe(audio: ByteArray): String = requireApi().transcribe(audio)

    /**
     * 读一条附件原件给界面显示（消息里的图片缩略图/大图）。
     *
     * 本地那份优先——它就是当初上传的字节；导入的历史附件本地没有，再问服务端要
     * （`GET /api/v1/files/{serverId}`）。读不到返回 null，界面按「读取失败」处理，
     * 不把网络/协议细节抛进组合阶段。
     */
    suspend fun attachmentBytes(attachment: Attachment): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { localFiles.load(attachment.id) }.getOrNull()?.let { return@withContext it }
        val serverId = attachment.serverId?.takeIf { it.isNotBlank() } ?: return@withContext null
        runCatching { requireApi().downloadFile(serverId) }.getOrNull()
    }

    /** 把服务端设置同时投影到发送路径（[settingsFlow]）与界面（[_info]）。 */
    private fun applySettings(snapshot: SettingsSnapshot) {
        settingsFlow.value = settingsFlow.value.copy(
            thinking = snapshot.preferences.thinking,
            search = snapshot.preferences.search,
            locale = snapshot.preferences.locale ?: systemLocale(),
        )
        _info.value = _info.value.copy(
            preferences = snapshot.preferences,
            hasApiKey = snapshot.hasApiKey,
        )
    }

    private fun requireSettings(): SettingsRepository =
        settingsRepo ?: throw IllegalStateException("还没有连上服务器")

    private fun requireApi(): ApiClient =
        apiClient ?: throw IllegalStateException("还没有连上服务器")

    private fun requireStore(): ChatStore =
        _store.value ?: throw IllegalStateException("还没有连上服务器")

    // ---- 本机 ----

    private suspend fun bootLocal(candidate: Candidate): BootOutcome {
        val facts = runCatching { ipcFacts() }.getOrElse {
            log("✗ ipc：${explain(it)}")
            return BootOutcome.IpcFailed
        }
        if (!facts.initialized) {
            return BootOutcome.Uninitialized
        }
        val target = startServeAndResolve() ?: return BootOutcome.ServeFailed
        // 先记下「有没有凭据」，再恢复：恢复失败时 CredentialStore 可能已经把过期的凭据清掉，
        // 之后再看就分不清「本来就没有（刚登出）」和「有但过期了」。
        val hadCredential = candidate.account.hasLiveCredential()
        val session = restoreSession(target, candidate.profile.id, candidate.account.id)
            ?: return if (hadCredential) {
                BootOutcome.AuthExpired(Server.Local)
            } else {
                // 刚登出 / 从没登录过：回 46 输一次密码，不发「登录已过期」的红字。
                BootOutcome.NeedLogin(Server.Local)
            }
        return if (openStore(
            target,
            candidate.profile.id,
            candidate.account.id,
            UiText.res(R.string.android_local),
            session,
        )) {
            BootOutcome.Ready(Server.Local)
        } else {
            BootOutcome.NetworkFailed(Server.Local)
        }
    }

    /**
     * 09 的「启动服务」与 10 的「重启」共用：起服务 → 拿真实地址 → 建立数据面登录态 → 建 store。
     *
     * 三件事必须一起做完才算「起来」：ipc 的 serve 只是进程，聊天要的是 `/api/v1` 的会话；
     * 少任何一步，界面都会进入一个发不出请求的「已连接」。
     */
    private suspend fun enterLocal(restart: Boolean): ServeEntry {
        if (restart) {
            runCatching {
                val ipc = local.client()
                if (serviceRunning(ipc)) rpcResult(ipc.call("service.stop"))
            }.onFailure { log("✗ 重启前停服务：${explain(it)}") }
            closeCurrent()
        }
        val target = startServeAndResolve() ?: return ServeEntry.Failed

        // 09/10 的「启动/重启」恢复到「上次用的本机账号」。
        val accountId = lastLocalAccountId()
        if (accountId != null) {
            val session = restoreSession(target, ProfileIds.LOCAL, accountId)
            if (session != null) {
                return if (openStore(target, ProfileIds.LOCAL, accountId, UiText.res(R.string.android_local), session)) {
                    ServeEntry.Started
                } else {
                    ServeEntry.Failed
                }
            }
        }
        // 06 刚建完 Owner 的那条路：cookie 还没建立，用暂存的那组凭据登录一次。
        val pending = pendingOwner
        if (pending != null) {
            return try {
                ensureLocalProfile()
                val result = sessions.loginNew(
                    target,
                    ProfileIds.LOCAL,
                    pending.username,
                    pending.password,
                )
                pendingOwner = null
                seed(
                    ProfileIds.LOCAL,
                    ServerProfile.Kind.LOCAL,
                    "本机",
                    null,
                    result.accountId,
                    pending.username,
                )
                if (openStore(target, ProfileIds.LOCAL, result.accountId, UiText.res(R.string.android_local), result.session)) {
                    ServeEntry.Started
                } else {
                    ServeEntry.Failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                log("✗ 首次登录：${explain(e)}")
                // 密码被改过之类：留着让用户回 46 重来，别反复撞同一个 401。
                pendingOwner = null
                ServeEntry.NeedLogin
            }
        }
        return ServeEntry.NeedLogin
    }

    /**
     * 46 的本机登录。**不负责启动服务**：46 只在服务已经跑起来时出现（09 启动成功 / 401 回推 /
     * 冷启动恢复失败），起服务是上一屏用户按的动作。
     *
     * 但登录本身是**两次**，一次密码：ipc 管理面（`auth.login`，20 的本机账户要它）
     * 加 HTTP 数据面（`/api/v1/auth/login`，聊天要它）。两套 token 不通用（`ScopeCLI` /
     * `ScopeWeb`），只做 HTTP 会留下「聊天能进、本机账户说未登录」。
     *
     * 顺序是**先数据面、后管理面、最后才换连接**：46 也可能是 27 的「切换用户」，
     * 输错一次密码不该把正在用的账号拆掉。以前开头就 `closeCurrent()`，切用户失败会
     * 直接变成「没有登录」——旧 cookie 还在磁盘上，但当前会话已经被关掉了。
     */
    private suspend fun loginLocal(name: String, password: String): Boolean {
        log("login：本机 user=$name")
        val ipc = local.client()
        val who = rpcResult(ipc.call("auth.whoami"))
        // 空库没有可丢的会话：先建 Owner（与 06 同一条路），否则下面的 HTTP 登录没有账户可登。
        if (!who.optBoolean("initialized")) {
            rpcResult(ipc.call("auth.setup", JSONObject().put("username", name).put("password", password)))
        }
        val target = resolver.resolve()
        if (target == null) {
            log("✗ 本机登录：serve 没在运行")
            return false
        }
        // 1) 先验证数据面。密码错 / 网络不通都在这里抛出，**旧连接还完整地活着**。
        ensureLocalProfile()
        val result = sessions.loginNew(target, ProfileIds.LOCAL, name, password)
        // 2) 数据面确认之后才动管理面。
        try {
            rpcResult(ipc.call("auth.login", JSONObject().put("username", name).put("password", password)))
            log("login：本机 ipc 管理面已登录")
        } catch (e: IpcError) {
            // 普通 `User` 不能登录管理面（docs/ipc.md §4.13）：聊天照样能用，
            // 别因为「当不了管理员」把人挡在 46。
            if (e.code != "permission_denied") throw e
            // 但也不能把上一个账号的管理面会话留在后台（它会以 Owner 身份继续有效 12h）。
            // 切到普通 User 时显式吊销，管理面跟着当前数据面账号走。
            runCatching { rpcResult(ipc.call("auth.logout")) }
                .onFailure { log("✗ 切换用户：吊销旧管理面失败 ${explain(it)}") }
            log("login：本机 ipc 管理面跳过（该账户不是 Admin/Owner）")
        }
        // 3) 两边都定了，才换连接（openStore 开头会关掉旧连接）。
        seed(
            ProfileIds.LOCAL,
            ServerProfile.Kind.LOCAL,
            "本机",
            null,
            result.accountId,
            name,
        )
        pendingOwner = null
        return openStore(target, ProfileIds.LOCAL, result.accountId, UiText.res(R.string.android_local), result.session)
    }

    // ---- 远程 ----

    private suspend fun bootRemote(candidate: Candidate): BootOutcome {
        val origin = candidate.profile.origin
        if (origin.isNullOrBlank()) {
            return BootOutcome.NoCredential
        }
        return connectRemote(
            origin = origin,
            profileId = candidate.profile.id,
            accountId = candidate.account.id,
            hadCredential = candidate.account.hasLiveCredential(),
            reason = "冷启动",
        )
    }

    /**
     * 恢复一个已有远程账号的会话，并把它当成「连上」。冷启动与 45 的「重连」共用。
     *
     * 这里**不会要求密码**：凭据（加密 cookie）在档案里，能恢复就直接进 11；
     * 只有 401 才退回 16 让用户重新登录。以前 45 的「重连」只探 `/healthz`，
     * 探通后进 18「已连接」但会话根本没恢复，用户只能去重输地址/密码。
     */
    private suspend fun connectRemote(
        origin: String,
        profileId: String,
        accountId: String,
        hadCredential: Boolean,
        reason: String,
    ): BootOutcome = withContext(Dispatchers.IO) {
        val server = Server.Remote(origin)
        val target = ServerTarget.Remote(origin)
        val label = UiText.raw(URI(origin).authority ?: origin)
        try {
            val session = restoreRemoteSession(target, profileId, accountId, reason)
            when {
                session == null -> if (hadCredential) {
                    BootOutcome.AuthExpired(server)
                } else {
                    BootOutcome.NeedLogin(server)
                }

                openStore(target, profileId, accountId, label, session) -> BootOutcome.Ready(server)
                else -> BootOutcome.NetworkFailed(server)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            log("✗ 远程${reason}：${explain(e)}")
            if (e.isUnauthorized) BootOutcome.AuthExpired(server) else BootOutcome.NetworkFailed(server)
        } catch (e: Throwable) {
            // openStore 里的 IO/解析异常以前会冒到执行器兜底、被画成 05「本机启动失败」。
            log("✗ 远程${reason}异常：${explain(e)}")
            BootOutcome.NetworkFailed(server)
        }
    }

    /**
     * 远程会话恢复 + **对网络错误重试两次**。
     *
     * 真机上冷启动的第一发请求经常撞上「进程刚起来、Tailscale/DNS 还没热」的 3s 连接超时：
     * 用户看到的是 45「连接失败」，过几秒手动重连又好了（Chrome 也能打开网页）。
     * 这不是凭据问题，重试一次通常就通；401 不重试（[SessionManager.restore] 已经清掉凭据并返回 null）。
     */
    private suspend fun restoreRemoteSession(
        target: ServerTarget,
        profileId: String,
        accountId: String,
        reason: String,
    ): Session? {
        var last: Throwable? = null
        repeat(REMOTE_RESTORE_ATTEMPTS) { attempt ->
            val started = System.nanoTime()
            try {
                val session = sessions.restore(target, profileId, accountId)
                log("远程${reason}会话恢复：成功（第 ${attempt + 1} 次，${elapsedMs(started)}ms）")
                return session
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.isUnauthorized) throw e
                last = e
                log(
                    "… 远程${reason}会话恢复失败（第 ${attempt + 1} 次，" +
                        "${elapsedMs(started)}ms）：${explain(e)}",
                )
                if (attempt < REMOTE_RESTORE_ATTEMPTS - 1) {
                    delay(REMOTE_RESTORE_RETRY_DELAY_MS * (attempt + 1))
                }
            }
        }
        throw last ?: IllegalStateException("远程会话恢复失败")
    }

    /**
     * 45「重连」：拿档案里已存的凭据恢复远程会话，不需要重输地址与密码。
     *
     * 先按 origin 找档案/账号（找 `lastUsedAccountId`，没有就取最近用过的），
     * 再走与冷启动相同的恢复逻辑（含网络重试）。找不到档案/账号才回 16 登录页。
     */
    override suspend fun reconnectRemote(origin: String): BootOutcome = withContext(Dispatchers.IO) {
        val canonical = runCatching { normalizeOrigin(origin) }.getOrElse {
            log("✗ 重连地址：${explain(it)}")
            return@withContext BootOutcome.NetworkFailed(Server.Remote(origin))
        }
        val server = Server.Remote(canonical)
        val book = profiles.load()
        val profile = book.profiles.firstOrNull {
            it.kind == ServerProfile.Kind.REMOTE && it.origin == canonical
        } ?: return@withContext BootOutcome.NeedLogin(server)
        val account = profile.accounts.firstOrNull { it.id == profile.lastUsedAccountId }
            ?: profile.accounts.maxByOrNull { it.lastUsedAt }
            ?: return@withContext BootOutcome.NeedLogin(server)
        connectRemote(
            origin = canonical,
            profileId = profile.id,
            accountId = account.id,
            hadCredential = account.hasLiveCredential(),
            reason = "重连",
        )
    }

    private suspend fun loginRemote(origin: String, name: String, password: String) {
        val canonical = normalizeOrigin(origin)
        val host = URI(canonical).authority ?: throw UiTextException(
            UiText.res(R.string.android_origin_no_host, "url" to canonical),
        )
        log("login：远程 $canonical user=$name")
        val target = ServerTarget.Remote(canonical)
        val profileId = "remote:$host"
        // 先验证、再落档案：输错密码不该在档案里留下一条空账号，也不该关掉当前连接
        // （46 也可能是「切换用户」，失败要继续用原来的账号）。
        // 建档放在 `me()` 之后、凭据落盘之前（`login` 的回调）：远程账号用用户名当 accountId，
        // 而 `CredentialStore.save` 只更新已存在的账号——全新档案不先建档，cookie 会只留在内存，
        // 紧接着 openStore 的 `GET /settings` 就成了匿名请求（真机日志里的「请先登录」）。
        val session = sessions.login(target, profileId, name, name, password) {
            seed(profileId, ServerProfile.Kind.REMOTE, host, canonical, name, name)
        }
        if (!openStore(target, profileId, name, UiText.raw(host), session)) {
            throw UiTextException(UiText.res(R.string.android_session_list_unavailable))
        }
    }

    // ---- 共用 ----

    /**
     * 先把入口异常翻成结果：入口直接抛会打死调用方的协程（表现为闪退），
     * 用户填错字段不该是崩溃。401 与网络错误要分开，界面去的地方不一样。
     */
    private inline fun guard(block: () -> LoginOutcome): LoginOutcome = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        log("✗ ${explain(e)}")
        when {
            e is ApiException && e.isUnauthorized -> LoginOutcome.BadCredential
            // 本机登录先走 ipc：密码不对时 ipc 报 `unauthenticated`，别把它当成
            // 「表单填错」贴一句看不懂的 ipc 文案。
            e is IpcError && e.code == "unauthenticated" -> LoginOutcome.BadCredential
            e is ApiException && e.isNetwork -> LoginOutcome.NetworkFailed
            e is UiTextException -> LoginOutcome.Rejected(e.text)
            e is IllegalArgumentException -> LoginOutcome.Rejected(
                e.message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
                    ?: UiText.res(R.string.android_input_invalid),
            )
            else -> LoginOutcome.Rejected(UiText.raw(explain(e)))
        }
    }

    /** 只问 ipc 知道的事；「数据面会话能不能用」要恢复之后才知道，见 [startIpc]。 */
    private suspend fun ipcFacts(): IpcFacts {
        val ipc = local.client()
        val who = rpcResult(ipc.call("auth.whoami"))
        return IpcFacts(
            initialized = who.optBoolean("initialized"),
            sessionReady = false,
            serveRunning = serviceRunning(ipc),
        )
    }

    private fun serviceRunning(ipc: com.elegantgx.deepseek.ipc.IpcClient): Boolean =
        rpcResult(ipc.call("system.status"))
            .getJSONObject("service")
            .optString("state") == "running"

    /**
     * 起服务并拿到真实监听地址。已经 running 就不重启（重启会打断正在答的流）。
     *
     * `service.start` 在并发/已运行时可能报错，所以失败后以 `system.status` 为准再判一次，
     * 而不是把「已经起来了」误报成错误。
     */
    private suspend fun startServeAndResolve(): ServerTarget? {
        runCatching {
            val ipc = local.client()
            if (!serviceRunning(ipc)) rpcResult(ipc.call("service.start"))
        }.onFailure { log("✗ service.start：${explain(it)}") }
        // 真实地址只问这一个地方（端口每次启动都变），别在别处再读一次 status。
        return resolver.resolve()
    }

    /**
     * 停服务但只动已经在跑的 ipc：没有 ipc 就没有 serve，不必为关它去拉一个进程起来。
     * 返回「这次是不是真的停了一个在跑的服务」，好让日志能对着看。
     */
    private suspend fun stopServeQuietly(): Boolean {
        val ipc = local.peek() ?: return false
        return runCatching {
            if (serviceRunning(ipc)) {
                rpcResult(ipc.call("service.stop"))
                true
            } else {
                false
            }
        }.getOrElse { false }
    }

    /** 09/10/02 都按「上次用的本机账号」恢复；没有再让 46 登录。 */
    private fun lastLocalAccountId(): String? =
        profiles.load().profile(ProfileIds.LOCAL)?.lastUsedAccount()?.id

    /** 档案文件被删/坏掉、但服务端数据还在时，至少把本机档案壳补回来，登录才有地方挂。 */
    private fun ensureLocalProfile() {
        if (profiles.load().profile(ProfileIds.LOCAL) != null) return
        profiles.update { book ->
            if (book.profile(ProfileIds.LOCAL) != null) {
                book
            } else {
                book.copy(
                    profiles = book.profiles + ServerProfile(
                        id = ProfileIds.LOCAL,
                        kind = ServerProfile.Kind.LOCAL,
                        displayName = "本机",
                    ),
                )
            }
        }
    }

    /**
     * `auth.setup` 之后用 `account.list` 拿当前 Owner 的 ID。
     *
     * 这是唯一一个「刚建完 Owner、还没起 serve」的时点；拿不到就不 seed，
     * 等 09 的 HTTP 登录拿到真实 ID 后补档案。
     */
    private fun selfAccountId(ipc: com.elegantgx.deepseek.ipc.IpcClient): String? {
        val accounts = rpcResult(ipc.call("account.list")).optJSONArray("accounts") ?: return null
        for (i in 0 until accounts.length()) {
            val item = accounts.optJSONObject(i) ?: continue
            if (item.optBoolean("self")) {
                return item.optString("id").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    /** 恢复登录态；磁盘上没有凭据就直接返回 null（不去发一个注定 401 的请求）。 */
    private suspend fun restoreSession(
        target: ServerTarget,
        profileId: String,
        accountId: String,
    ): Session? = runCatching { sessions.restore(target, profileId, accountId) }.getOrElse {
        log("✗ 恢复登录态：${explain(it)}")
        null
    }

    /**
     * 连上之后的统一收尾：读设置 → 建 store → 拉会话列表 → 记账。
     *
     * 顺序是有意的：**先 init 再发布**，界面不会先看到「已连接 + 空列表」再跳一下。
     * `init` 自己把失败吞成 `initError`，这里把它翻成失败，让用户看到原因而不是一个空列表。
     */
    private suspend fun openStore(
        target: ServerTarget,
        profileId: String,
        accountId: String,
        serverLabel: UiText,
        session: Session,
    ): Boolean {
        closeCurrent()
        val client = sessions.client(target, profileId, accountId)
        val repo = SettingsRepository(client)
        val snapshot = repo.load()
        val settings = GenerationSettings(
            thinking = snapshot.preferences.thinking,
            search = snapshot.preferences.search,
            locale = snapshot.preferences.locale ?: systemLocale(),
        )
        settingsFlow.value = settings
        apiClient = client
        settingsRepo = repo
        val store = ChatStore(
            backend = ChatRepository(client),
            scope = freshScope(),
            replySource = ReplySource(client::streamMessage),
            settings = settingsFlow,
            ids = { UUID.randomUUID().toString() },
            // 上传前缩放包在 FileUploader 这一层：草稿上传、失效补传、历史导入三条路径
            // 共用 store 的同一个 uploader，装饰器挂在这里不会漏掉任何一条。
            uploads = ScalingFileUploader(FileUploader(client::uploadFile)),
            localFiles = localFiles,
            stagingFiles = stagingFiles,
        )
        store.init()
        if (store.state.value.initError) {
            // 列表拉不回来就当没连上：留着一个没有列表的 store 只会让界面显示「0 条会话」，
            // 看起来像账号被清空（实际是网络/权限问题）。
            closeCurrent()
            log("✗ 会话列表读不出来：${serverLabel.logText()} ${target.baseUrl}")
            return false
        }
        log(
            "openStore：${serverLabel.logText()} ${target.baseUrl} user=${session.user.username} " +
                "会话=${store.state.value.sessions.size}",
        )
        // 服务端给的用户名才是真相（Owner 可能被改名）；顺手记下「上次用的是这个账号」。
        rememberAccount(profileId, accountId, session.user.username)
        _store.value = store
        _info.value = ConnectionInfo(
            serverLabel = serverLabel,
            username = session.user.username,
            groups = session.user.groups,
            hasApiKey = session.hasApiKey,
            settings = settings,
            preferences = snapshot.preferences,
            target = target,
            profileId = profileId,
            accountId = accountId,
        )
        return true
    }

    /** 杀掉当前连接：在途流、上传、草稿一起中止（硬重置的「硬」就在这里）。 */
    private fun closeCurrent() {
        _store.value = null
        connection?.cancel()
        connection = null
        settingsFlow.value = GenerationSettings()
        _info.value = ConnectionInfo()
        settingsRepo = null
        apiClient = null
    }

    private fun freshScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also { connection = it }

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

    /**
     * 记账「这台连上了」。
     *
     * [Account.lastUsedAt] 必须在这里更新，不能只在凭据落盘时更新：它是「上次用的是哪台」的
     * 唯一依据。以前只有登录会推这个时间，于是「登出后重启」会被另一台更晚登录过的服务器顶掉，
     * 冷启动就悄悄换了服务器（真机上就是从本机跳进了远程）。
     */
    private fun rememberAccount(profileId: String, accountId: String, username: String) {
        val now = System.currentTimeMillis()
        profiles.update { book ->
            book.copy(
                profiles = book.profiles.map { profile ->
                    if (profile.id != profileId) {
                        profile
                    } else {
                        profile.copy(
                            lastUsedAccountId = accountId,
                            accounts = profile.accounts.map { account ->
                                if (account.id == accountId) {
                                    account.copy(username = username, lastUsedAt = now)
                                } else {
                                    account
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    /**
     * 地址规范化：缺协议补 https；**明文 http 只允许回环**。
     * 明文远程会被网络安全策略直接拦掉（产品文档 §7），提前说清楚比让请求莫名失败好。
     */
    private fun normalizeOrigin(raw: String): String {
        val text = raw.trim().trimEnd('/')
        requireUi(text.isNotEmpty(), UiText.res(R.string.android_origin_empty))
        val withScheme = if (text.startsWith("http://") || text.startsWith("https://")) {
            text
        } else {
            "https://$text"
        }
        val uri = runCatching { URI(withScheme) }.getOrElse {
            throw UiTextException(UiText.res(R.string.android_origin_invalid, "url" to withScheme))
        }
        val host = uri.host
        requireUi(
            !host.isNullOrBlank(),
            UiText.res(R.string.android_origin_no_host, "url" to withScheme),
        )
        if (uri.scheme == "http") {
            // URI.getHost() 对 IPv6 会带方括号，两种写法都认。
            requireUi(
                host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]",
                UiText.res(R.string.android_origin_http_loopback_only),
            )
        }
        return withScheme
    }

    private fun systemLocale(): String = when (Locale.getDefault().language) {
        "en" -> "en-US"
        else -> "zh-CN"
    }

    /**
     * 追加一行诊断日志。
     *
     * **这里不清空**：清空只在 [com.elegantgx.deepseek.data.connection.ConnectionController.boot]
     * 判一次。日志写到一半被抹掉，看起来就是「后半段没打印」——排查时最坏的一种假象。
     */
    private fun log(line: String) {
        runCatching { logFile.appendText("[runtime] $line\n") }
    }

    /** 诊断日志里的耗时：DNS 挂住与「秒失败」是两种完全不同的原因，日志里必须能分开。 */
    private fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / 1_000_000

    private fun explain(e: Throwable): String = when (e) {
        is IpcError -> "${e.code}: ${e.detail}"
        is ApiException ->
            if (e.isNetwork) e.message ?: "连不上服务器" else e.message ?: "请求失败（${e.status}）"
        is IllegalArgumentException -> e.message ?: "参数不对"
        else -> "${e.javaClass.simpleName}: ${e.message ?: "未知错误"}"
    }

    private data class Credentials(val username: String, val password: String)

    private object ProfileIds {
        const val LOCAL = "local"
    }

    private companion object RemoteRestore {
        /**
         * 冷启动/重连时网络错误最多试几次。恢复走带 `callTimeout(8s)` 的客户端，
         * 两次封顶约 16s：真挂了也能按预期落 45，而不是无限期转圈。
         */
        const val REMOTE_RESTORE_ATTEMPTS = 2

        /** 重试间隔：进程刚起来时 DNS/Tailscale 通常一两百毫秒就绪，重试会成功。 */
        const val REMOTE_RESTORE_RETRY_DELAY_MS = 400L
    }
}

/**
 * 冷启动选哪台：**最近用过的账号，不看它还有没有凭据**。
 *
 * 凭据只是「能不能免密进聊天」，不是「上次用的是谁」。登出清掉当前服务器的凭据后，
 * 这台仍是用户最后在用的，下次启动要回到它并重新登录；如果这里按凭据过滤，
 * 另一台还留着 cookie 的服务器就会顶上来，冷启动直接换了服务器（真机日志里就是本机登出后
 * 重启进了远程）。时间由 [ChatRuntime.rememberAccount] 在每次连上时推进。
 */
internal fun pickLastUsed(book: ProfileBook): Candidate? = book.profiles
    .flatMap { profile -> profile.accounts.map { Candidate(profile, it) } }
    .maxByOrNull { it.account.lastUsedAt }

/** 冷启动的候选：一个档案下的一个账号。 */
internal data class Candidate(val profile: ServerProfile, val account: Account)

/** 磁盘上的凭据还在有效期内。「没有」和「有但过期」对应两种不同的冷启动结局。 */
internal fun Account.hasLiveCredential(now: Long = System.currentTimeMillis()): Boolean =
    credential?.expiresAt?.let { it > now } == true
