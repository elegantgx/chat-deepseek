package com.elegantgx.deepseek.data.reply

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyError
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.stream.Citation
import com.elegantgx.deepseek.data.stream.ContentBlock
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import com.elegantgx.deepseek.data.stream.Usage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 流式归并与收尾的契约，逐条对照 `src/services/chat/reply.ts`。
 *
 * 这里断言的是**存下来的 JSON**，不是内存里的对象：两边写的是同一份会话，块顺序、思考块的
 * 起止时间、拒绝轮次丢掉哪些块，都要能被 Web 读到同样的结果。
 */
class ReplyStreamTest {

    private val json = Json

    @Test
    fun `流式事件按序归并成消息`() {
        val citation = Citation("https://a.example", "A", "x")
        val reply = reply().fold(
            listOf(
                StreamEvent.MessageStart(Usage(9, 0, 0, 1)) to 100,
                StreamEvent.BlockStart(0, ContentBlock.Text("", emptyList())) to 100,
                StreamEvent.BlockStart(1, ContentBlock.Thinking("先想", null)) to 100,
                StreamEvent.BlockDelta(0, Delta.Text("你")) to 100,
                StreamEvent.BlockDelta(0, Delta.Text("好")) to 100,
                StreamEvent.BlockDelta(1, Delta.Thinking("一想")) to 100,
                StreamEvent.BlockDelta(1, Delta.Signature("sig")) to 100,
                StreamEvent.BlockStop(1) to 130,
                StreamEvent.BlockDelta(0, Delta.CitationAppend(citation)) to 140,
                StreamEvent.BlockStop(0) to 140,
                StreamEvent.MessageDelta(StopReason.END_TURN, null, Usage(9, 0, 0, 7)) to 140,
                StreamEvent.MessageStop to 140,
            ),
        )

        assertEquals(ReplyStatus.STREAMING, reply.status)
        assertEquals("end_turn", reply.stopReason)
        assertNull(reply.stopDetails)
        assertEquals(7L, reply.usage?.outputTokens)
        assertEquals("你好", reply.text)
        assertEquals(
            json.parseToJsonElement(
                """[
                    {"type":"text","text":"你好","citations":[
                        {"type":"web_search_result_location","url":"https://a.example","title":"A",
                         "cited_text":"x","encrypted_index":""}]},
                    {"type":"thinking","thinking":"先想一想","signature":"sig",
                     "startedAt":100,"endedAt":130}
                ]""",
            ),
            blocksJson(reply),
        )
    }

    @Test
    fun `没有用量的 message_delta 保留上一次用量`() {
        val reply = reply().fold(
            listOf(
                StreamEvent.MessageStart(Usage(9, 0, 0, 1)) to 100,
                StreamEvent.MessageDelta(StopReason.END_TURN, null, null) to 100,
            ),
        )

        assertEquals(9L, reply.usage?.inputTokens)
        assertEquals(1L, reply.usage?.outputTokens)
    }

    @Test
    fun `跳过的客户端工具块不占位，但会关掉续写`() {
        val toolUse = ContentBlock.Opaque(
            "tool_use",
            buildJsonObject {
                put("type", "tool_use")
                put("id", "toolu_1")
                put("name", "web_search")
            },
        )
        val reply = reply().fold(
            listOf(
                StreamEvent.BlockStart(0, toolUse) to 100,
                StreamEvent.BlockStart(1, ContentBlock.Text("", emptyList())) to 100,
                StreamEvent.BlockDelta(1, Delta.Text("回答")) to 100,
            ),
        )

        assertFalse(reply.prefix)
        assertEquals("回答", reply.text)
        assertEquals(1, reply.blocks.size, "被跳过的块不能占下标")
    }

    @Test
    fun `拒绝轮次收尾丢掉思考与正文，只留工具块`() {
        val refusalDetails = json.parseToJsonElement(
            """{"type":"refusal","category":null,"explanation":null}""",
        ) as JsonObject
        val reply = reply(
            blocks = listOf(
                Block.thinking("想", "sig", 100),
                Block.text("不能回答"),
                searchResult("t1"),
            ),
        ).fold(
            listOf(StreamEvent.MessageDelta(StopReason.REFUSAL, refusalDetails, null) to 200),
        )

        val settled = settleReply(reply, ReplyStatus.DONE, 300)

        assertEquals(refusalDetails, settled.stopDetails)
        assertEquals(ReplyStatus.DONE, settled.status)
        assertEquals(
            json.parseToJsonElement("""[{"type":"web_search_tool_result","tool_use_id":"t1","kind":"search","content":[]}]"""),
            blocksJson(settled),
            "拒绝轮次的思考与正文按协议要求丢弃，工具块保留",
        )
    }

    @Test
    fun `收尾给未结束的思考块补结束时间并记下错误`() {
        val error = ReplyError.of("network", "连接失败")
        val reply = reply(blocks = listOf(Block.thinking("想", null, 100), Block.text("正文")))

        val settled = settleReply(reply, ReplyStatus.ERROR, 5_000, error)

        assertEquals(ReplyStatus.ERROR, settled.status)
        assertEquals(error, settled.error)
        assertEquals(
            json.parseToJsonElement(
                """[
                    {"type":"thinking","thinking":"想","startedAt":100,"endedAt":5000},
                    {"type":"text","text":"正文","citations":[]}
                ]""",
            ),
            blocksJson(settled),
        )
    }

    @Test
    fun `只有达到输出上限或被停止的回复可以续写`() {
        assertTrue(canContinueReply(reply(status = ReplyStatus.DONE, stopReason = "max_tokens")))
        assertTrue(canContinueReply(reply(status = ReplyStatus.STOPPED)), "用户停止后可以接着写")
        assertFalse(canContinueReply(reply(status = ReplyStatus.DONE, stopReason = "end_turn")))
        assertFalse(canContinueReply(reply(status = ReplyStatus.ERROR)), "报错回复不续写")
        assertFalse(canContinueReply(reply(prefix = false)))
        assertFalse(canContinueReply(reply(status = ReplyStatus.DONE, stopReason = "refusal")))
        assertFalse(canContinueReply(reply(status = ReplyStatus.DONE, stopReason = "tool_use")))
        assertFalse(
            canContinueReply(reply(status = ReplyStatus.STOPPED, blocks = listOf(searchResult("t1")))),
            "本轮有服务端工具块时不续写",
        )
        assertFalse(
            canContinueReply(
                reply(
                    status = ReplyStatus.STOPPED,
                    blocks = listOf(Block.text("服务端提示").withTemplate(true)),
                ),
            ),
            "模板提示不能当前缀",
        )
    }

    @Test
    fun `思考用时至少一秒`() {
        assertEquals(1L, getThinkingSeconds(0, 400))
        assertEquals(2L, getThinkingSeconds(0, 1_700))
        assertEquals(1L, getThinkingSeconds(1_700, 1_600))
    }

    private fun searchResult(toolUseId: String): Block = Block.from(
        buildJsonObject {
            put("type", "web_search_tool_result")
            put("tool_use_id", toolUseId)
            put("kind", "search")
            put("content", JsonArray(emptyList()))
        },
    )

    private fun reply(
        blocks: List<Block> = emptyList(),
        status: String = ReplyStatus.PENDING,
        prefix: Boolean = true,
        stopReason: String? = null,
    ): Message.Assistant = Message.assistant(
        id = "a1",
        createdAt = 0,
        model = "deepseek-flash",
        thinking = false,
        search = false,
        prefix = prefix,
        status = status,
        blocks = blocks,
    ).withStopReason(stopReason)

    private fun Message.Assistant.fold(events: List<Pair<StreamEvent, Long>>): Message.Assistant {
        val indexes = mutableMapOf<Int, Int>()
        var current = this
        for ((event, now) in events) {
            current = applyEvent(current, event, now, indexes)
        }
        return current
    }

    private fun blocksJson(reply: Message.Assistant) = JsonArray(reply.blocks.map { it.raw })
}
