package com.elegantgx.deepseek.data.net

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * CSRF 的两个方向：**该带的时候必须带**（新建客户端、写请求前现取），
 * **不该带的时候别多问一次**（登录本身不需要，也不该先打一发 `/auth/me`）。
 *
 * 这条是真机上踩出来的：`restore()` 之后新建的客户端内存里没有 token，
 * 第一个写请求直接吃 403 `invalid_csrf`。
 */
class ApiClientTest {

    private val server = MockWebServer()

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test(timeout = 15_000)
    fun `新建客户端的第一个写请求会先取 CSRF`() {
        server.enqueue(meResponse("csrf-9"))
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody("data: {\"type\":\"message_stop\"}\n\n"),
        )

        val api = client()
        runBlocking {
            api.streamMessage(buildJsonObject { put("model", "deepseek-flash") }).toList()
        }

        val first = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/me", first.path, "必须先取 token")
        val second = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/stream", second.path)
        assertEquals("csrf-9", second.getHeader("X-CSRF-Token"))
        assertEquals("text/event-stream", second.getHeader("Accept"))
    }

    @Test(timeout = 15_000)
    fun `登录不会先打一发 me`() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "chat_deepseek_session=tok; Path=/; HttpOnly")
                .setBody("""{"user":{"id":"u1","username":"owner"},"csrf":"csrf-1","expiresAt":1}"""),
        )

        val session = runBlocking { client().login("owner", "pw") }

        assertEquals("csrf-1", session.csrf)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/login", request.path)
        assertNull(request.getHeader("X-CSRF-Token"), "登录不该带 CSRF")
        assertEquals(1, server.requestCount, "登录不该额外发 me")
    }

    @Test(timeout = 15_000)
    fun `改用户名带 CSRF 与正确的信封`() {
        server.enqueue(meResponse("csrf-2"))
        server.enqueue(MockResponse().setResponseCode(204))

        runBlocking { client().changeUsername("gx") }

        val me = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/me", me.path, "写请求前必须先取 CSRF")
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/auth/username", request.path)
        assertEquals("csrf-2", request.getHeader("X-CSRF-Token"))
        assertEquals("""{"username":"gx"}""", request.body.readUtf8())
    }

    @Test(timeout = 15_000)
    fun `改密码带当前密码与新密码`() {
        server.enqueue(meResponse("csrf-3"))
        server.enqueue(MockResponse().setResponseCode(204))

        runBlocking { client().changePassword("old-pass", "new-pass-1") }

        val me = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/me", me.path)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/password", request.path)
        assertEquals("csrf-3", request.getHeader("X-CSRF-Token"))
        assertEquals(
            """{"currentPassword":"old-pass","newPassword":"new-pass-1"}""",
            request.body.readUtf8(),
        )
    }

    @Test(timeout = 15_000)
    fun `朗读请求带 CSRF 与正确的 JSON`() {
        server.enqueue(meResponse("csrf-3"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/pcm")
                .setBody(Buffer().write(byteArrayOf(1, 2, 3, 4))),
        )

        val chunks = runBlocking { client().synthesizeSpeech("你好").toList() }

        // 裸 PCM 按块透传，界面/播放器拿到的是同样的字节。
        assertEquals(listOf<Byte>(1, 2, 3, 4), chunks.flatMap { it.toList() })
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS), "写请求前必须先取 CSRF")
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/speech/tts", request.path)
        assertEquals("POST", request.method)
        assertEquals("csrf-3", request.getHeader("X-CSRF-Token"))
        assertEquals("audio/pcm", request.getHeader("Accept"))
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"text\":\"你好\""))
        assertTrue(body.contains("\"voice_id\":\"stella\""))
        assertTrue(body.contains("\"format\":\"pcm\""))
        assertTrue(body.contains("\"filter_markdown\":true"))
    }

    @Test(timeout = 15_000)
    fun `朗读失败按 JSON 信封归一`() {
        server.enqueue(meResponse("csrf-4"))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"invalid_request","message":"正文为空"}}"""),
        )

        val error = runCatching {
            runBlocking { client().synthesizeSpeech("").toList() }
        }.exceptionOrNull()

        assertTrue(error is ApiException)
        assertEquals(400, (error as ApiException).status)
        assertEquals("正文为空", error.message)
    }

    @Test(timeout = 15_000)
    fun `语音识别走 multipart 上传 WAV 并取回文字`() {
        server.enqueue(meResponse("csrf-5"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"text":" 你好呀 "}"""),
        )

        val text = runBlocking { client().transcribe(byteArrayOf(1, 2, 3, 4)) }

        // 服务端可能带首尾空白；界面直接用它拼草稿，所以在这里 trim 干净。
        assertEquals("你好呀", text)
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS), "写请求前必须先取 CSRF")
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/speech/asr", request.path)
        assertEquals("csrf-5", request.getHeader("X-CSRF-Token"))
        assertTrue(
            request.getHeader("Content-Type")!!.startsWith("multipart/form-data"),
            "必须是 multipart，服务端按文件收",
        )
        val body = request.body.readUtf8()
        assertTrue(body.contains("name=\"file\""), "字段名必须是 file")
        assertTrue(body.contains("recording.wav"), "文件名给个 .wav，服务端据此认格式")
        assertTrue(body.contains("audio/wav"))
    }

    @Test(timeout = 15_000)
    fun `语音识别响应缺 text 按协议错误抛出`() {
        server.enqueue(meResponse("csrf-6"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"ok":true}"""),
        )

        val error = runCatching { runBlocking { client().transcribe(byteArrayOf(1, 2)) } }
            .exceptionOrNull()

        assertTrue(error is ApiException)
        assertEquals("protocol", (error as ApiException).code)
    }

    private fun client(): ApiClient = ApiClient(
        target = ServerTarget.Remote(server.url("/").toString().trimEnd('/')),
        http = OkHttpClient(),
        cookies = CookieJar.NO_COOKIES,
    )

    private fun meResponse(csrf: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"user":{"id":"u1","username":"owner"},"csrf":"$csrf","expiresAt":1,"hasApiKey":false}""")
}
