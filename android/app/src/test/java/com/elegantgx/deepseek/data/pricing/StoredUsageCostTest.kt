package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoredUsageCostTest {

    @Test
    fun `解析符合契约的存储费用并按原字段写回`() {
        val raw = costJson()
        val cost = assertNotNull(StoredUsageCost.parse(raw))

        assertEquals(PriceTier.PEAK, cost.tier)
        assertEquals(
            listOf(UsageCostLineKind.CACHE_MISS, UsageCostLineKind.CACHE_HIT, UsageCostLineKind.OUTPUT),
            cost.lines.map { it.kind },
        )
        assertDecimal("1", cost.lines[0].unitPrice)
        assertEquals(61L, cost.lines[0].tokens)
        assertDecimal("0.000061", cost.lines[0].amount)
        assertDecimal("0.02", cost.lines[1].unitPrice)
        assertEquals(0L, cost.lines[1].tokens)
        assertDecimal("0", cost.lines[1].amount)
        assertDecimal("4", cost.lines[2].unitPrice)
        assertEquals(40L, cost.lines[2].tokens)
        assertDecimal("0.00016", cost.lines[2].amount)
        assertDecimal("0.000221", cost.amount)
        assertEquals(0, cost.contextPercent)

        // 键名、顺序（对象比较按字段集合，数值按字面）与值类型都要和 Web 写出的 JSON 一致。
        val written = StoredUsageCost.json(cost)
        assertEquals(raw, written)
        assertFalse((written["amount"] as JsonPrimitive).isString, "金额必须是 JSON number")
        assertFalse((written["contextPercent"] as JsonPrimitive).isString)
        assertTrue((written["tier"] as JsonPrimitive).isString, "tier 用约定的字符串")
        val firstLine = (written["lines"] as JsonArray)[0] as JsonObject
        assertFalse((firstLine["unitPrice"] as JsonPrimitive).isString)
        assertFalse((firstLine["tokens"] as JsonPrimitive).isString)
        assertFalse((firstLine["amount"] as JsonPrimitive).isString)
        assertEquals("cacheMiss", (firstLine["kind"] as JsonPrimitive).content)
    }

    @Test
    fun `offPeak 档位与零金额按 Web 写法归一`() {
        val offPeak = costJson().replace("tier", JsonPrimitive("offPeak"))
        val parsed = assertNotNull(StoredUsageCost.parse(offPeak))
        assertEquals(PriceTier.OFF_PEAK, parsed.tier)
        assertEquals("offPeak", (StoredUsageCost.json(parsed)["tier"] as JsonPrimitive).content)

        // 计算时 0 token 的金额会带 .00 尾零；Web 写出来是数字 0，这里也要归一成同一个值。
        val zeroCost = UsageCost(
            tier = PriceTier.OFF_PEAK,
            lines = listOf(
                UsageCostLine(
                    kind = UsageCostLineKind.CACHE_HIT,
                    unitPrice = BigDecimal("0.25"),
                    tokens = 0,
                    amount = BigDecimal("0.00"),
                ),
            ),
            amount = BigDecimal("0.00"),
            contextPercent = 0,
        )
        val written = StoredUsageCost.json(zeroCost)
        assertEquals("0", (written["amount"] as JsonPrimitive).content)
        val line = (written["lines"] as JsonArray).single() as JsonObject
        assertEquals("0", (line["amount"] as JsonPrimitive).content)
    }

    @Test
    fun `缺失或结构不合法按没有费用处理`() {
        val base = costJson()
        val firstLine = (base["lines"] as JsonArray)[0] as JsonObject

        assertNull(StoredUsageCost.parse(null))
        assertNull(StoredUsageCost.parse(JsonPrimitive("x")))
        assertNull(StoredUsageCost.parse(JsonArray(emptyList())))
        // 缺必填键
        assertNull(StoredUsageCost.parse(JsonObject(base - "tier")))
        assertNull(StoredUsageCost.parse(JsonObject(base - "lines")))
        assertNull(StoredUsageCost.parse(JsonObject(base - "amount")))
        assertNull(StoredUsageCost.parse(JsonObject(base - "contextPercent")))
        // 枚举值只认约定的字符串
        assertNull(StoredUsageCost.parse(base.replace("tier", JsonPrimitive("PEAK"))))
        assertNull(StoredUsageCost.parse(base.replace("tier", JsonPrimitive(1))))
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("kind", JsonPrimitive("unknown")))),
            ),
        )
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("kind", JsonPrimitive(1)))),
            ),
        )
        // 数字必须是 JSON number，不能是字符串、布尔或小数 tokens
        assertNull(StoredUsageCost.parse(base.replace("amount", JsonPrimitive("0.000221"))))
        assertNull(StoredUsageCost.parse(base.replace("contextPercent", JsonPrimitive("0"))))
        assertNull(StoredUsageCost.parse(base.replace("contextPercent", JsonPrimitive(101))))
        assertNull(StoredUsageCost.parse(base.replace("contextPercent", JsonPrimitive(1.5))))
        assertNull(StoredUsageCost.parse(base.replace("contextPercent", JsonPrimitive(-1))))
        assertNull(StoredUsageCost.parse(base.replace("amount", JsonPrimitive(-1))))
        assertNull(StoredUsageCost.parse(base.replace("amount", JsonPrimitive(true))))
        assertNull(StoredUsageCost.parse(base.replace("amount", JsonNull)))
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("unitPrice", JsonPrimitive("1")))),
            ),
        )
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("tokens", JsonPrimitive(1.5)))),
            ),
        )
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("tokens", JsonPrimitive(-1)))),
            ),
        )
        assertNull(
            StoredUsageCost.parse(
                base.withLines(listOf(firstLine.replace("amount", JsonPrimitive(-0.000061)))),
            ),
        )
        assertNull(StoredUsageCost.parse(JsonObject(base + ("lines" to JsonPrimitive("x")))))
        assertNull(
            StoredUsageCost.parse(
                base.replace("lines", JsonArray(listOf(JsonPrimitive("x")))),
            ),
        )
    }

    @Test
    fun `未知字段不影响存储费用解析与消息写回`() {
        val base = costJson()
        val firstLine = (base["lines"] as JsonArray)[0] as JsonObject
        val withExtras = JsonObject(
            base + ("futureCostField" to JsonPrimitive("x")) +
                (
                    "lines" to
                        JsonArray(
                            listOf(
                                JsonObject(firstLine + ("futureLineField" to JsonPrimitive(1))),
                            ) + (base["lines"] as JsonArray).drop(1),
                        )
                    ),
        )
        assertNotNull(StoredUsageCost.parse(withExtras))

        val raw = buildJsonObject {
            put("id", "a1")
            put("role", "assistant")
            put("createdAt", 1)
            put("unknownMessageKey", "keep")
            put("future", buildJsonObject { put("x", 1) })
        }
        val message = Message.from(raw) as Message.Assistant
        assertNull(message.cost, "旧消息没有 cost 按没有费用处理")
        val written = message.withCost(assertNotNull(StoredUsageCost.parse(base)))
        assertEquals(raw["unknownMessageKey"], written.raw["unknownMessageKey"])
        assertEquals(raw["future"], written.raw["future"])
        assertEquals(base, written.raw["cost"])
        val removed = written.withoutCost()
        assertFalse(removed.raw.containsKey("cost"), "移除费用要删除键，不能写 cost: null")
        assertNull(removed.cost)
        assertEquals(raw, removed.raw, "其余字段（包括不认识的）要原样保留")
    }

    @Test
    fun `没有可解析存储费用的消息不显示入口`() {
        val old = Message.assistant(id = "a1", createdAt = 1, model = "deepseek-flash", status = "done")
        assertNull(old.cost)

        val invalid = Message.from(
            JsonObject(old.raw + ("cost" to JsonPrimitive("bad"))),
        ) as Message.Assistant
        assertNull(invalid.cost)

        val valid = old.withCost(assertNotNull(StoredUsageCost.parse(costJson())))
        assertNotNull(valid.cost)
    }

    @Test
    fun `会话累计只汇总每条回答都有费用的会话`() {
        val first = assertNotNull(StoredUsageCost.parse(costJson()))
        val second = first.copy(amount = BigDecimal("0.000079"))
        val user = Message.user(id = "u1", content = "问", createdAt = 1, parent = Ref.Null)
        val a1 = Message.assistant(
            id = "a1",
            createdAt = 2,
            model = "deepseek-flash",
            status = "done",
            parent = Ref.Id("u1"),
        ).withCost(first)
        val a2 = Message.assistant(
            id = "a2",
            createdAt = 3,
            model = "deepseek-flash",
            status = "done",
            parent = Ref.Id("u1"),
        ).withCost(second)
        val noCost = Message.assistant(id = "a3", createdAt = 4, status = "done")
        val invalid = Message.from(
            JsonObject(noCost.raw + ("cost" to JsonPrimitive("bad"))),
        ) as Message.Assistant

        fun session(messages: List<Message>): ChatSession = ChatSession.from(
            buildJsonObject {
                put("id", "s1")
                put("title", "")
                put("createdAt", 1)
                put("updatedAt", 1)
                put("messages", JsonArray(messages.map { it.raw }))
                put("rootMessageId", JsonNull)
            },
        )

        // 包含同一父节点下两个回答版本（会话累计走全部消息，不是当前可见分支）。
        val complete = assertNotNull(
            StoredUsageCost.sessionTotal(session(listOf(user, a1, a2))),
        )
        assertDecimal("0.0003", complete)
        assertNull(
            StoredUsageCost.sessionTotal(session(listOf(user, a1, noCost))),
            "任一 assistant 缺费用就返回 null",
        )
        assertNull(
            StoredUsageCost.sessionTotal(session(listOf(a1, invalid))),
            "结构不合法同样按缺失处理",
        )
        assertNull(
            StoredUsageCost.sessionTotal(session(emptyList())),
            "没有任何回答时不凭空给出 0",
        )
    }

    private fun costJson(): JsonObject = Json.parseToJsonElement(
        """
        {
          "tier": "peak",
          "lines": [
            { "kind": "cacheMiss", "unitPrice": 1, "tokens": 61, "amount": 0.000061 },
            { "kind": "cacheHit", "unitPrice": 0.02, "tokens": 0, "amount": 0 },
            { "kind": "output", "unitPrice": 4, "tokens": 40, "amount": 0.00016 }
          ],
          "amount": 0.000221,
          "contextPercent": 0
        }
        """.trimIndent(),
    ) as JsonObject

    private fun JsonObject.replace(key: String, value: JsonElement): JsonObject =
        JsonObject(this + (key to value))

    private fun JsonObject.withLines(lines: List<JsonObject>): JsonObject =
        JsonObject(this + ("lines" to JsonArray(lines)))

    private fun assertDecimal(expected: String, actual: BigDecimal) {
        assertEquals(
            0,
            actual.compareTo(BigDecimal(expected)),
            "期望 $expected，实际 $actual",
        )
    }
}
