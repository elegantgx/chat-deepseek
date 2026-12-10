package com.elegantgx.deepseek.data.settings

import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.support.MockServerRule
import com.elegantgx.deepseek.support.apiClient
import com.elegantgx.deepseek.support.jsonBody
import com.elegantgx.deepseek.support.jsonResponse
import com.elegantgx.deepseek.support.loggedInApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsRepositoryTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server

    @Test(timeout = 15_000)
    fun `读取设置保留未知键`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(
            jsonResponse(
                200,
                """{"preferences":{"thinking":true,"search":true,"location":{"kind":"auto"},"future":1},"hasApiKey":true,"updatedAt":42}""",
            ),
        )

        val snapshot = SettingsRepository(api).load()

        assertTrue(snapshot.hasApiKey)
        assertTrue(snapshot.preferences.thinking)
        assertTrue(snapshot.preferences.search)
        assertEquals("""{"kind":"auto"}""", snapshot.preferences.location.toString())
        assertEquals("1", snapshot.preferences.raw["future"]?.jsonPrimitive?.content)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/settings", request.path)
        assertEquals("GET", request.method)
    }

    @Test(timeout = 15_000)
    fun `保存偏好是整包替换`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(
            jsonResponse(200, """{"preferences":{"thinking":true},"hasApiKey":false,"updatedAt":9}"""),
        )
        val prefs = Preferences.empty().withThinking(true).withThemePreference("dark")

        val saved = SettingsRepository(api).save(prefs)

        assertFalse(saved.hasApiKey)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/settings", request.path)
        val sent = request.jsonBody()["preferences"]?.jsonObject
        assertEquals(prefs.raw, sent, "PUT 的就是调用方给的那一份")
    }

    @Test(timeout = 15_000)
    fun `偏好不合法时原样抛出错误码`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(
            jsonResponse(400, """{"error":{"code":"invalid_preferences","message":"设置内容不合法"}}"""),
        )

        val error = assertFailsWith<ApiException> {
            SettingsRepository(api).save(Preferences.empty())
        }

        assertEquals(400, error.status)
        assertEquals("invalid_preferences", error.code)
    }

    @Test(timeout = 15_000)
    fun `保存 Key 只回 hasApiKey`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(jsonResponse(200, """{"hasApiKey":true}"""))

        assertTrue(SettingsRepository(api).setApiKey("  sk-test  "))

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/settings/api-key", request.path)
        assertEquals("sk-test", request.jsonBody()["apiKey"]?.jsonPrimitive?.content, "前后空白要去掉")
    }

    @Test(timeout = 15_000)
    fun `空 Key 在本地就被挡住`() {
        val api = server.apiClient()

        assertFailsWith<IllegalArgumentException> { runBlocking { SettingsRepository(api).setApiKey("  ") } }

        assertEquals(0, server.requestCount, "不该发出任何请求")
    }

    @Test(timeout = 15_000)
    fun `清除 Key 走 DELETE`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(jsonResponse(200, """{"hasApiKey":false}"""))

        assertFalse(SettingsRepository(api).clearApiKey())

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/settings/api-key", request.path)
    }

    @Test(timeout = 15_000)
    fun `校验候选 Key 提交并接受 204`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(MockResponse().setResponseCode(204))

        SettingsRepository(api).verifyApiKey("sk-candidate")

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/settings/api-key/verify", request.path)
        assertEquals("sk-candidate", request.jsonBody()["apiKey"]?.jsonPrimitive?.content)
    }

    @Test(timeout = 15_000)
    fun `不传候选 Key 时用服务端已存的那把`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(MockResponse().setResponseCode(204))

        SettingsRepository(api).verifyApiKey()

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertNull(request.jsonBody()["apiKey"], "不带 apiKey 字段，服务端才会用已存的那把")
    }

    @Test(timeout = 15_000)
    fun `上游拒绝 Key 的 401 不被当成会话过期`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(
            jsonResponse(401, """{"error":{"message":"Authentication Fails","type":"authentication_error"}}"""),
        )

        val error = assertFailsWith<ApiException> {
            SettingsRepository(api).verifyApiKey("sk-bad")
        }

        assertEquals(401, error.status)
        assertEquals("POST", assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).method)
        assertEquals(2, server.requestCount)
    }
}
