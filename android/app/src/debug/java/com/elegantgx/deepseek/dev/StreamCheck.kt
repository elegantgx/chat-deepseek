package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import com.elegantgx.deepseek.data.reply.applyEvent
import com.elegantgx.deepseek.data.reply.canContinueReply
import com.elegantgx.deepseek.data.reply.getThinkingSeconds
import com.elegantgx.deepseek.data.reply.settleReply
import com.elegantgx.deepseek.data.reply.toRequestMessages
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StreamEvent
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File

/**
 * 流式回复的真机检查：走**产品自己的** `ApiClient.streamMessage`，不是另写一套读流代码。
 *
 * JVM 单测覆盖了分帧与事件映射，这里要证的是真服务端上那几件只有设备能验的事：
 * POST 带上 CSRF 能过、`ping` 混在流里不影响、正文能拼出来、`message_stop` 能正常收尾。
 *
 * 复用 [PersistentSessionCheck] 的账本（`files/selfcheck/accounts.json`）与它刚起的服务：
 * 没有登录态就跳过，而不是在这里再造一个登录流程。
 */
internal object StreamCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"

    /** 与 `src/services/chat/store.ts` 的 SYSTEM_PROMPT 一致；空串会让上游行为不同。 */
    private const val SYSTEM_PROMPT = "该助手为DeepSeek，由深度求索公司创造。"

    private const val QUESTION = "只回复四个字：链路打通"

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
            seed(profiles)

            runBlocking {
                val target = LocalTargetResolver(local).resolve()
                if (target == null) {
                    log("E 跳过：服务没在跑")
                    return@runBlocking
                }
                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    log("E 跳过：没有登录态（先跑出 D1）")
                    return@runBlocking
                }
                val manager = SessionManager(http, profiles, credentials)
                val api = manager.client(target, PROFILE, ACCOUNT)

                val body = buildJsonObject {
                    put("model", "deepseek-flash")
                    put("system", SYSTEM_PROMPT)
                    put(
                        "messages",
                        buildJsonArray {
                            addJsonObject {
                                put("role", "user")
                                put("content", QUESTION)
                            }
                        },
                    )
                    put("thinking", buildJsonObject { put("type", "disabled") })
                    put("tools", buildJsonArray {})
                    put("safety_check", buildJsonObject { put("level", "high") })
                }

                val started = System.currentTimeMillis()
                var firstEventMs = -1L
                val kinds = LinkedHashSet<String>()
                val text = StringBuilder()
                var stopReason = ""
                var usage = ""

                // 归并走的是产品自己的 `applyEvent`：这里同时验证「真流 → 消息」这一段，
                // 而不是再写一份「把正文拼起来」的影子实现。
                var reply = Message.assistant(
                    id = "selfcheck",
                    createdAt = started,
                    model = "deepseek-flash",
                    thinking = false,
                    search = false,
                )
                val blockIndexes = mutableMapOf<Int, Int>()

                api.streamMessage(body).collect { event ->
                    if (firstEventMs < 0) {
                        firstEventMs = System.currentTimeMillis() - started
                    }
                    kinds += event.kind()
                    reply = applyEvent(reply, event, System.currentTimeMillis(), blockIndexes)
                    when (event) {
                        is StreamEvent.BlockDelta -> when (val delta = event.delta) {
                            is Delta.Text -> text.append(delta.text)
                            else -> Unit
                        }

                        is StreamEvent.MessageDelta -> {
                            stopReason = event.stopReason.name
                            usage = event.usage?.let { "out=${it.outputTokens}" }.orEmpty()
                        }

                        else -> Unit
                    }
                }

                reply = settleReply(reply, ReplyStatus.DONE, System.currentTimeMillis())

                log("E1 事件数=${kinds.size} 类型=${kinds.joinToString(",")}")
                log("E2 首个事件 ${firstEventMs}ms 正文 ${text.length} 字：「${text.toString().take(40)}」")
                log("E3 stop_reason=$stopReason $usage 用时=${System.currentTimeMillis() - started}ms")
                log(
                    "E4 归并：块=${reply.blocks.size} 正文=${reply.text.length} 字 " +
                        "状态=${reply.status} 可续写=${canContinueReply(reply)}",
                )
                val params = toRequestMessages(
                    history = emptyList(),
                    question = Message.user(id = "q", content = QUESTION, createdAt = started),
                )
                val roles = params.joinToString(",") { (it.json()["role"] as JsonPrimitive).content }
                log("E5 请求上下文：${params.size} 条，角色=$roles")
                require(text.isNotEmpty()) { "一个正文字符都没收到" }
                require(stopReason.isNotEmpty()) { "没有收到 stop_reason" }
                require(reply.text == text.toString()) { "归并后的正文与逐字拼出来的不一致" }
                require(params.size == 1) { "空历史时请求上下文应只有本轮提问" }
                require(body["messages"] == JsonArray(params.map { it.json() })) {
                    "组装的请求上下文与实发的 messages 不一致"
                }
                // 思考块只在开启深度思考时出现；这一轮没开就跳过，不打印假数据。
                val thinking = reply.blocks.filterIsInstance<Block.Thinking>().firstOrNull()
                val from = thinking?.startedAt
                val to = thinking?.endedAt
                if (from != null && to != null) {
                    log("E6 思考用时=${getThinkingSeconds(from, to)}s")
                }
                log("流式检查通过")
            }
        } catch (e: Throwable) {
            log("✗ 流式检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun StreamEvent.kind(): String = when (this) {
        is StreamEvent.MessageStart -> "message_start"
        is StreamEvent.BlockStart -> "block_start"
        is StreamEvent.BlockDelta -> "block_delta"
        is StreamEvent.BlockStop -> "block_stop"
        is StreamEvent.MessageDelta -> "message_delta"
        StreamEvent.MessageStop -> "message_stop"
    }

    private fun seed(profiles: ProfileStore) {
        if (profiles.load().account(PROFILE, ACCOUNT) != null) {
            return
        }
        profiles.update { book ->
            book.copy(
                profiles = book.profiles + ServerProfile(
                    id = PROFILE,
                    kind = ServerProfile.Kind.LOCAL,
                    displayName = "本机",
                    accounts = listOf(Account(ACCOUNT, "owner")),
                ),
            )
        }
    }
}
