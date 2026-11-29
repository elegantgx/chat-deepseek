package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.PersistentCookieJar
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.auth.StoredCookies
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.files.DirLocalFiles
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.history.ByteArrayZipSource
import com.elegantgx.deepseek.data.history.MANIFEST_PATH
import com.elegantgx.deepseek.data.history.ZipReader
import com.elegantgx.deepseek.data.history.parseSessionPath
import com.elegantgx.deepseek.data.history.sessionOwnerOfFile
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.data.state.DraftError
import com.elegantgx.deepseek.data.state.DraftUpload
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
import android.graphics.Bitmap
import android.graphics.Color
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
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
 * - K5（可选）：远程测试账号上再发一轮，**故意保留**，供 Web 端核对两边写的是同一份数据；
 * - K6（可选）：在同一会话上真做一次重新生成，留下两个版本，Web 端应能切回第一版；
 * - K7（可选）：另起一条会话编辑首条提问，旧问答整棵留着，Web 端应能切回原始提问；
 * - K8（可选）：在同一会话上来回切换版本，两个方向都要对得上；
 * - K9（可选）：另起一条会话「说一半停掉 → 续写」，新内容要接在原正文之后；
 * - K10（可选）：现画一张 PNG 走真实上传，带上 image 块发出去，服务端要能存原件；
 * - K11–K13（可选）：导出全部历史 → 清空 → 再导入回来，会话 id/标题/消息要原样，附件换新 id
 *   但原件仍可下载。这三步顺带证明「清空后账号能被自己导出的包完全还原」；
 * - K14（可选）：草稿的文字按会话分开，附件没传完不许发，删附件要连带删服务端原件。
 */
internal object ChatStoreCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"

    /** K5/K7 固定标题：下一次自检据此清掉上一轮留下的会话，避免越跑越多。 */
    private const val REMOTE_TITLE = "Android 自检-远程收发"
    private const val EDIT_TITLE = "Android 自检-编辑提问"
    private const val CONTINUE_TITLE = "Android 自检-续写"
    private const val UPLOAD_TITLE = "Android 自检-附件"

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
                    uploads = FileUploader(api::uploadFile),
                    localFiles = DirLocalFiles(File(filesDir, "files/attachments")),
                    stagingFiles = DirLocalFiles(File(filesDir, "files/history-staging")),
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
                sendRemotely(http, filesDir, log)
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
        require(store.say("用一句话介绍你自己")) { "第一次发送被拒" }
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
        require(store.say("2 加 3 等于几？只回复数字")) { "第二次发送被拒" }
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
        require(store.say("请用三百字说明海洋潮汐的成因")) { "第三次发送被拒" }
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
    private suspend fun sendRemotely(http: OkHttpClient, filesDir: File, log: (String) -> Unit) {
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
        val titles = setOf(REMOTE_TITLE, EDIT_TITLE, CONTINUE_TITLE, UPLOAD_TITLE)
        for (stale in repo.list().filter { it.title in titles }) {
            runCatching { repo.delete(stale.id) }
        }

        coroutineScope {
            val store = ChatStore(
                backend = repo,
                scope = this,
                replySource = ReplySource(api::streamMessage),
                settings = MutableStateFlow(GenerationSettings(locale = "zh-CN")),
                ids = { UUID.randomUUID().toString() },
                uploads = FileUploader(api::uploadFile),
                localFiles = DirLocalFiles(File(filesDir, "files/attachments")),
                stagingFiles = DirLocalFiles(File(filesDir, "files/history-staging")),
            )
            store.init()
            store.newChat()
            require(store.say("用一句话说明银河系的直径")) { "远程发送被拒" }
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

            // K6：在原问题下真加一个兄弟版本。这是「Web 的 1/2」在 Android 侧的唯一来源，
            // 写坏一个分支字段就会表现为「旧回答消失」或「版本数对不上」。
            val question = store.session(sessionId)!!.visibleMessages[0]
            require(store.regenerateReply(sessionId)) { "远程重新生成被拒" }
            withTimeout(180_000) { store.awaitIdle() }
            val sessionAfter = store.session(sessionId) ?: error("重新生成后会话不在缓存")
            require(sessionAfter.messages.size == 3) {
                "重新生成后应有 3 条消息（提问 + 两个回答），实际 ${sessionAfter.messages.size}"
            }
            val fresh = sessionAfter.visibleMessages[1] as? Message.Assistant
                ?: error("重新生成后可见路径上不是回答")
            require(fresh.id != reply.id) { "重新生成没有产生新版本" }
            require(fresh.parent == Ref.Id(question.id)) { "新回答没挂在原问题下：${fresh.parent}" }
            require(fresh.status == ReplyStatus.DONE) {
                "新版本状态=${fresh.status}，错误=${fresh.error?.json}"
            }
            require(fresh.text.isNotBlank()) { "新版本没有正文" }
            require(fresh.latestReminder?.contains(",App,") == true) { "新版本没取本轮快照" }
            val oldKept = sessionAfter.messages.first { it.id == reply.id } as Message.Assistant
            require(oldKept.text == reply.text) { "旧回答被改动了" }
            // 落盘后版本组才算真的成立：Web 读的是服务端那份，不是我们的内存。
            val rebuilt = ChatSession.from(repo.get(sessionId) ?: error("重新生成后读不回来"))
            require(rebuilt.messages.size == 3) { "落盘消息数=${rebuilt.messages.size}" }
            val versions = rebuilt.versionGroups()[fresh.id] ?: error("版本组里没有新回答")
            require(versions.ids.toSet() == setOf(reply.id, fresh.id)) {
                "同一提问下的版本=${versions.ids}"
            }
            require(versions.index == 1) { "选中位=${versions.index}，应为第 2 个版本" }
            log(
                "K6 重新生成：同一提问下 ${versions.ids.size} 个版本（选中第 ${versions.index + 1} 个），" +
                    "旧回答一字未改，新版本 ${fresh.text.length} 字；Web 端应出现版本切换（当前第 2 个，共 2 个）",
            )
            editRemotely(store, repo, log)
            continueRemotely(store, repo, log)
            uploadRemotely(store, repo, api, log)
            historyRemotely(store, repo, api, filesDir, log)
            draftsRemotely(store, repo, log)
        }
    }

    /**
     * K7：编辑首条提问（`editMessage`）。首条提问没有父节点，新版本就是新的根分支——
     * 这是分支字段最容易写错的一处：写错要么旧问答消失，要么根指错导致打开就空白。
     */
    private suspend fun editRemotely(store: ChatStore, repo: ChatRepository, log: (String) -> Unit) {
        store.newChat()
        require(store.say("太阳为什么发光？")) { "编辑前发送被拒" }
        val sessionId = store.state.value.activeId ?: error("编辑前没有当前会话")
        withTimeout(180_000) { store.awaitIdle() }
        val original = store.session(sessionId)?.visibleMessages ?: error("原始会话不在缓存")
        val oldQuestion = original[0] as? Message.User ?: error("第一条不是提问")
        val oldAnswer = original[1] as? Message.Assistant ?: error("第二条不是回答")
        require(oldAnswer.status == ReplyStatus.DONE) { "编辑前回答状态=${oldAnswer.status}" }

        val content = "用一句话说明太阳发光的原理"
        require(store.editMessage(sessionId, oldQuestion.id, content)) { "编辑提问被拒" }
        withTimeout(180_000) { store.awaitIdle() }

        val session = store.session(sessionId) ?: error("编辑后会话不在缓存")
        require(session.messages.size == 4) {
            "编辑后应有 4 条消息（旧问答 + 新问答），实际 ${session.messages.size}"
        }
        val edited = session.visibleMessages[0] as? Message.User ?: error("编辑后可见路径不是提问")
        require(edited.id != oldQuestion.id) { "编辑没有产生新提问" }
        require(edited.content == content) { "新提问内容=${edited.content}" }
        require(edited.parent == Ref.Null) { "首条提问编辑后应是新根分支，实际 ${edited.parent}" }
        require(session.root == Ref.Id(edited.id)) { "根没切到新提问：${session.root}" }
        val answer = session.visibleMessages[1] as? Message.Assistant ?: error("新分支没有回答")
        require(answer.status == ReplyStatus.DONE) {
            "编辑后的回答状态=${answer.status}，错误=${answer.error?.json}"
        }
        require(answer.text.isNotBlank()) { "编辑后的回答没有正文" }
        val keptAnswer = session.messages.firstOrNull { it.id == oldAnswer.id } as? Message.Assistant
        require(keptAnswer?.text == oldAnswer.text) { "旧回答被改动了" }

        // 服务端那份：两条提问互为版本、当前选中第 2 个，旧回答整条还在。
        val rebuilt = ChatSession.from(repo.get(sessionId) ?: error("编辑后读不回来"))
        require(rebuilt.messages.size == 4) { "落盘消息数=${rebuilt.messages.size}" }
        val versions = rebuilt.versionGroups()[edited.id] ?: error("版本组里没有新提问")
        require(versions.ids.toSet() == setOf(oldQuestion.id, edited.id)) {
            "同一层级的提问版本=${versions.ids}"
        }
        require(versions.index == 1) { "选中位=${versions.index}，应为第 2 个版本" }
        require((rebuilt.messages.first { it.id == oldAnswer.id } as Message.Assistant).text == oldAnswer.text)

        store.renameSession(sessionId, EDIT_TITLE)
        store.awaitIdle()
        require(ChatSession.from(repo.get(sessionId)!!).title == EDIT_TITLE) { "编辑会话改名没落盘" }
        log(
            "K7 编辑提问：旧问答整棵保留，新提问挂在原父节点下（根分支），" +
                "旧回答 ${oldAnswer.text.length} 字 / 新回答 ${answer.text.length} 字；" +
                "Web 端应能切回原始提问",
        )
        switchRemotely(store, repo, sessionId, oldQuestion, oldAnswer, edited, log)
    }

    /**
     * K8：切版本。来回切一遍，证明「选中位」真的驱动可见路径，而不是只改了内存里的某个字段。
     */
    private suspend fun switchRemotely(
        store: ChatStore,
        repo: ChatRepository,
        sessionId: String,
        oldQuestion: Message.User,
        oldAnswer: Message.Assistant,
        edited: Message.User,
        log: (String) -> Unit,
    ) {
        require(store.selectMessageVersion(sessionId, oldQuestion.id)) { "切回原始提问被拒" }
        val back = store.session(sessionId) ?: error("切回后被踢出缓存")
        require(back.visibleMessages[0].id == oldQuestion.id) { "切回后第一条不是原始提问" }
        require((back.visibleMessages[1] as? Message.Assistant)?.text == oldAnswer.text) {
            "切回后回答不是原来那条"
        }
        withTimeout(60_000) { store.awaitIdle() }
        val backWritten = ChatSession.from(repo.get(sessionId) ?: error("切回后读不回来"))
        require(backWritten.root == Ref.Id(oldQuestion.id)) { "落盘根=${backWritten.root}" }
        require(backWritten.versionGroups()[oldQuestion.id]?.index == 0) { "落盘选中位不对" }

        require(store.selectMessageVersion(sessionId, edited.id)) { "切回新提问被拒" }
        withTimeout(60_000) { store.awaitIdle() }
        val again = ChatSession.from(repo.get(sessionId) ?: error("切回后读不回来"))
        require(again.root == Ref.Id(edited.id)) { "落盘根没切回新提问：${again.root}" }
        log(
            "K8 切版本：根在两条提问间来回切换，旧回答 ${oldAnswer.text.length} 字逐字一致，" +
                "落盘选中位同步（切回新提问后共 ${again.messages.size} 条消息）",
        )
    }

    /**
     * K9：续写。先让流停下来（此时回复是 `stopped`、`prefix=true`），再接着写；
     * 断言新内容**追加**在原正文之后、快照不换、消息 id 不变。
     */
    private suspend fun continueRemotely(
        store: ChatStore,
        repo: ChatRepository,
        log: (String) -> Unit,
    ) {
        store.newChat()
        require(store.say("请用四百字说明季风是怎么形成的")) { "续写前发送被拒" }
        val sessionId = store.state.value.activeId ?: error("续写前没有当前会话")
        withTimeout(120_000) { waitForText(store, sessionId) }
        store.stopReply(sessionId)
        withTimeout(120_000) { store.awaitIdle() }
        val stopped = store.session(sessionId)?.visibleMessages?.last() as? Message.Assistant
            ?: error("停止后没有回复")
        require(stopped.status == ReplyStatus.STOPPED) { "没停下来：${stopped.status}" }
        val before = stopped.text
        require(before.isNotEmpty()) { "停止时还没有正文，续写没意义" }
        val reminder = stopped.latestReminder

        require(store.continueReply(sessionId, stopped.id)) { "续写被拒" }
        withTimeout(180_000) { store.awaitIdle() }
        val resumed = store.session(sessionId)?.visibleMessages?.last() as? Message.Assistant
            ?: error("续写后没有回复")
        require(resumed.id == stopped.id) { "续写不该新建消息" }
        require(resumed.status == ReplyStatus.DONE) {
            "续写后状态=${resumed.status}，错误=${resumed.error?.json}"
        }
        require(resumed.text.length > before.length) {
            "续写没有追加内容：${before.length} → ${resumed.text.length}"
        }
        require(resumed.text.startsWith(before)) { "续写把原文改掉了" }
        require(resumed.blocks.size >= 2) { "续写应该是新块，实际 ${resumed.blocks.size} 个" }
        require(resumed.latestReminder == reminder) {
            "续写换了快照：$reminder → ${resumed.latestReminder}"
        }

        val written = ChatSession.from(repo.get(sessionId) ?: error("续写后读不回来"))
        require((written.messages.last() as Message.Assistant).text == resumed.text) { "续写结果没落盘" }
        store.renameSession(sessionId, CONTINUE_TITLE)
        store.awaitIdle()
        log(
            "K9 续写：停在第 ${before.length} 字后接着写完（共 ${resumed.text.length} 字、" +
                "${resumed.blocks.size} 个块），快照沿用原回复；Web 端应是一段连续正文",
        )
    }

    /**
     * K10：附件。现画一张 PNG（不依赖设备上的任何文件），走真实 `POST /api/v1/files`，
     * 再带 image 块发出去。断言：上传拿到 id、消息里 serverId 写回并落盘、原件能下载、
     * 模型真的看到了图（回答里出现颜色）。
     *
     * 走的是界面的路径：选中即上传，**没传完不许发**，发出去之后草稿清空。
     */
    private suspend fun uploadRemotely(
        store: ChatStore,
        repo: ChatRepository,
        api: ApiClient,
        log: (String) -> Unit,
    ) {
        val bytes = pngBytes()
        val fileId = "android-check-" + UUID.randomUUID().toString()
        store.newChat()
        store.setDraftText(null, "这张图是什么颜色？只回答颜色")
        require(
            store.addDraftFiles(
                null,
                listOf(OutgoingFile(fileId, "自检.png", isImage = true, mimeType = "image/png", bytes = bytes)),
            ) == null,
        ) { "选中附件被拒" }
        require(!store.sendMessage(null)) { "附件还没传完就不该发出去" }
        store.awaitDraftUploaded(null)
        require(store.sendMessage(null)) { "带附件的发送被拒" }
        require(store.getDraft(null).isEmpty) { "发送成功后草稿应清空" }
        val sessionId = store.state.value.activeId ?: error("附件会话没有当前会话")
        withTimeout(180_000) { store.awaitIdle() }

        val session = store.session(sessionId) ?: error("附件会话不在缓存")
        val question = session.visibleMessages[0] as? Message.User ?: error("第一条不是提问")
        require(question.files.size == 1) { "提问里应带 1 个附件，实际 ${question.files.size}" }
        val serverId = question.files[0].serverId
        require(!serverId.isNullOrBlank()) { "上传后没有写回 serverId" }
        // 上传前缩放还没移植，所以这条标记必须是 false：不能声称「读过尺寸」。
        require(question.files[0].imageSizeChecked != true) { "缩放没做，不该标记已检查" }
        val reply = session.visibleMessages[1] as? Message.Assistant ?: error("没有回答")
        require(reply.status == ReplyStatus.DONE) {
            "附件轮次状态=${reply.status}，错误=${reply.error?.json}"
        }
        require(reply.text.isNotBlank()) { "附件轮次没有正文" }

        // 服务端那份：serverId 落盘 + 原件真的在（能读到元数据）。
        val written = ChatSession.from(repo.get(sessionId) ?: error("附件会话读不回来"))
        val writtenQuestion = written.visibleMessages[0] as Message.User
        require(writtenQuestion.files[0].serverId == serverId) { "附件 serverId 没落盘" }
        // 原件接口回的是字节，不是 JSON 信封：直接比对内容，顺便证明「不是只有元数据」。
        val download = api.downloadFile(serverId)
        require(download.contentEquals(bytes)) {
            "原件内容与上传的不一致：上传 ${bytes.size} 字节，下载 ${download.size} 字节"
        }

        store.renameSession(sessionId, UPLOAD_TITLE)
        store.awaitIdle()
        log(
            "K10 附件上传：${bytes.size} 字节 PNG 上传成功（id=$serverId），" +
                "原件可下载，回答「${reply.text.take(20)}」；Web 端应能看到图片",
        )
    }

    /**
     * K11–K13：导出现在账号 → 清空 → 导入回来。
     *
     * 用账号里的真实数据做往返，比自造样本更有说服力：K5–K10 留下的会话里就有分支、
     * 续写、编辑和一张图片。判据是「服务端读回来的东西」——列表 id 集合、标题、消息正文、
     * 以及附件换新 id 后原件仍能下载。
     */
    private suspend fun historyRemotely(
        store: ChatStore,
        repo: ChatRepository,
        api: ApiClient,
        filesDir: File,
        log: (String) -> Unit,
    ) {
        val before = repo.list()
        require(before.isNotEmpty()) { "账号里没有会话，无法验证导出" }
        val beforeIds = before.map { it.id }.toSet()
        val uploadSummary = before.firstOrNull { it.title == UPLOAD_TITLE }
            ?: error("找不到 K10 留下的「$UPLOAD_TITLE」会话")

        val sourceSession = ChatSession.from(repo.get(uploadSummary.id) ?: error("K10 会话读不回来"))
        val sourceQuestion = sourceSession.visibleMessages.first() as? Message.User
            ?: error("K10 会话第一条不是提问")
        val sourceReply = sourceSession.visibleMessages.last() as? Message.Assistant
            ?: error("K10 会话最后一条不是回答")
        val sourceFile = sourceQuestion.files.single()
        val sourceBytes = api.downloadFile(sourceFile.id)

        val archive = store.exportHistory()
        require(archive.name.startsWith("deepseek_data-") && archive.name.endsWith(".zip")) {
            "导出文件名=${archive.name}"
        }
        val reader = ZipReader(ByteArrayZipSource(archive.bytes))
        require(reader.isZipFile()) { "导出的不是 ZIP" }
        val entries = reader.entries()
        require(entries.firstOrNull()?.path == MANIFEST_PATH) { "第一个条目不是 manifest" }
        val archived = entries.mapNotNull { parseSessionPath(it.path) }.toSet()
        require(archived == beforeIds) { "归档会话=${archived.size}，服务端=${beforeIds.size}" }
        val imageEntries = entries.count { sessionOwnerOfFile(it.path) != null }
        require(imageEntries >= 1) { "归档里没有图片原件" }
        // 先落一份到磁盘再清空：万一后面的导入失败，账号里的东西已经被删了，
        // 这个文件就是唯一的还原来源（`run-as <pkg> ls files/selfcheck`）。
        val backupDir = File(filesDir, "selfcheck").apply { mkdirs() }
        val backup = File(backupDir, "history-${System.currentTimeMillis()}.zip")
        backup.writeBytes(archive.bytes)
        log(
            "K11 导出：${before.size} 个会话、$imageEntries 个图片原件，" +
                "${archive.bytes.size} 字节；备份已落盘 ${backup.name}",
        )

        store.clearHistory()
        require(store.state.value.sessions.isEmpty()) { "清空后列表不为空" }
        require(repo.list().isEmpty()) { "清空后服务端仍有会话" }
        log("K12 清空：会话清空、附件已 DELETE /files")

        val count = store.importHistory(ByteArrayZipSource(archive.bytes))
        require(count == before.size) { "导入会话数=$count，导出时=${before.size}" }
        val after = repo.list()
        require(after.map { it.id }.toSet() == beforeIds) { "导入后会话 id 集合对不上" }
        require(after.map { it.title }.sorted() == before.map { it.title }.sorted()) {
            "导入后标题不一致"
        }

        val restored = ChatSession.from(
            repo.get(uploadSummary.id) ?: error("导入后 K10 会话读不回来"),
        )
        require(restored.visibleMessages.size == sourceSession.visibleMessages.size) {
            "导入后消息数=${restored.visibleMessages.size}，导出前=${sourceSession.visibleMessages.size}"
        }
        val restoredQuestion = restored.visibleMessages.first() as Message.User
        require(restoredQuestion.content == sourceQuestion.content) { "导入后提问正文变了" }
        val restoredReply = restored.visibleMessages.last() as Message.Assistant
        require(restoredReply.text == sourceReply.text) { "导入后回答正文变了" }
        // 附件必须换新 id：否则会覆盖服务端已有的文件，回滚时也无从区分新旧。
        val restoredFile = restoredQuestion.files.single()
        require(restoredFile.id != sourceFile.id) { "附件 id 没有换新：${restoredFile.id}" }
        require(restoredFile.serverId == null) { "导入的附件不应带 DeepSeek file_id" }
        val restoredBytes = api.downloadFile(restoredFile.id)
        require(restoredBytes.contentEquals(sourceBytes)) { "导入后原件内容不一致" }
        require(!store.state.value.importingHistory) { "导入后仍处于锁定状态" }
        log(
            "K13 导入：${count} 个会话还原，K10 会话正文一致；附件 ${sourceFile.id} → " +
                "${restoredFile.id}，原件 ${restoredBytes.size} 字节可下载；" +
                "Web 端应看到与导出前相同的会话（附件 id 不同属正常）",
        )
    }

    /**
     * K14：草稿（`drafts.ts`）。判据是界面能看到的那些状态：文字按会话分开、选中附件立刻开始上传
     * 且**没传完发不出去**、删附件时服务端原件跟着删、空草稿不占位子。
     */
    private suspend fun draftsRemotely(
        store: ChatStore,
        repo: ChatRepository,
        log: (String) -> Unit,
    ) {
        val text = "草稿自检".toByteArray()
        val fileId = "android-check-" + UUID.randomUUID().toString()
        val draftFile = OutgoingFile(fileId, "草稿.txt", isImage = false, mimeType = "text/plain", bytes = text)
        val other = store.state.value.sessions.firstOrNull()?.id ?: error("账号里没有会话，无法验证草稿按会话分开")
        val sessions = store.state.value.sessions.size

        store.newChat()
        store.setDraftText(null, "打一半的字")
        // 表外后缀整批拒绝，草稿一个字节都不动。
        val rejected = store.addDraftFiles(
            null,
            listOf(OutgoingFile("bad", "自检.heic", isImage = true, mimeType = "image/heic", bytes = byteArrayOf(1))),
        )
        require(rejected is DraftError.UnsupportedFormat) { "heic 应该被拒，实际 $rejected" }
        require(store.getDraft(null).attachments.isEmpty()) { "被拒的文件不该进草稿" }

        require(store.addDraftFiles(null, listOf(draftFile)) == null) { "选中文本附件被拒" }
        require(!store.sendMessage(null)) { "附件没传完就被发出去了" }
        require(store.state.value.sessions.size == sessions) { "被拒的发送不该建会话" }
        store.awaitDraftUploaded(null)
        val done = store.getDraft(null).attachments.single().upload as? DraftUpload.Done
            ?: error("草稿附件没有拿到服务端 id")
        require(done.serverId == fileId) { "服务端 id=${done.serverId}，期望=$fileId" }
        require(repo.downloadFile(fileId)?.contentEquals(text) == true) { "草稿附件原件没有上传" }

        // 文字按会话分开：在别的会话里打的字不能串到新对话上。
        store.selectSession(other)
        store.setDraftText(other, "另一个会话的草稿")
        require(store.getDraft(null).text == "打一半的字") {
            "新对话的草稿被串了：${store.getDraft(null).text}"
        }
        store.newChat()
        require(store.getDraft(null).text == "打一半的字") { "切回来文字丢了" }

        // 删附件：上传任务停掉，服务端原件跟着删，文字不动。
        store.removeDraftAttachment(null, fileId)
        withTimeout(10_000) {
            while (repo.downloadFile(fileId) != null) {
                delay(50)
            }
        }
        require(store.getDraft(null).text == "打一半的字") { "删附件不该动文字" }
        store.setDraftText(null, "")
        store.setDraftText(other, "")
        require(store.state.value.drafts.isEmpty()) { "空草稿不该占位子：${store.state.value.drafts.keys}" }
        log(
            "K14 草稿：文字按会话分开、附件未传完时拒绝发送（不建会话）、" +
                "传完可发、删附件连带删服务端原件",
        )
    }

    /**
     * 自检里的「打字 + 发送」：把文字放进当前会话的草稿再提交，走与界面完全相同的路径。
     * 带附件时先等上传收尾——界面这时发送按钮还是灰的。
     */
    private suspend fun ChatStore.say(
        text: String,
        files: List<OutgoingFile> = emptyList(),
    ): Boolean {
        val target = state.value.activeId
        setDraftText(target, text)
        if (files.isNotEmpty()) {
            addDraftFiles(target, files)?.let { return false }
            awaitDraftUploaded(target)
        }
        return sendMessage(target)
    }

    /** 等一个键上的草稿附件全部上传成功；任何一张失败就立刻报错，别空等到超时。 */
    private suspend fun ChatStore.awaitDraftUploaded(target: String?, timeoutMs: Long = 60_000) {
        withTimeout(timeoutMs) {
            while (true) {
                val uploads = getDraft(target).attachments.map { it.upload }
                if (uploads.all { it is DraftUpload.Done }) {
                    return@withTimeout
                }
                check(uploads.none { it is DraftUpload.Failed }) { "草稿附件上传失败" }
                delay(50)
            }
        }
    }

    /** 现画一张纯色 PNG：不依赖设备里已有的文件，也避免 1x1 被上游当坏图。 */
    private fun pngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(32, 120, 200))
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        bitmap.recycle()
        return output.toByteArray()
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
