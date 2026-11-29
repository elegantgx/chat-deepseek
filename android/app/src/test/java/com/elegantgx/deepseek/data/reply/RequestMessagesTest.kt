package com.elegantgx.deepseek.data.reply

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 请求上下文规则的契约，逐条对照 `src/services/chat/reply.ts` 的 `toRequestMessages`。
 *
 * 这些规则错了不会报错，只会让模型「记性不对」：失败轮次混进上下文、历史思考没被丢掉、
 * 读链接少了签名导致网页上下文丢失。所以断言到请求体 JSON 这一层。
 */
class RequestMessagesTest {

    private val json = Json

    @Test
    fun `只有成对的提问与可用回答进上下文`() {
        val history = listOf(
            user("问题一"),
            assistant(listOf(Block.text("回答一"))),
            user("失败轮次"),
            assistant(listOf(Block.text("")), status = ReplyStatus.ERROR),
            user("被拒绝轮次"),
            assistant(listOf(Block.text("")), stopReason = "refusal"),
            user("模板轮次"),
            assistant(listOf(Block.text("服务端提示").withTemplate(true))),
        )

        val params = toRequestMessages(history, user("本轮"))

        assertEquals(
            expected(
                """[
                    {"role":"user","content":"问题一"},
                    {"role":"assistant","content":[{"type":"text","text":"回答一"}]},
                    {"role":"user","content":"本轮"}
                ]""",
            ),
            paramsJson(params),
        )
    }

    @Test
    fun `附件按 serverId 变成文件块，没上传的不进请求`() {
        val question = user(
            "看看这两张",
            files = listOf(
                attachment(serverId = "f1", isImage = true),
                attachment(serverId = null, isImage = true),
                attachment(serverId = "f2", isImage = false),
            ),
        )

        val params = toRequestMessages(emptyList(), question)

        assertEquals(
            expected(
                """[{"role":"user","content":[
                    {"type":"image","source":{"type":"file","file_id":"f1"}},
                    {"type":"document","source":{"type":"file","file_id":"f2"}},
                    {"type":"text","text":"看看这两张"}
                ]}]""",
            ),
            paramsJson(params),
        )
    }

    @Test
    fun `没有文字也没有可用附件的提问连同回答一起省略`() {
        val history = listOf(
            user("", files = listOf(attachment(serverId = null, isImage = false))),
            assistant(listOf(Block.text("回答"))),
        )

        val params = toRequestMessages(history, user("本轮"))

        assertEquals(
            expected("""[{"role":"user","content":"本轮"}]"""),
            paramsJson(params),
        )
    }

    @Test
    fun `续写带上本轮思考与读链接，结果块原样回传`() {
        val prefix = assistant(
            listOf(
                Block.thinking("先想", "sig", 100),
                Block.text("半"),
                toolUse("t1"),
                fetchResult("t1", "s"),
                Block.text("完"),
            ),
        )

        val params = toRequestMessages(emptyList(), user("本轮"), prefix = prefix, thinking = true)

        assertEquals(
            expected(
                """[
                    {"role":"user","content":"本轮"},
                    {"role":"assistant","content":[
                        {"type":"thinking","thinking":"先想","signature":"sig"},
                        {"type":"text","text":"半"},
                        {"type":"server_tool_use","id":"t1","name":"deepseek_read_url",
                         "input":{"action":"read_link","url":"https://a.example"},"kind":"read_link"},
                        {"type":"web_fetch_tool_result","tool_use_id":"t1","kind":"read_link",
                         "signature":"s","content":{"type":"web_fetch_result","url":"https://a.example",
                            "content":{"type":"document","source":{"type":"text",
                               "media_type":"text/plain","data":""},"title":"A"},
                            "published_at":null}},
                        {"type":"text","text":"完"}
                    ]}
                ]""",
            ),
            paramsJson(params),
        )
    }

    @Test
    fun `历史思考不回传，空白思考不把两段正文隔开`() {
        val historyAssistant = assistant(
            listOf(Block.text("甲"), Block.thinking("历史思考", "sig", 100), Block.text("乙")),
        )
        val history = listOf(user("问题"), historyAssistant)

        assertEquals(
            expected(
                """[
                    {"role":"user","content":"问题"},
                    {"role":"assistant","content":[
                        {"type":"text","text":"甲"},
                        {"type":"text","text":"\n\n乙"}
                    ]},
                    {"role":"user","content":"本轮"}
                ]""",
            ),
            paramsJson(toRequestMessages(history, user("本轮"))),
            "省略历史思考后，前后正文仍用空行隔开（与 Web 一致）",
        )

        val prefix = assistant(
            listOf(Block.text("甲"), Block.thinking("   ", null, 100), Block.text("乙")),
        )
        assertEquals(
            expected(
                """[
                    {"role":"user","content":"本轮"},
                    {"role":"assistant","content":[{"type":"text","text":"甲乙"}]}
                ]""",
            ),
            paramsJson(toRequestMessages(emptyList(), user("本轮"), prefix = prefix, thinking = true)),
            "空思考既不保留、也不插空行",
        )
    }

    @Test
    fun `没有签名的读链接连调用带结果都不回传`() {
        val prefix = assistant(
            listOf(toolUse("t1"), fetchResult("t1", null), Block.text("答")),
        )

        assertEquals(
            expected(
                """[
                    {"role":"user","content":"本轮"},
                    {"role":"assistant","content":[{"type":"text","text":"答"}]}
                ]""",
            ),
            paramsJson(toRequestMessages(emptyList(), user("本轮"), prefix = prefix)),
        )
    }

    @Test
    fun `系统信息快照只在变化时插入`() {
        val history = listOf(
            user("一"),
            assistant(listOf(Block.text("答一")), latestReminder = "R1"),
            user("二"),
            assistant(listOf(Block.text("答二")), latestReminder = "R1"),
            user("三"),
            assistant(listOf(Block.text("答三")), latestReminder = "R2"),
        )

        val params = toRequestMessages(history, user("本轮"), latestReminder = "R2")

        assertEquals(
            expected(
                """[
                    {"role":"latest_reminder","content":"R1"},
                    {"role":"user","content":"一"},
                    {"role":"assistant","content":[{"type":"text","text":"答一"}]},
                    {"role":"user","content":"二"},
                    {"role":"assistant","content":[{"type":"text","text":"答二"}]},
                    {"role":"latest_reminder","content":"R2"},
                    {"role":"user","content":"三"},
                    {"role":"assistant","content":[{"type":"text","text":"答三"}]},
                    {"role":"user","content":"本轮"}
                ]""",
            ),
            paramsJson(params),
        )
    }

    @Test
    fun `没有非空白正文或思考时不发末尾 assistant`() {
        val blank = assistant(listOf(Block.thinking("   ", "sig", 100), Block.text("   ")))

        assertEquals(
            expected("""[{"role":"user","content":"本轮"}]"""),
            paramsJson(toRequestMessages(emptyList(), user("本轮"), prefix = blank, thinking = true)),
            "空 Prefill 会被服务端拒绝，直接重发原问题",
        )

        // 正文是空白但有有效思考时仍要发：续写靠思考块的签名接上；空白正文原样保留（与 Web 一致）。
        val thinkingOnly = assistant(listOf(Block.thinking("想", "sig", 100), Block.text("   ")))
        assertEquals(
            expected(
                """[
                    {"role":"user","content":"本轮"},
                    {"role":"assistant","content":[
                        {"type":"thinking","thinking":"想","signature":"sig"},
                        {"type":"text","text":"   "}
                    ]}
                ]""",
            ),
            paramsJson(toRequestMessages(emptyList(), user("本轮"), prefix = thinkingOnly, thinking = true)),
        )
    }

    private var seq = 0

    private fun user(content: String, files: List<Attachment> = emptyList()): Message.User =
        Message.user(id = "u${seq++}", content = content, createdAt = 0, files = files)

    private fun assistant(
        blocks: List<Block>,
        status: String = ReplyStatus.DONE,
        stopReason: String? = "end_turn",
        latestReminder: String? = null,
    ): Message.Assistant = Message.assistant(
        id = "a${seq++}",
        createdAt = 0,
        model = "deepseek-flash",
        prefix = true,
        status = status,
        blocks = blocks,
        latestReminder = latestReminder,
    ).withStopReason(stopReason)

    private fun attachment(serverId: String?, isImage: Boolean): Attachment = Attachment.of(
        id = "f${seq++}",
        serverId = serverId,
        name = if (isImage) "图.png" else "文.txt",
        size = 1,
        isImage = isImage,
        mimeType = if (isImage) "image/png" else "text/plain",
    )

    private fun toolUse(id: String): Block = Block.from(
        buildJsonObject {
            put("type", "server_tool_use")
            put("id", id)
            put("name", "deepseek_read_url")
            put("input", buildJsonObject {
                put("action", "read_link")
                put("url", "https://a.example")
            })
            put("kind", "read_link")
        },
    )

    private fun fetchResult(toolUseId: String, signature: String?): Block = Block.from(
        buildJsonObject {
            put("type", "web_fetch_tool_result")
            put("tool_use_id", toolUseId)
            put("kind", "read_link")
            if (signature != null) {
                put("signature", signature)
            }
            put(
                "content",
                buildJsonObject {
                    put("type", "web_fetch_result")
                    put("url", "https://a.example")
                    put(
                        "content",
                        buildJsonObject {
                            put("type", "document")
                            put(
                                "source",
                                buildJsonObject {
                                    put("type", "text")
                                    put("media_type", "text/plain")
                                    put("data", "")
                                },
                            )
                            put("title", "A")
                        },
                    )
                    put("published_at", JsonNull)
                },
            )
        },
    )

    private fun expected(source: String): JsonElement = json.parseToJsonElement(source)

    private fun paramsJson(params: List<MessageParam>): JsonArray =
        JsonArray(params.map { it.json() })
}
