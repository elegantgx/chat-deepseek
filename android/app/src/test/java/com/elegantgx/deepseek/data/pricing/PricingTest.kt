package com.elegantgx.deepseek.data.pricing

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PricingTest {

    @Test
    fun `合法文档解析字段并建立别名索引`() {
        val pricing = assertNotNull(parsePricing())

        assertEquals("2026-12-15", pricing.asOf)
        assertEquals("CNY", pricing.currency)
        assertEquals(0, pricing.pricePerTokens.compareTo(BigDecimal("1000000")))
        assertEquals("https://example.invalid", pricing.source)
        val model = assertNotNull(pricing.modelFor("model-a"))
        assertEquals(model, pricing.modelFor("alias-a"))
        assertEquals(model, pricing.modelFor("alias-a2"))
        assertNull(pricing.modelFor("alias-missing"))
    }

    @Test
    fun `未知字段不影响解析`() {
        val doc = BASE_PRICING_JSON
            .replace("\"asOf\"", "\"futureTop\": {\"x\": 1}, \"asOf\"")
            .replace("\"peakHours\"", "\"futureHours\": true, \"peakHours\"")
            .replace("\"start\"", "\"futureWindow\": null, \"start\"")
            .replace("\"aliases\"", "\"futureModel\": 1, \"aliases\"")
            .replace("\"cacheHit\"", "\"futureRate\": \"x\", \"cacheHit\"")

        val pricing = assertNotNull(parsePricing(doc))
        assertNotNull(pricing.modelFor("model-a"))
        assertNotNull(pricing.modelFor("alias-a"))
    }

    @Test
    fun `币种、单价和模型结构不合法按校验失败处理`() {
        assertNull(
            parsePricing(BASE_PRICING_JSON.replace("\"currency\": \"CNY\"", "\"currency\": \"USD\"")),
        )
        assertNull(
            parsePricing(BASE_PRICING_JSON.replace("\"pricePerTokens\": 1000000", "\"pricePerTokens\": 0")),
        )
        assertNull(
            parsePricing(BASE_PRICING_JSON.replace("\"contextWindow\": 1000000", "\"contextWindow\": 0")),
        )
        assertNull(
            parsePricing(
                BASE_PRICING_JSON.replace(
                    "\"aliases\": [\"alias-a\", \"alias-a2\"]",
                    "\"aliases\": \"alias-a\"",
                ),
            ),
        )
        assertNull(
            parsePricing(BASE_PRICING_JSON.replace("\"cacheMiss\": 2", "\"cacheMiss\": -2")),
        )
        assertNull(
            parsePricing(BASE_PRICING_JSON.replace("\"output\": 8", "\"output\": \"8\"")),
        )
        assertNull(
            parsePricing(
                """{"asOf":"x","currency":"CNY","pricePerTokens":1000000,"source":"s","""
                    + """"peakHours":{"timeZone":"UTC","days":[],"windows":[],"holidays":[]},"models":{}}""",
            ),
        )
    }

    @Test
    fun `峰谷规则结构不合法按校验失败处理`() {
        assertNull(parsePricing(BASE_PRICING_JSON.replace("\"Asia/Shanghai\"", "\"Not/AZone\"")))
        assertNull(parsePricing(BASE_PRICING_JSON.replace("\"mon\"", "\"funday\"")))
        assertNull(parsePricing(BASE_PRICING_JSON.replace("\"09:00\"", "\"25:00\"")))
        assertNull(
            parsePricing(
                BASE_PRICING_JSON.replace(
                    """{ "start": "09:00", "end": "12:00" }""",
                    """{ "start": "12:00", "end": "09:00" }""",
                ),
            ),
        )
        assertNull(parsePricing(BASE_PRICING_JSON.replace("\"2026-01-01\"", "\"2026-13-01\"")))
    }
}
