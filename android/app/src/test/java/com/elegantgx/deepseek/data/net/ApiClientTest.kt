package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.support.MockServerRule
import com.elegantgx.deepseek.support.apiClient
import com.elegantgx.deepseek.support.loggedInApi
import com.elegantgx.deepseek.support.meResponse
import com.elegantgx.deepseek.support.sessionsPayload
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiClientTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server

    @Test(timeout = 15_000)
    fun `新建客户端的第一个写请求会先取 CSRF`() {
        server.enqueue(meResponse("csrf-9"))
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody("data: {\"type\":\"message_stop\"}\n\n"),
        )

        runBlocking {
            server.apiClient().streamMessage(buildJsonObject { put("model", "deepseek-flash") }).toList()
        }

        val first = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/me", first.path, "必须先取 token")
        val second = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/stream", second.path)
        assertEquals("csrf-9", second.getHeader("X-CSRF-Token"))
        assertEquals("text/event-stream", second.getHeader("Accept"))
    }

    @Test(timeout = 15_000)
    fun `导入用流式请求体，Content-Length 与 payload 一致`() = runBlocking {
        val payload = sessionsPayload(
            SessionDoc.empty("s1", "一", 1),
            SessionDoc.empty("s2", "二", 2),
        )
        val api = server.loggedInApi()
        server.enqueue(MockResponse().setResponseCode(204))

        api.importSessions(payload)

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/import", request.path)
        assertEquals("csrf-1", request.getHeader("X-CSRF-Token"))
        assertEquals("application/json", request.getHeader("Content-Type")?.substringBefore(';'))
        assertEquals(payload.byteLength.toString(), request.getHeader("Content-Length"))
        val body = request.body.readUtf8()
        assertEquals(payload.byteLength, body.toByteArray().size.toLong())
        val sessions = Json.parseToJsonElement(body).jsonObject["sessions"]!!.jsonArray
        assertEquals(listOf("s1", "s2"), sessions.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test(timeout = 15_000)
    fun `登录不会先打一发 me`() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "chat_deepseek_session=tok; Path=/; HttpOnly")
                .setBody("""{"user":{"id":"u1","username":"owner"},"csrf":"csrf-1","expiresAt":1}"""),
        )

        val session = runBlocking { server.apiClient().login("owner", "pw") }

        assertEquals("csrf-1", session.csrf)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/auth/login", request.path)
        assertNull(request.getHeader("X-CSRF-Token"), "登录不该带 CSRF")
        assertEquals(1, server.requestCount, "登录不该额外发 me")
    }

    @Test(timeout = 15_000)
    fun `改用户名与密码都带 CSRF 与正确的信封`() {
        server.enqueue(meResponse("csrf-2"))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))

        runBlocking {
            val api = server.apiClient()
            api.changeUsername("gx")
            api.changePassword("old-pass", "new-pass-1")
        }

        assertEquals("/api/v1/auth/me", assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
        val username = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", username.method)
        assertEquals("/api/v1/auth/username", username.path)
        assertEquals("csrf-2", username.getHeader("X-CSRF-Token"))
        assertEquals("""{"username":"gx"}""", username.body.readUtf8())

        val password = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", password.method)
        assertEquals("/api/v1/auth/password", password.path)
        assertEquals("csrf-2", password.getHeader("X-CSRF-Token"))
        assertEquals(
            """{"currentPassword":"old-pass","newPassword":"new-pass-1"}""",
            password.body.readUtf8(),
        )
    }

    @Test(timeout = 15_000)
    fun `朗读请求带 CSRF 与正确的 JSON，失败按信封归一`() {
        server.enqueue(meResponse("csrf-3"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/pcm")
                .setBody(Buffer().write(byteArrayOf(1, 2, 3, 4))),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"invalid_request","message":"正文为空"}}"""),
        )

        runBlocking {
            val api = server.apiClient()
            val chunks = api.synthesizeSpeech("你好").toList()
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

            val error = runCatching { api.synthesizeSpeech("").toList() }.exceptionOrNull()
            assertTrue(error is ApiException)
            assertEquals(400, (error as ApiException).status)
            assertEquals("正文为空", error.message)
        }
    }

    @Test(timeout = 15_000)
    fun `语音识别走 multipart 上传 WAV，缺 text 按协议错误抛出`() {
        server.enqueue(meResponse("csrf-5"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"text":" 你好呀 "}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"ok":true}"""),
        )

        runBlocking {
            val api = server.apiClient()
            assertEquals("你好呀", api.transcribe(byteArrayOf(1, 2, 3, 4)))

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

            val error = runCatching { api.transcribe(byteArrayOf(1, 2)) }.exceptionOrNull()
            assertTrue(error is ApiException)
            assertEquals("protocol", (error as ApiException).code)
        }
    }
}
