package com.elegantgx.deepseek.data.net

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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
