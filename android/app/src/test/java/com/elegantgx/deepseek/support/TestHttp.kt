package com.elegantgx.deepseek.support

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ServerTarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.rules.ExternalResource
import java.util.concurrent.TimeUnit

class MockServerRule : ExternalResource() {

    val server = MockWebServer()

    override fun before() {
        server.start()
    }

    override fun after() {
        server.shutdown()
    }
}

internal val testJson: Json = Json { ignoreUnknownKeys = true }

internal fun jsonResponse(code: Int, body: String): MockResponse = MockResponse()
    .setResponseCode(code)
    .setHeader("Content-Type", "application/json")
    .setBody(body)

internal fun RecordedRequest.jsonBody(): JsonObject =
    testJson.parseToJsonElement(body.readUtf8()).jsonObject

internal fun meResponse(csrf: String, hasApiKey: Boolean = false): MockResponse = jsonResponse(
    200,
    """{"user":{"id":"u1","username":"owner"},"csrf":"$csrf","expiresAt":1,"hasApiKey":$hasApiKey}""",
)

internal fun MockWebServer.apiClient(): ApiClient = ApiClient(
    target = ServerTarget.Remote(url("/").toString().trimEnd('/')),
    http = OkHttpClient(),
    cookies = CookieJar.NO_COOKIES,
)

internal suspend fun MockWebServer.loggedInApi(
    username: String = "owner",
    password: String = "pw",
    csrf: String = "csrf-1",
): ApiClient {
    enqueue(
        jsonResponse(
            200,
            """{"user":{"id":"u1","username":"$username"},"csrf":"$csrf","expiresAt":9}""",
        ),
    )
    val api = apiClient()
    api.login(username, password)
    takeRequest(2, TimeUnit.SECONDS)
    return api
}
