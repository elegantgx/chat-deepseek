package com.elegantgx.deepseek.data.stream

import com.elegantgx.deepseek.data.net.ApiException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 守的是 `POST /api/v1/stream` 的**失败分类**，也就是界面要分别处理的那几种：
 * 协议不对、未登录、流内报错、没走到 `message_stop` 就断。
 *
 * 这几种在真机上不容易稳定复现（要靠额度耗尽、掐网线），用 MockWebServer 构造才可靠。
 */
class StreamClientTest {

    private val server = MockWebServer()
    private val client = StreamClient(OkHttpClient())

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `正常流读到 message_stop 就结束`() {
        server.enqueue(
            sseResponse(
                SseBlock(
                    """{"type":"message_start","message":{"usage":{"input_tokens":3,"cache_creation_input_tokens":0,"cache_read_input_tokens":0,"output_tokens":1}}}""",
                    event = "message_start",
                ),
                SseBlock("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"你好"}}"""),
                SseBlock("""{"type":"message_stop"}"""),
            ),
        )

        val events = runBlocking { client.stream(request()).toList() }

        assertEquals(3, events.size)
        assertEquals(Delta.Text("你好"), (events[1] as StreamEvent.BlockDelta).delta)
        assertEquals(StreamEvent.MessageStop, events.last())
        assertEquals("text/event-stream", server.takeRequest().getHeader("Accept"))
    }

    @Test
    fun `200 但不是事件流按协议错误报`() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"internal_error","message":"被中间层改写了"}}"""),
        )

        val error = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }

        assertEquals("protocol", error.code)
    }

    @Test
    fun `401 保留状态码与错误码`() {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"unauthorized","message":"未登录"}}"""),
        )

        val error = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }

        assertEquals(401, error.status)
        assertEquals("unauthorized", error.code)
        assertEquals("未登录", error.message)
    }

    @Test
    fun `流内 error 帧要抛出而不是当成普通事件`() {
        server.enqueue(
            sseResponse(
                SseBlock(
                    """{"type":"error","error":{"type":"overloaded_error","message":"上游过载"}}""",
                    event = "error",
                ),
            ),
        )

        val error = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }

        assertEquals("stream", error.code)
        assertEquals("上游过载", error.message)
    }

    @Test
    fun `没见到 message_stop 就断流算中断`() {
        server.enqueue(
            sseResponse(SseBlock("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"半句"}}""")),
        )

        val error = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }

        assertEquals("interrupted", error.code)
        assertTrue(error.message.orEmpty().isEmpty(), "原因不猜，留空给界面按中断处理")
    }

    private fun request(): Request = Request.Builder()
        .url(server.url("/api/v1/stream"))
        .header("Accept", "text/event-stream")
        .post("""{"stream":true}""".toRequestBody("application/json".toMediaType()))
        .build()

    /**
     * 一块 SSE 事件。**空行是派发信号**，所以不能用 `trimIndent()` 拼多行字符串——
     * 它会把结尾的空白行删掉，最后一个事件就永远不派发（写测试第一版时踩过）。
     */
    private data class SseBlock(val data: String, val event: String? = null) {
        fun render(): String = (event?.let { "event: $it\n" } ?: "") + "data: $data\n\n"
    }

    private fun sseResponse(vararg blocks: SseBlock): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream; charset=utf-8")
        .setBody(blocks.joinToString("") { it.render() })
}
