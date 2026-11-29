package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.PersistentCookieJar
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.auth.StoredCookies
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 状态层的真机检查：先走「列表 → 打开 → 收尾落盘 → 改名 → 删除」，再真的**发消息**。
 *
 * 竞态（删除后写回、读取期间改名）在 JVM 单测里用假后端卡时序；这里要证的是真链路上的事：
 * - J：真版本锁下这些动作能落地，打开时会话被规范化/收尾要真的一次 PUT 写回去；
 * - K1–K4：真发一轮 → 服务端认我们拼的请求体（含 `latest_reminder`）→ 流真的回来 →
 *   归并、标题、第二轮上下文、停止、删除逐条可查；
 * - K5（可选）：远程测试账号上再发一轮，**故意保留**，供 Web 端核对两边写的是同一份数据。
 */
internal object ChatStoreCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"

    /** K5 固定标题：下一次自检据此清掉上一轮留下的会话，避免越跑越多。 */
    private const val REMOTE_TITLE = "Android 自检-远程收发"

    fun run(
        filesDir: File,
        local: LocalServer,
        http: OkHttpClient,
        secretBox: SecretBox,
        log: (String) -> Unit,
    ) {
        try {
            val dir = File(filesDir, "selfcheck")
            val profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
            val credentials = CredentialStore(profiles, secretBox)

            runBlocking {
                val target = LocalTargetResolver(local).resolve()
                if (target == null) {
                    log("J 跳过：服务没在跑")
                    return@runBlocking
                }
                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    log("J 跳过：没有登录态（先跑出 D1）")
                    return@runBlocking
                }
                val api = SessionManager(http, profiles, credentials).client(target, PROFILE, ACCOUNT)
                val repo = ChatRepository(api)
                val settings = MutableStateFlow(GenerationSettings(locale = "zh-CN"))
                val store = ChatStore(
                    backend = repo,
                    scope = this,
                    replySource = ReplySource(api::streamMessage),
                    settings = settings,
                    ids = { UUID.randomUUID().toString() },
                )
                val now = System.currentTimeMillis()
                val id = "store-" + UUID.randomUUID().toString()
                // 收尾时间取会话的 updatedAt（与 `store.ts` 的 settleInterrupted 一致），
                // 故意比创建时间晚，方便判断是不是用了「现在」。
                val settledAt = now + 5_000

                // 故意留一条「生成中」的回复：模拟 App 被杀时正在流的会话。
                val reply = Message.assistant(
                    id = "a-$id",
                    createdAt = now,
                    model = "deepseek-flash",
                    thinking = true,
                    search = false,
                    status = ReplyStatus.STREAMING,
                    blocks = listOf(Block.thinking("想", null, now)),
                )
                val doc = SessionDoc.from(
                    buildJsonObject {
                        put("id", id)
                        put("title", "自检会话-状态层")
                        put("createdAt", now)
                        put("updatedAt", settledAt)
                        put(
                            "messages",
                            JsonArray(listOf(Message.user("u-$id", "你好", now).raw, reply.raw)),
                        )
                        put("rootMessageId", JsonNull)
                    },
                )
                repo.create(doc)

                store.init()
                require(store.state.value.sessions.any { it.id == id }) { "列表里没有刚建的会话" }
                log("J1 列表 ${store.state.value.sessions.size} 条，含自检会话")

                store.selectSession(id)
                store.ensureSessionLoaded(id).join()
                store.awaitIdle()

                val cached = store.session(id) ?: error("会话没进缓存")
                val settled = cached.messages.filterIsInstance<Message.Assistant>().single()
                require(settled.status == ReplyStatus.STOPPED) { "遗留回复没收尾：${settled.status}" }
                val thinking = settled.blocks.filterIsInstance<Block.Thinking>().single()
                require(thinking.endedAt == settledAt) {
                    "思考块收尾时间=${thinking.endedAt} 期望=$settledAt"
                }
                log("J2 打开会话：streaming → stopped，思考块 endedAt=$settledAt")

                val stored = repo.get(id) ?: error("收尾后读不回来")
                val storedReply = ChatSession.from(stored).messages
                    .filterIsInstance<Message.Assistant>()
                    .single()
                require(storedReply.status == ReplyStatus.STOPPED) { "收尾没落盘：${storedReply.status}" }
                log("J3 收尾已落盘：服务端 status=${storedReply.status}")

                store.renameSession(id, "自检会话-状态层改名")
                store.awaitIdle()
                val renamed = repo.get(id) ?: error("改名后读不回来")
                require(renamed.title == "自检会话-状态层改名") { "改名没落盘：${renamed.title}" }
                log("J4 改名落盘：服务端标题=${renamed.title}")

                require(store.removeSession(id)) { "删除失败" }
                require(repo.get(id) == null) { "删掉之后还能读到" }
                require(store.state.value.sessions.none { it.id == id }) { "列表里还有已删会话" }
                log("J5 删除：读回 404，列表已移除")

                sendLocally(store, settings, repo, log)
                sendRemotely(http, log)
                log("状态层检查通过")
            }
        } catch (e: Throwable) {
            log("✗ 状态层检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * K1–K4：本机后端上真发消息。断言的都是「服务端认了、数据回来了、落盘对得上」，
     * 不是界面行为——界面还没开始写。
     */
    private suspend fun sendLocally(
        store: ChatStore,
        settings: MutableStateFlow<GenerationSettings>,
        repo: ChatRepository,
        log: (String) -> Unit,
    ) {
        store.newChat()
        require(store.sendMessage("用一句话介绍你自己")) { "第一次发送被拒" }
        withTimeout(120_000) { store.awaitIdle() }
        val sessionId = store.state.value.activeId ?: error("发送后没有当前会话")
        val session = store.session(sessionId) ?: error("会话不在缓存")
        val turns = session.visibleMessages
        require(turns.size == 2) { "一轮对话应有 2 条消息，实际 ${turns.size}" }
        val reply = turns[1] as? Message.Assistant ?: error("第二条不是回复")
        require(reply.status == ReplyStatus.DONE) {
            "回复状态=${reply.status}，错误=${reply.error?.json}，stopReason=${reply.stopReason}，" +
                "正文=${reply.text.length} 字"
        }
        require(reply.text.isNotBlank()) { "回复没有正文" }
        // 请求体里带 latest_reminder：服务端不认这个角色就会直接 400，走不到这里。
        val reminder = reply.latestReminder.orEmpty()
        require(reminder.contains(",App,")) { "快照里没有 App 平台槽：$reminder" }
        require(session.title.isNotBlank()) { "服务端没有下发标题（title.enabled 没生效？）" }
        val written = ChatSession.from(repo.get(sessionId) ?: error("落盘后读不回来"))
        val writtenReply = written.visibleMessages[1] as Message.Assistant
        require(writtenReply.text == reply.text) { "落盘的正文与内存不一致" }
        require(written.title == session.title) { "落盘的标题与内存不一致" }
        log(
            "K1 发送→收尾：${reply.text.length} 字，stopReason=${reply.stopReason}，" +
                "标题=「${session.title}」",
        )
        log("K1 快照「$reminder」已让服务端接受，落盘正文/标题一致")

        // 第二轮：带上思考开关，同时验证多轮上下文是「提问 + 回答」成对进请求的。
        settings.value = GenerationSettings(thinking = true, locale = "zh-CN")
        require(store.sendMessage("2 加 3 等于几？只回复数字")) { "第二次发送被拒" }
        withTimeout(120_000) { store.awaitIdle() }
        val second = store.session(sessionId)?.visibleMessages.orEmpty()
        require(second.size == 4) { "两轮对话应有 4 条消息，实际 ${second.size}" }
        val typed = second[3] as Message.Assistant
        require(typed.status == ReplyStatus.DONE) { "第二轮状态=${typed.status}" }
        require(typed.thinking == true) { "第二轮回复没有记下 thinking=true" }
        require(typed.text.isNotBlank()) { "第二轮没有正文" }
        val thoughts = typed.blocks.filterIsInstance<Block.Thinking>()
        log(
            "K2 第二轮（思考开）：回答「${typed.text.take(20)}」，思考块 ${thoughts.size} 个" +
                if (thoughts.isEmpty()) "" else "，签名${if (thoughts.last().signature.isNullOrBlank()) "缺失" else "已收到"}",
        )

        // 在流中间停：等到第一个正文字符再停，才真的走到「取消在途读流」这条路径。
        require(store.sendMessage("请用三百字说明海洋潮汐的成因")) { "第三次发送被拒" }
        withTimeout(120_000) { waitForText(store, sessionId) }
        store.stopReply(sessionId)
        withTimeout(60_000) { store.awaitIdle() }
        val stopped = store.session(sessionId)?.visibleMessages?.last() as Message.Assistant
        require(stopped.status == ReplyStatus.STOPPED) { "点了停止但状态是 ${stopped.status}" }
        val persisted = ChatSession.from(repo.get(sessionId) ?: error("停止后读不回来"))
        val persistedStopped = persisted.visibleMessages.last() as Message.Assistant
        require(persistedStopped.status == ReplyStatus.STOPPED) { "停止没落盘" }
        log("K3 停止：status=stopped，正文 ${stopped.text.length} 字，已落盘")
        require(!store.state.value.streaming.contains(sessionId)) { "停止后仍标着生成中" }

        require(store.removeSession(sessionId)) { "删除失败" }
        require(repo.get(sessionId) == null) { "删掉之后还能读到" }
        log("K4 删除：三轮会话读回 404，列表已移除")
    }

    /**
     * K5：远程测试账号上真发一轮，**故意不删**。
     *
     * 本机服务只监听回环，PC 的浏览器连不上；要证明「Android 写的会话 Web 能原样打开」，
     * 只能写远程账号。下次自检按固定标题清上一轮，不需要人工收拾。
     */
    private suspend fun sendRemotely(http: OkHttpClient, log: (String) -> Unit) {
        val origin = BuildConfig.VERIFY_REMOTE_ORIGIN.trim().trimEnd('/')
        val user = BuildConfig.VERIFY_REMOTE_USER
        val password = BuildConfig.VERIFY_REMOTE_PASS
        if (origin.isEmpty() || user.isBlank() || password.isBlank()) {
            log("K5 跳过远程收发：没有传入 -PverifyRemoteOrigin/-PverifyRemoteUser/-PverifyRemotePass")
            return
        }
        // 生成可能先思考十几秒；读超时按「两次事件之间」算，给宽一点。
        val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
        // 测试账号不落盘登录态（与 H 段一致）：`SessionManager.login` 的凭据写入只更新
        // **已登记**的档案/账号，android-check 不在自检的 accounts.json 里，写了也是 no-op，
        // 之后新建的 CookieJar 读到空 cookie，第一个请求就会「请先登录」。
        val jar = PersistentCookieJar(load = { StoredCookies() }, persist = {})
        val api = ApiClient(ServerTarget.Remote(origin), client, jar)
        api.login(user, password)
        val me = api.me() ?: error("远程登录后 /auth/me 立刻 401（cookie 没进 jar）")
        if (!me.hasApiKey) {
            log("K5 跳过远程收发：测试账号没有 API Key（先跑 H7 写入）")
            return
        }
        val repo = ChatRepository(api)

        // 清上一轮留下的同名会话，避免自检越跑越多。
        for (stale in repo.list().filter { it.title == REMOTE_TITLE }) {
            runCatching { repo.delete(stale.id) }
        }

        coroutineScope {
            val store = ChatStore(
                backend = repo,
                scope = this,
                replySource = ReplySource(api::streamMessage),
                settings = MutableStateFlow(GenerationSettings(locale = "zh-CN")),
                ids = { UUID.randomUUID().toString() },
            )
            store.init()
            store.newChat()
            require(store.sendMessage("用一句话说明银河系的直径")) { "远程发送被拒" }
            // 会话 id 在发送时就生成了；标题要等流回来，先拿 id 记录。
            val sessionId = store.state.value.activeId ?: error("远程发送后没有当前会话")
            withTimeout(180_000) { store.awaitIdle() }
            val reply = store.session(sessionId)?.visibleMessages?.last() as? Message.Assistant
                ?: error("远程会话里没有回复")
            require(reply.status == ReplyStatus.DONE) { "远程回复状态=${reply.status}" }
            require(reply.text.isNotBlank()) { "远程回复没有正文" }
            // 固定标题：下一次自检据此清理，Web 端也好找。
            store.renameSession(sessionId, REMOTE_TITLE)
            store.awaitIdle()
            val written = ChatSession.from(repo.get(sessionId) ?: error("远程会话读不回来"))
            require(written.title == REMOTE_TITLE) { "远程改名没落盘：${written.title}" }
            log(
                "K5 远程收发通过：会话 id=$sessionId，标题=「$REMOTE_TITLE」，" +
                    "正文 ${reply.text.length} 字；**故意保留**，请用 Web 打开核对",
            )
        }
    }

    /** 等到回复里出现第一个正文字符；用于「流已经真的开始了」再点停止。 */
    private suspend fun waitForText(store: ChatStore, sessionId: String, timeoutMs: Long = 60_000) {
        withTimeout(timeoutMs) {
            while (true) {
                val reply = store.session(sessionId)?.visibleMessages?.lastOrNull() as? Message.Assistant
                if (reply != null && reply.text.isNotEmpty()) {
                    return@withTimeout
                }
                delay(50)
            }
        }
    }
}
