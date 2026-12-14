package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import com.elegantgx.deepseek.data.model.Usage
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UsageCostTest {

    private val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun `三类 token 分别计费，cache_creation 不参与金额`() {
        val pricing = pricing()
        val message = assistant(
            id = "a1",
            model = "model-a",
            createdAt = at("2026-03-02T13:00"),
            input = 200,
            cacheCreation = 999,
            cacheRead = 100,
            output = 300,
        )

        val cost = assertNotNull(UsageCostCalculator.forMessage(pricing, message))

        assertEquals(PriceTier.OFF_PEAK, cost.tier)
        assertEquals(
            listOf(UsageCostLineKind.CACHE_MISS, UsageCostLineKind.CACHE_HIT, UsageCostLineKind.OUTPUT),
            cost.lines.map { it.kind },
        )
        assertDecimal("1", cost.lines[0].unitPrice)
        assertDecimal("0.25", cost.lines[1].unitPrice)
        assertDecimal("0.0002", cost.lines[0].amount)
        assertDecimal("0.000025", cost.lines[1].amount)
        assertDecimal("0.0012", cost.lines[2].amount)
        // 999 个 cache_creation token 不进入任何计费行。
        assertEquals(3, cost.lines.size)
        assertDecimal("0.001425", cost.amount)
        assertEquals("0.001425", UsageCostFormat.money(cost.amount))
    }

    @Test
    fun `高峰时段用 peak 单价`() {
        val pricing = pricing()
        val message = assistant(
            id = "a1",
            model = "model-a",
            createdAt = at("2026-03-02T10:00"),
            input = 200,
            cacheCreation = 999,
            cacheRead = 100,
            output = 300,
        )

        val cost = assertNotNull(UsageCostCalculator.forMessage(pricing, message))

        assertEquals(PriceTier.PEAK, cost.tier)
        assertDecimal("0.0004", cost.lines[0].amount)
        assertDecimal("0.00005", cost.lines[1].amount)
        assertDecimal("0.0024", cost.lines[2].amount)
        assertDecimal("0.00285", cost.amount)
    }

    @Test
    fun `单价按 pricePerTokens 折算而不是写死一百万`() {
        val pricing = pricing(pricePerTokens = 1000)
        val message = assistant(
            id = "a1",
            model = "model-a",
            createdAt = at("2026-03-02T13:00"),
            input = 500,
        )

        val cost = assertNotNull(UsageCostCalculator.forMessage(pricing, message))

        // 500 * 1 / 1000 = 0.5；若写死每百万 token 会得到 0.0005。
        assertDecimal("0.5", cost.amount)
    }

    @Test
    fun `峰谷窗口包含 start、不包含 end`() {
        val pricing = pricing()
        val cases = listOf(
            "2026-03-02T08:59:59.999" to false,
            "2026-03-02T09:00:00" to true,
            "2026-03-02T11:59:59.999" to true,
            "2026-03-02T12:00:00" to false,
            "2026-03-02T13:59:59.999" to false,
            "2026-03-02T14:00:00" to true,
            "2026-03-02T17:59:59.999" to true,
            "2026-03-02T18:00:00" to false,
        )

        cases.forEach { (local, expected) ->
            assertEquals(expected, pricing.isPeak(at(local)), "$local（${if (expected) "高峰" else "空闲"}）")
        }
    }

    @Test
    fun `周末与节假日按空闲计`() {
        val pricing = pricing()

        assertTrue(pricing.isPeak(at("2026-03-06T10:00")), "周五工作日应高峰")
        assertFalse(pricing.isPeak(at("2026-03-07T10:00")), "周六不参与")
        assertFalse(pricing.isPeak(at("2026-03-08T10:00")), "周日不参与")
        assertFalse(pricing.isPeak(at("2026-01-01T10:00")), "节假日整天空闲")
        assertTrue(pricing.isPeak(at("2026-01-02T10:00")), "节后工作日恢复高峰")
    }

    @Test
    fun `时间窗口按文档时区判定而不是设备时区`() {
        val newYork = ZoneId.of("America/New_York")
        // 纽约周一 09:30 = UTC 14:30 = 上海 22:30：同一时间戳在两个时区结论不同。
        val epoch = at("2026-03-02T09:30", newYork)

        assertTrue(pricing(timeZone = "America/New_York").isPeak(epoch))
        assertFalse(pricing().isPeak(epoch))
    }

    @Test
    fun `模型别名按文档 aliases 解析`() {
        val pricing = pricing()
        val canonical = pricing.modelFor("model-a")

        assertNotNull(canonical)
        assertEquals(canonical, pricing.modelFor("alias-a"))
        assertEquals(canonical, pricing.modelFor("alias-a2"))
        assertNull(pricing.modelFor("alias-missing"))
        assertNull(pricing.modelFor(null))

        val viaAlias = assistant(id = "a1", model = "alias-a", createdAt = at("2026-03-02T13:00"), input = 1)
        val viaCanonical = assistant(id = "a2", model = "model-a", createdAt = at("2026-03-02T13:00"), input = 1)
        assertEquals(
            0,
            assertNotNull(UsageCostCalculator.forMessage(pricing, viaAlias)).amount
                .compareTo(assertNotNull(UsageCostCalculator.forMessage(pricing, viaCanonical)).amount),
        )
    }

    @Test
    fun `缺 usage 或未知模型算不出费用`() {
        val pricing = pricing()
        val noUsage = assistant(id = "a1", model = "model-a", withUsage = false)
        val unknownModel = assistant(id = "a2", model = "model-unknown", input = 100)
        val noModel = assistant(id = "a3", model = null, input = 100)

        assertNull(UsageCostCalculator.forMessage(pricing, noUsage))
        assertNull(UsageCostCalculator.forMessage(pricing, unknownModel))
        assertNull(UsageCostCalculator.forMessage(pricing, noModel))
        assertNotNull(UsageCostCalculator.forMessage(pricing, assistant(id = "a4", model = "alias-a", input = 1)))
    }

    @Test
    fun `上下文百分比向下取整、包含 cache_creation 且夹在 0 到 100`() {
        val pricing = pricing(contextWindow = 1000)
        val almost20 = assistant(
            id = "a1",
            createdAt = at("2026-03-02T13:00"),
            input = 100,
            cacheCreation = 20,
            cacheRead = 30,
            output = 49,
        )
        // 100 + 20 + 30 + 49 = 199 -> 19.9% 向下取整为 19。
        assertEquals(19, assertNotNull(UsageCostCalculator.forMessage(pricing, almost20)).contextPercent)
        assertEquals(
            0,
            assertNotNull(
                UsageCostCalculator.forMessage(
                    pricing,
                    assistant(id = "a2", createdAt = at("2026-03-02T13:00")),
                ),
            ).contextPercent,
        )
        val full = assistant(id = "a3", createdAt = at("2026-03-02T13:00"), input = 1000)
        assertEquals(100, assertNotNull(UsageCostCalculator.forMessage(pricing, full)).contextPercent)
        val over = assistant(id = "a4", createdAt = at("2026-03-02T13:00"), input = 1001)
        assertEquals(100, assertNotNull(UsageCostCalculator.forMessage(pricing, over)).contextPercent)
    }

    @Test
    fun `累计按未舍入值相加，最后才显示 6 位小数`() {
        val pricing = pricing(
            pricePerTokens = 10_000_000,
            offPeakRates = """{ "cacheHit": 4, "cacheMiss": 4, "output": 4 }""",
        )
        val message = assistant(
            id = "a1",
            model = "model-a",
            createdAt = at("2026-03-02T13:00"),
            input = 1,
            cacheRead = 1,
            output = 1,
        )

        val cost = assertNotNull(UsageCostCalculator.forMessage(pricing, message))

        // 每类 1 token * 4 / 10,000,000 = 0.0000004；单类按 6 位显示为 0，合计 0.0000012 应显示 0.000001。
        assertEquals(3, cost.lines.size)
        cost.lines.forEach { assertEquals("0.000000", UsageCostFormat.money(it.amount)) }
        assertEquals("0.000001", UsageCostFormat.money(cost.amount))
    }

    @Test
    fun `单价与金额格式化`() {
        assertEquals("2", UsageCostFormat.unitPrice(BigDecimal("2.00")))
        assertEquals("0.04", UsageCostFormat.unitPrice(BigDecimal("0.040")))
        assertEquals("4.5", UsageCostFormat.unitPrice(BigDecimal("4.50")))
        assertEquals("13.5", UsageCostFormat.unitPrice(BigDecimal("13.5")))
        assertEquals("0.000745", UsageCostFormat.money(BigDecimal("0.000745")))
        assertEquals("1.000000", UsageCostFormat.money(BigDecimal("1")))
        assertEquals("61", UsageCostFormat.tokens(61))
    }

    private fun pricing(
        timeZone: String = "Asia/Shanghai",
        contextWindow: Long = 1_000_000,
        pricePerTokens: Long = 1_000_000,
        offPeakRates: String? = null,
    ): Pricing {
        var doc = BASE_PRICING_JSON
            .replace("\"timeZone\": \"Asia/Shanghai\"", "\"timeZone\": \"$timeZone\"")
            .replace("\"pricePerTokens\": 1000000", "\"pricePerTokens\": $pricePerTokens")
            .replace("\"contextWindow\": 1000000", "\"contextWindow\": $contextWindow")
        if (offPeakRates != null) {
            doc = doc.replace(
                """{ "cacheHit": 0.25, "cacheMiss": 1, "output": 4 }""",
                offPeakRates,
            )
        }
        return assertNotNull(parsePricing(doc))
    }

    private fun assistant(
        id: String,
        model: String? = "model-a",
        createdAt: Long = at("2026-03-02T13:00"),
        input: Long = 0,
        cacheCreation: Long = 0,
        cacheRead: Long = 0,
        output: Long = 0,
        withUsage: Boolean = true,
        parent: Ref = Ref.Absent,
    ): Message.Assistant {
        val base = Message.assistant(
            id = id,
            createdAt = createdAt,
            model = model,
            status = "done",
            parent = parent,
        )
        return if (withUsage) {
            base.withUsage(Usage.of(input, cacheCreation, cacheRead, output))
        } else {
            base
        }
    }

    private fun at(local: String, zone: ZoneId = shanghai): Long =
        LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    private fun assertDecimal(expected: String, actual: BigDecimal) {
        assertEquals(
            0,
            actual.compareTo(BigDecimal(expected)),
            "期望 $expected，实际 $actual",
        )
    }
}
