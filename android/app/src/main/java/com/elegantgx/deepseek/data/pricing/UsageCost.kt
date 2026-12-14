package com.elegantgx.deepseek.data.pricing

import com.elegantgx.deepseek.data.model.Message
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 卡片里的三个计费类别；`cache_creation_input_tokens` 不计费，所以不在这里。 */
enum class UsageCostLineKind { CACHE_HIT, CACHE_MISS, OUTPUT }

data class UsageCostLine(
    val kind: UsageCostLineKind,
    val unitPrice: BigDecimal,
    val tokens: Long,
    /** 未显示舍入的金额；展示时才按 6 位小数格式化。 */
    val amount: BigDecimal,
)

data class UsageCost(
    val tier: PriceTier,
    val lines: List<UsageCostLine>,
    /** 各类别未舍入金额之和，展示时才保留 6 位小数。 */
    val amount: BigDecimal,
    val contextPercent: Int,
)

/**
 * 新回合结束时计算费用的纯逻辑。只给收尾写入新消息用；展示层读消息里存下的 `cost`，
 * 不在这里按当前价目补算旧消息。金额只在最后展示时舍入，所以会话累计与单条展示的值可能差最后一位；
 * 这是有意保留未舍入总和，不能把每类先四舍五入再相加。
 */
object UsageCostCalculator {

    /**
     * 单条消息按**最近一次请求**的 `usage` 估算费用。
     *
     * 峰谷按 `message.createdAt` 判定；时间段和节假日全部来自服务端快照。
     * 未知模型或缺 usage 返回 null，调用方不写入 cost（而不是显示 0 元）。
     */
    fun forMessage(pricing: Pricing, message: Message.Assistant): UsageCost? {
        val model = pricing.modelFor(message.model) ?: return null
        val usage = message.usage ?: return null
        val tier = if (pricing.isPeak(message.createdAt)) PriceTier.PEAK else PriceTier.OFF_PEAK
        val rates = model.rates(tier)
        // 类别顺序与展示顺序、服务端 usage 字段顺序一致：缓存未命中、缓存命中、输出。
        val rawLines = listOf(
            Triple(UsageCostLineKind.CACHE_MISS, usage.inputTokens ?: 0L, rates.cacheMiss),
            Triple(UsageCostLineKind.CACHE_HIT, usage.cacheReadInputTokens ?: 0L, rates.cacheHit),
            Triple(UsageCostLineKind.OUTPUT, usage.outputTokens ?: 0L, rates.output),
        )
        val lines = rawLines.map { (kind, tokens, unitPrice) ->
            UsageCostLine(
                kind = kind,
                unitPrice = unitPrice,
                tokens = tokens,
                amount = amountOf(tokens, unitPrice, pricing.pricePerTokens),
            )
        }
        val amount = lines.fold(BigDecimal.ZERO) { total, line -> total + line.amount }
        // 上下文长度包含 cache_creation，尽管它不参与费用：这是本轮请求实际占用的上下文，
        // 与 Web 端 `UsageCost` 的口径保持一致。
        val contextTokens = (usage.inputTokens ?: 0L) +
            (usage.cacheCreationInputTokens ?: 0L) +
            (usage.cacheReadInputTokens ?: 0L) +
            (usage.outputTokens ?: 0L)
        return UsageCost(
            tier = tier,
            lines = lines,
            amount = amount,
            contextPercent = contextPercent(contextTokens, model.contextWindow),
        )
    }

    private fun amountOf(
        tokens: Long,
        unitPrice: BigDecimal,
        pricePerTokens: BigDecimal,
    ): BigDecimal =
        // 除不尽时用 DECIMAL128 保留远多于展示精度的小数；展示前再统一舍入。
        BigDecimal.valueOf(tokens)
            .multiply(unitPrice)
            .divide(pricePerTokens, MathContext.DECIMAL128)

    private fun contextPercent(tokens: Long, contextWindow: BigDecimal): Int {
        if (tokens <= 0L) {
            return 0
        }
        val raw = BigDecimal.valueOf(tokens)
            .multiply(BigDecimal(100))
            .divide(contextWindow, 0, RoundingMode.FLOOR)
        return when {
            raw <= BigDecimal.ZERO -> 0
            raw >= BigDecimal(100) -> 100
            else -> raw.toInt()
        }
    }
}

/** 显示用格式化：单价去掉多余 0，金额固定 6 位小数（向下取整以外不做额外舍入）。 */
object UsageCostFormat {
    fun unitPrice(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    fun money(value: BigDecimal): String = value.setScale(6, RoundingMode.HALF_UP).toPlainString()

    fun tokens(value: Long): String = value.toString()
}
