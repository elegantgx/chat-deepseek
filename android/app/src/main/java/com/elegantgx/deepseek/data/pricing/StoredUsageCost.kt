package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal

/**
 * 消息里**已经存下来**的费用估算（`AssistantMessage.cost`）。
 *
 * 费用只在回合收尾按当时价目算一次写进消息；读的时候只认存储值。
 * 缺失或结构不合法一律按「没有费用」处理，绝不能在展示时按当前价目补算——
 * 价目会变，补算会让旧回答显示与当时不一致的金额。
 */
object StoredUsageCost {

    /**
     * 把消息 JSON 里的 `cost` 解析成 UI 可用的类型；结构不合法、缺字段或类型不对都返回 null。
     *
     * 解析比 Web 端的 TypeScript 类型更严格：数字必须是 JSON number（不接受字符串），
     * `tokens` 必须是整数，金额不能为负。写入口径只产生这些值，出现别的就说明数据不可信，
     * 宁可隐藏费用也不能显示一个错的金额。
     */
    fun parse(element: JsonElement?): UsageCost? {
        val root = element as? JsonObject ?: return null
        val tier = when (root.stringValue("tier")) {
            "peak" -> PriceTier.PEAK
            "offPeak" -> PriceTier.OFF_PEAK
            else -> return null
        }
        val lineArray = root["lines"] as? JsonArray ?: return null
        val lines = ArrayList<UsageCostLine>(lineArray.size)
        for (element in lineArray) {
            val line = element as? JsonObject ?: return null
            val kind = when (line.stringValue("kind")) {
                "cacheMiss" -> UsageCostLineKind.CACHE_MISS
                "cacheHit" -> UsageCostLineKind.CACHE_HIT
                "output" -> UsageCostLineKind.OUTPUT
                else -> return null
            }
            val unitPrice = line.nonNegativeDecimal("unitPrice") ?: return null
            val tokens = line.nonNegativeLong("tokens") ?: return null
            val amount = line.nonNegativeDecimal("amount") ?: return null
            lines += UsageCostLine(kind = kind, unitPrice = unitPrice, tokens = tokens, amount = amount)
        }
        val amount = root.nonNegativeDecimal("amount") ?: return null
        val contextPercent = root.contextPercent() ?: return null
        return UsageCost(tier = tier, lines = lines, amount = amount, contextPercent = contextPercent)
    }

    /** 按 Web 的字段名和顺序写回；数值一律是 JSON number，不写成字符串。 */
    fun json(cost: UsageCost): JsonObject = buildJsonObject {
        put("tier", JsonPrimitive(if (cost.tier == PriceTier.PEAK) "peak" else "offPeak"))
        put(
            "lines",
            JsonArray(
                cost.lines.map { line ->
                    buildJsonObject {
                        put(
                            "kind",
                            JsonPrimitive(
                                when (line.kind) {
                                    UsageCostLineKind.CACHE_MISS -> "cacheMiss"
                                    UsageCostLineKind.CACHE_HIT -> "cacheHit"
                                    UsageCostLineKind.OUTPUT -> "output"
                                },
                            ),
                        )
                        put("unitPrice", number(line.unitPrice))
                        put("tokens", line.tokens)
                        put("amount", number(line.amount))
                    }
                },
            ),
        )
        put("amount", number(cost.amount))
        put("contextPercent", cost.contextPercent)
    }

    /**
     * 会话累计只汇总已存的每轮费用，口径与 Web `getStoredSessionCost` 一致：
     * `cost` 字段是否存在就是标记；所有 assistant 消息（含各分支版本）都得有费用，
     * 任何一条缺失或损坏就返回 null 让界面对话不显示。旧消息因此永远不会被补算。
     */
    fun sessionTotal(session: ChatSession): BigDecimal? {
        var total = BigDecimal.ZERO
        var found = false
        for (message in session.messages) {
            if (message !is Message.Assistant) {
                continue
            }
            val cost = message.cost ?: return null
            total += cost.amount
            found = true
        }
        return if (found) total else null
    }

    /**
     * 金额按数值语义写回：去掉无意义的尾零（计算里的 0.00 写成 Web 的 0），
     * 但不能把 0.000061 变成别的值。仅影响 JSON 文本，读取方拿到的仍是同一个 number。
     */
    private fun number(value: BigDecimal): JsonPrimitive {
        val normalized = if (value.signum() == 0) BigDecimal.ZERO else value.stripTrailingZeros()
        return JsonPrimitive(normalized)
    }

    private fun JsonObject.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement.decimalOrNull(): BigDecimal? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBigDecimalOrNull()

    private fun JsonObject.nonNegativeDecimal(key: String): BigDecimal? =
        this[key]?.decimalOrNull()?.takeIf { it.signum() >= 0 }

    private fun JsonObject.nonNegativeLong(key: String): Long? {
        val value = this[key]?.decimalOrNull() ?: return null
        if (value.signum() < 0) {
            return null
        }
        return value.stripTrailingZeros().longValueExactOrNull()
    }

    private fun JsonObject.contextPercent(): Int? {
        val value = this["contextPercent"]?.decimalOrNull() ?: return null
        if (value.signum() < 0) {
            return null
        }
        val exact = value.stripTrailingZeros().longValueExactOrNull() ?: return null
        return if (exact in 0..100) exact.toInt() else null
    }

    private fun BigDecimal.longValueExactOrNull(): Long? = try {
        longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}
