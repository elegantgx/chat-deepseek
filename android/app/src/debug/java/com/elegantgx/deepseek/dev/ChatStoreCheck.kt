package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID

/**
 * 状态层的真机检查：在真服务端上走一遍「列表 → 打开 → 收尾落盘 → 改名 → 删除」。
 *
 * 竞态（删除后写回、读取期间改名）在 JVM 单测里用假后端卡时序；这里要证的是
 * **真版本锁下这些动作能落地**：打开时会话被规范化/收尾，要真的一次 PUT 写回去；
 * 改名走整包保存、删除走 DELETE 且列表同步。会话建完就删，不留在手机上。
 */
internal object ChatStoreCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"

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
                val store = ChatStore(repo, this)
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
                log("状态层检查通过")
            }
        } catch (e: Throwable) {
            log("✗ 状态层检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
