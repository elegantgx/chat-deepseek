package com.elegantgx.deepseek.data.stream

import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.support.MockServerRule
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StreamClientTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server
    private val client = StreamClient(OkHttpClient())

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
    fun `200 但不是事件流按协议错误报，401 保留状态码与错误码`() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"internal_error","message":"被中间层改写了"}}"""),
        )
        val protocol = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }
        assertEquals("protocol", protocol.code)

        server.enqueue(
            MockResponse().setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"unauthorized","message":"未登录"}}"""),
        )
        val unauthorized = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }
        assertEquals(401, unauthorized.status)
        assertEquals("unauthorized", unauthorized.code)
        assertEquals("未登录", unauthorized.message)
    }

    @Test
    fun `流内 error 帧抛出，没见到 message_stop 就断流算中断`() {
        server.enqueue(
            sseResponse(
                SseBlock(
                    """{"type":"error","error":{"type":"overloaded_error","message":"上游过载"}}""",
                    event = "error",
                ),
            ),
        )
        val streamError = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }
        assertEquals("stream", streamError.code)
        assertEquals("上游过载", streamError.message)

        server.enqueue(
            sseResponse(SseBlock("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"半句"}}""")),
        )
        val interrupted = assertFailsWith<ApiException> { runBlocking { client.stream(request()).toList() } }
        assertEquals("interrupted", interrupted.code)
        assertTrue(interrupted.message.orEmpty().isEmpty(), "原因不猜，留空给界面按中断处理")
    }

    private fun request(): Request = Request.Builder()
        .url(server.url("/api/v1/stream"))
        .header("Accept", "text/event-stream")
        .post("""{"stream":true}""".toRequestBody("application/json".toMediaType()))
        .build()

        private data class SseBlock(val data: String, val event: String? = null) {
        fun render(): String = (event?.let { "event: $it\n" } ?: "") + "data: $data\n\n"
    }

    private fun sseResponse(vararg blocks: SseBlock): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/event-stream; charset=utf-8")
        .setBody(blocks.joinToString("") { it.render() })
}
