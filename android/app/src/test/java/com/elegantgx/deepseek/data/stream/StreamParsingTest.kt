package com.elegantgx.deepseek.data.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * SSE 分帧与事件映射的纯逻辑测试。
 *
 * 用例的形状来自真机抓到的流（`docs/android-render.md` §5.1）：`message_start, content_block_start,
 * ping, content_block_delta, content_block_stop, message_delta, message_stop`。
 * `ping` 必须被忽略——它出现的次数不确定，把它当事件或当结束都会让界面错乱。
 */
class StreamParsingTest {

    private val parser = StreamEventParser()

    @Test
    fun `多行 data 用换行拼接`() {
        val decoder = SseDecoder()
        assertTrue(decoder.push("data: 第一行").isEmpty())
        assertTrue(decoder.push("data: 第二行").isEmpty())

        val events = decoder.push("")

        assertEquals(1, events.size)
        assertEquals("第一行\n第二行", events.single().data)
    }

    @Test
    fun `注释行与没有 data 的空行都不产生事件`() {
        val decoder = SseDecoder()
        assertTrue(decoder.push(": keep-alive").isEmpty())
        assertTrue(decoder.push("").isEmpty(), "没攒过 data 的空行不该派发")
    }

    @Test
    fun `event 缺省为 message，冒号后的一个空格被吃掉`() {
        val decoder = SseDecoder()
        decoder.push("data:{x:1}")
        val event = decoder.push("").single()

        assertEquals("message", event.event)
        assertEquals("{x:1}", event.data, "冒号后没有空格时不能吃掉第一个字符")
    }

    @Test
    fun `两个事件按空行切开`() {
        val decoder = SseDecoder()
        decoder.push("event: a")
        decoder.push("data: 1")
        val first = decoder.push("").single()
        decoder.push("event: b")
        decoder.push("data: 2")
        val second = decoder.push("").single()

        assertEquals("a" to "1", first.event to first.data)
        assertEquals("b" to "2", second.event to second.data)
    }

    @Test
    fun `真机那一串事件按顺序翻译成类型化事件`() {
        val events = listOf(
            """{"type":"message_start","message":{"id":"m1","usage":{"input_tokens":9,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":1}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"ping"}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"链路打通"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"input_tokens":9,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":2}}""",
            """{"type":"message_stop"}""",
        ).mapNotNull(parser::parse)

        assertEquals(6, events.size, "ping 必须被丢掉")
        assertTrue(events[0] is StreamEvent.MessageStart)
        assertEquals(Usage(9, 0, 0, 1), (events[0] as StreamEvent.MessageStart).usage)
        assertEquals(
            ContentBlock.Text("", emptyList()),
            (events[1] as StreamEvent.BlockStart).block,
        )
        assertEquals(Delta.Text("链路打通"), (events[2] as StreamEvent.BlockDelta).delta)
        assertEquals(StreamEvent.BlockStop(0), events[3])
        val delta = events[4] as StreamEvent.MessageDelta
        assertEquals(StopReason.END_TURN, delta.stopReason)
        assertEquals(2, delta.usage?.outputTokens)
        assertEquals(StreamEvent.MessageStop, events[5])
    }

    @Test
    fun `message_delta 带自动标题且原样保留空白`() {
        // 去空白是状态层的决定（trim 后再判空），解析层只负责搬字段。
        val event = parser.parse(
            """{"type":"message_delta","delta":{"stop_reason":"end_turn","title":" 潮汐是怎么形成的 "},"usage":{"input_tokens":9,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":2}}""",
        ) as StreamEvent.MessageDelta

        assertEquals(" 潮汐是怎么形成的 ", event.title)
    }

    @Test
    fun `message_delta 带拒绝细节与搜索用量`() {
        val event = parser.parse(
            """{"type":"message_delta","delta":{"stop_reason":"refusal","stop_details":{"type":"refusal","category":null,"explanation":null}},"usage":{"input_tokens":3,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":5,"server_tool_use":{"web_search_requests":2,"tool_search":1}}}""",
        ) as StreamEvent.MessageDelta

        assertEquals(StopReason.REFUSAL, event.stopReason)
        assertEquals(
            """{"type":"refusal","category":null,"explanation":null}""",
            event.stopDetails?.toString(),
            "拒绝细节原样保存，不在解析层解释",
        )
        assertEquals(2, event.usage?.webSearchRequests)
        assertEquals(1, event.usage?.toolSearch)
        assertEquals(5, event.usage?.outputTokens)
    }

    @Test
    fun `非法帧一律丢弃而不是传半个下去`() {
        assertNull(parser.parse("""{"type":"content_block_delta","delta":{"type":"text_delta","text":"x"}}"""), "缺 index")
        assertNull(parser.parse("""{"type":"content_block_delta","index":-1,"delta":{"type":"text_delta","text":"x"}}"""), "负 index")
        assertNull(parser.parse("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta"}}"""), "缺 text")
        assertNull(parser.parse("""{"type":"message_delta","delta":{"stop_reason":"whatever"}}"""), "白名单外 stop_reason")
        assertNull(parser.parse("""{"type":"something_new","index":0}"""), "未知类型")
        assertNull(parser.parse("""{"type":"content_block_start","index":0,"content_block":{"type":"mystery"}}"""), "未知块")
        assertNull(parser.parse("不是 JSON"))
    }

    @Test
    fun `思考块与签名增量`() {
        val start = parser.parse(
            """{"type":"content_block_start","index":1,"content_block":{"type":"thinking","thinking":""}}""",
        ) as StreamEvent.BlockStart
        assertEquals(ContentBlock.Thinking("", null), start.block)

        val delta = parser.parse(
            """{"type":"content_block_delta","index":1,"delta":{"type":"signature_delta","signature":"sig"}}""",
        ) as StreamEvent.BlockDelta
        assertEquals(Delta.Signature("sig"), delta.delta)
    }

    @Test
    fun `引用挂在文本块上，非法引用被过滤`() {
        val start = parser.parse(
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":"","citations":[
                {"type":"web_search_result_location","url":"https://a.example","title":"A","cited_text":"x"},
                {"type":"web_search_result_location","title":"缺 url"},
                {"type":"other","url":"https://b.example"}]}}""",
        ) as StreamEvent.BlockStart

        val block = start.block as ContentBlock.Text
        assertEquals(listOf(Citation("https://a.example", "A", "x")), block.citations)
    }

    @Test
    fun `联网工具块原样保留，不在这里猜结构`() {
        val start = parser.parse(
            """{"type":"content_block_start","index":2,"content_block":{"type":"web_search_tool_result","tool_use_id":"t1","kind":"search","content":[]}}""",
        ) as StreamEvent.BlockStart

        val block = start.block as ContentBlock.Opaque
        assertEquals("web_search_tool_result", block.type)
        assertEquals("t1", block.payload["tool_use_id"].toString().trim('"'))
    }
}
