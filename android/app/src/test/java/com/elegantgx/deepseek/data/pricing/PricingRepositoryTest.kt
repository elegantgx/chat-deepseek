package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.support.MockServerRule
import com.elegantgx.deepseek.support.jsonResponse
import com.elegantgx.deepseek.support.loggedInApi
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PricingRepositoryTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server

    @Test(timeout = 15_000)
    fun `价目走只读 GET，不要求 CSRF`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(jsonResponse(200, BASE_PRICING_JSON))

        val pricing = PricingRepository(api).load()

        assertEquals("2026-12-15", pricing.asOf)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals("/api/v1/pricing", request.path)
        assertNull(request.getHeader("X-CSRF-Token"), "读请求不该带 CSRF")
        assertEquals("application/json", request.getHeader("Accept"))
    }

    @Test(timeout = 15_000)
    fun `结构不合法按协议错误抛出`() = runBlocking {
        val api = server.loggedInApi()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"currency":"USD"}"""),
        )

        val error = runCatching { PricingRepository(api).load() }.exceptionOrNull()

        assertTrue(error is ApiException)
        assertEquals("invalid_response", (error as ApiException).code)
        assertEquals(-1, error.status)
    }
}
