package com.elegantgx.deepseek.data.settings

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.ServerTarget
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 设置与 Key 的契约：`preferences` 整包替换（所以更新必须基于读到的内容改）、
 * Key 明文永远读不回来、verify 的 401 是上游拒绝而不是会话过期；SetApiKey("") 会被挡在本地。
 */
class SettingsRepositoryTest {

    private val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test(timeout = 15_000)
    fun `读取设置保留未知键`() = runBlocking {
        val api = loggedIn()
        server.enqueue(
            jsonResponse(
                200,
                """{"preferences":{"thinking":true,"search":true,"location":{"kind":"auto"},"future":1},"hasApiKey":true,"updatedAt":42}""",
            ),
        )

        val snapshot = SettingsRepository(api).load()

        assertTrue(snapshot.hasApiKey)
        assertEquals(42, snapshot.updatedAt)
        assertTrue(snapshot.preferences.thinking)
        assertTrue(snapshot.preferences.search)
        assertEquals("""{"kind":"auto"}""", snapshot.preferences.location.toString())
        assertEquals("1", snapshot.preferences.raw["future"]?.jsonPrimitive?.content)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/settings", request.path)
        assertEquals("GET", request.method)
    }

    @Test(timeout = 15_000)
    fun `缺字段的偏好用默认值`() = runBlocking {
        val api = loggedIn()
        server.enqueue(jsonResponse(200, """{"preferences":{}}"""))

        val snapshot = SettingsRepository(api).load()

        assertFalse(snapshot.hasApiKey)
        assertFalse(snapshot.preferences.thinking)
        assertFalse(snapshot.preferences.search)
        assertNull(snapshot.preferences.locale)
        assertNull(snapshot.preferences.themePreference)
    }

    @Test(timeout = 15_000)
    fun `保存偏好是整包替换`() = runBlocking {
        val api = loggedIn()
        server.enqueue(
            jsonResponse(200, """{"preferences":{"thinking":true},"hasApiKey":false,"updatedAt":9}"""),
        )
        val prefs = Preferences.empty().withThinking(true).withThemePreference("dark")

        val saved = SettingsRepository(api).save(prefs)

        assertEquals(9, saved.updatedAt)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/settings", request.path)
        val sent = request.bodyBody()["preferences"]?.jsonObject
        assertEquals(prefs.raw, sent, "PUT 的就是调用方给的那一份")
    }

    @Test(timeout = 15_000)
    fun `偏好不合法时原样抛出错误码`() = runBlocking {
        val api = loggedIn()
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
        val api = loggedIn()
        server.enqueue(jsonResponse(200, """{"hasApiKey":true}"""))

        assertTrue(SettingsRepository(api).setApiKey("  sk-test  "))

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/settings/api-key", request.path)
        assertEquals("sk-test", request.bodyBody()["apiKey"]?.jsonPrimitive?.content, "前后空白要去掉")
    }

    @Test(timeout = 15_000)
    fun `空 Key 在本地就被挡住`() {
        val api = ApiClient(
            target = ServerTarget.Remote(server.url("/").toString().trimEnd('/')),
            http = OkHttpClient(),
            cookies = CookieJar.NO_COOKIES,
        )

        assertFailsWith<IllegalArgumentException> { runBlocking { SettingsRepository(api).setApiKey("  ") } }

        assertEquals(0, server.requestCount, "不该发出任何请求")
    }

    @Test(timeout = 15_000)
    fun `清除 Key 走 DELETE`() = runBlocking {
        val api = loggedIn()
        server.enqueue(jsonResponse(200, """{"hasApiKey":false}"""))

        assertFalse(SettingsRepository(api).clearApiKey())

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/settings/api-key", request.path)
    }

    @Test(timeout = 15_000)
    fun `校验候选 Key 提交并接受 204`() = runBlocking {
        val api = loggedIn()
        server.enqueue(MockResponse().setResponseCode(204))

        SettingsRepository(api).verifyApiKey("sk-candidate")

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/settings/api-key/verify", request.path)
        assertEquals("sk-candidate", request.bodyBody()["apiKey"]?.jsonPrimitive?.content)
    }

    @Test(timeout = 15_000)
    fun `不传候选 Key 时用服务端已存的那把`() = runBlocking {
        val api = loggedIn()
        server.enqueue(MockResponse().setResponseCode(204))

        SettingsRepository(api).verifyApiKey()

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertNull(request.bodyBody()["apiKey"], "不带 apiKey 字段，服务端才会用已存的那把")
    }

    @Test(timeout = 15_000)
    fun `上游拒绝 Key 的 401 不被当成会话过期`() = runBlocking {
        val api = loggedIn()
        server.enqueue(
            jsonResponse(401, """{"error":{"message":"Authentication Fails","type":"authentication_error"}}"""),
        )

        val error = assertFailsWith<ApiException> {
            SettingsRepository(api).verifyApiKey("sk-bad")
        }

        assertEquals(401, error.status)
        // 关键：401 之后没有重试、也没有补一发 /auth/me。会话过期会在客户端被翻译成
        // 「未登录」并触发重取，这里两个都不该发生——所以总共只有登录 + verify 两次请求。
        assertEquals("POST", assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).method)
        assertEquals(2, server.requestCount)
    }

    @Test(timeout = 15_000)
    fun `改一个开关不会丢掉别的键`() {
        val original = Preferences.from(
            json.parseToJsonElement(
                """{"thinking":false,"location":{"kind":"auto"},"ttsVoice":"tide","future":1}""",
            ).jsonObject,
        )

        val changed = original.withThinking(true)

        assertTrue(changed.thinking)
        assertEquals("""{"kind":"auto"}""", changed.location.toString())
        assertEquals("tide", changed.ttsVoice)
        assertEquals("1", changed.raw["future"]?.jsonPrimitive?.content)
    }

    @Test(timeout = 15_000)
    fun `白名单外的值视为未设置`() {
        val prefs = Preferences.from(
            json.parseToJsonElement("""{"locale":"de-DE","themePreference":"sepia"}""").jsonObject,
        )

        assertNull(prefs.locale)
        assertNull(prefs.themePreference)
        assertEquals("de-DE", prefs.raw["locale"]?.jsonPrimitive?.content, "原始值仍然保留，只是不解释")
    }

    private suspend fun loggedIn(): ApiClient {
        server.enqueue(
            jsonResponse(
                200,
                """{"user":{"id":"u1","username":"owner"},"csrf":"csrf-1","expiresAt":9}""",
            ),
        )
        val api = ApiClient(
            target = ServerTarget.Remote(server.url("/").toString().trimEnd('/')),
            http = OkHttpClient(),
            cookies = CookieJar.NO_COOKIES,
        )
        api.login("owner", "pw")
        server.takeRequest(2, TimeUnit.SECONDS)
        return api
    }

    private fun jsonResponse(code: Int, body: String): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun RecordedRequest.bodyBody(): JsonObject =
        json.parseToJsonElement(body.readUtf8()).jsonObject
}
