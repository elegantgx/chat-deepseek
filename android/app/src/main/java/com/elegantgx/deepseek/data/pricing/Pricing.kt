package com.elegantgx.deepseek.data.pricing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 服务端 `/api/v1/pricing` 的价目快照。
 *
 * 价格、模型别名、峰谷时段和节假日**全部来自服务端文档**，客户端不内置任何一份；
 * 服务端换快照后下一次连接就会用上新的，不会出现两端各自维护价格而算错的情况。
 *
 * 解析只做结构校验并忽略未知字段：服务端将来加字段不能让旧客户端崩，
 * 但缺字段、类型不对或明显不合法的规则必须整包拒绝，宁可不显示费用也不能拿错单价计算。
 */
data class Pricing(
    val asOf: String,
    val currency: String,
    /** 单价的计量单位（每多少 tokens）；计算金额时除数取这里，不写死一百万。 */
    val pricePerTokens: BigDecimal,
    val source: String,
    val peakHours: PeakHours,
    val models: Map<String, ModelPricing>,
) {

    /**
     * 模型 id 与别名的查找表。正式模型名先占位，别名不能覆盖正式名：
     * 服务端若把某个别名误写成另一个模型的正式名，正式名仍按文档里的模型解析。
     */
    private val modelLookup: Map<String, ModelPricing> by lazy {
        buildMap {
            models.forEach { (id, model) -> put(id, model) }
            models.forEach { (_, model) ->
                model.aliases.forEach { alias ->
                    if (alias !in this) {
                        put(alias, model)
                    }
                }
            }
        }
    }

    /** 按模型名或 aliases 找模型；未知模型返回 null（费用入口隐藏，不猜价格）。 */
    fun modelFor(name: String?): ModelPricing? = name?.let(modelLookup::get)

    /**
     * 判断某个时刻（毫秒时间戳）是否处于高峰价位。
     *
     * 一律把时间戳换算到文档指定的 IANA 时区再比较，不能用设备本地时区：
     * 用户出国或手机时区不对时，同一个请求的费用必须还是按服务端规则算。
     * 窗口是 `[start, end)`，节假日按当地日期整天算空闲。
     */
    fun isPeak(atEpochMillis: Long): Boolean {
        val local = Instant.ofEpochMilli(atEpochMillis).atZone(peakHours.timeZone)
        val date = local.toLocalDate()
        if (date in peakHours.holidays) {
            return false
        }
        if (local.dayOfWeek !in peakHours.days) {
            return false
        }
        val time = local.toLocalTime()
        return peakHours.windows.any { window ->
            !time.isBefore(window.start) && time.isBefore(window.end)
        }
    }

    companion object {

        /** 结构不合法（或语义上无法用于计算）时返回 null，调用方按「价目暂不可用」处理。 */
        fun parse(root: JsonObject): Pricing? = runCatching { parseOrThrow(root) }.getOrNull()

        private fun parseOrThrow(root: JsonObject): Pricing {
            val asOf = root.stringValue("asOf") ?: invalid("asOf")
            val currency = root.stringValue("currency") ?: invalid("currency")
            // 金额文案按人民币展示（usage_cost_money 带「元」/CNY），别的币种不能直接套用。
            if (currency != "CNY") {
                invalid("currency")
            }
            val pricePerTokens = root.numberValue("pricePerTokens") ?: invalid("pricePerTokens")
            if (pricePerTokens <= BigDecimal.ZERO) {
                invalid("pricePerTokens")
            }
            val source = root.stringValue("source") ?: invalid("source")
            val peakHours = parsePeakHours(root.objectValue("peakHours") ?: invalid("peakHours"))
            val modelsObject = root.objectValue("models") ?: invalid("models")
            if (modelsObject.isEmpty()) {
                invalid("models")
            }
            val models = LinkedHashMap<String, ModelPricing>(modelsObject.size)
            for ((id, value) in modelsObject) {
                if (id.isBlank()) {
                    invalid("models.key")
                }
                val modelObject = value as? JsonObject ?: invalid("models.$id")
                val aliases = modelObject.stringArray("aliases") ?: invalid("models.$id.aliases")
                val contextWindow = modelObject.numberValue("contextWindow")
                    ?: invalid("models.$id.contextWindow")
                if (contextWindow <= BigDecimal.ZERO) {
                    invalid("models.$id.contextWindow")
                }
                val rates = modelObject.objectValue("rates") ?: invalid("models.$id.rates")
                val peakRates = parseRates(
                    rates.objectValue("peak") ?: invalid("models.$id.rates.peak"),
                )
                val offPeakRates = parseRates(
                    rates.objectValue("offPeak") ?: invalid("models.$id.rates.offPeak"),
                )
                models[id] = ModelPricing(aliases, contextWindow, peakRates, offPeakRates)
            }
            return Pricing(
                asOf = asOf,
                currency = currency,
                pricePerTokens = pricePerTokens,
                source = source,
                peakHours = peakHours,
                models = models,
            )
        }

        private fun parsePeakHours(root: JsonObject): PeakHours {
            val zoneName = root.stringValue("timeZone") ?: invalid("peakHours.timeZone")
            val timeZone = runCatching { ZoneId.of(zoneName) }.getOrNull()
                ?: invalid("peakHours.timeZone")
            val days = (root.stringArray("days") ?: invalid("peakHours.days"))
                .map { parseDayOfWeek(it) }
                .toSet()
            val windowArray = root.arrayValue("windows") ?: invalid("peakHours.windows")
            val windows = windowArray.map { element ->
                val window = element as? JsonObject ?: invalid("peakHours.windows")
                val start = parseClock(window.stringValue("start") ?: invalid("peakHours.windows.start"))
                val end = parseClock(window.stringValue("end") ?: invalid("peakHours.windows.end"))
                // 不支持跨午夜窗口：那样「哪一天算高峰」会变得有歧义，文档也没定义。
                if (start >= end) {
                    invalid("peakHours.windows")
                }
                PeakWindow(start, end)
            }
            val holidays = (root.stringArray("holidays") ?: invalid("peakHours.holidays"))
                .map { parseHoliday(it) }
                .toSet()
            return PeakHours(timeZone, days, windows, holidays)
        }

        private fun parseRates(root: JsonObject): TokenRates = TokenRates(
            cacheHit = parseRate(root, "cacheHit"),
            cacheMiss = parseRate(root, "cacheMiss"),
            output = parseRate(root, "output"),
        )

        private fun parseRate(root: JsonObject, key: String): BigDecimal {
            val value = root.numberValue(key) ?: invalid("rates.$key")
            if (value < BigDecimal.ZERO) {
                invalid("rates.$key")
            }
            return value
        }

        private fun parseDayOfWeek(raw: String): DayOfWeek = when (raw) {
            "mon" -> DayOfWeek.MONDAY
            "tue" -> DayOfWeek.TUESDAY
            "wed" -> DayOfWeek.WEDNESDAY
            "thu" -> DayOfWeek.THURSDAY
            "fri" -> DayOfWeek.FRIDAY
            "sat" -> DayOfWeek.SATURDAY
            "sun" -> DayOfWeek.SUNDAY
            else -> invalid("peakHours.days")
        }

        private val CLOCK = Regex("""^(?:[01]\d|2[0-3]):[0-5]\d$""")

        private fun parseClock(raw: String): LocalTime {
            if (!CLOCK.matches(raw)) {
                invalid("peakHours.windows")
            }
            return LocalTime.of(raw.substring(0, 2).toInt(), raw.substring(3, 5).toInt())
        }

        private val DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")

        private fun parseHoliday(raw: String): LocalDate {
            if (!DATE.matches(raw)) {
                invalid("peakHours.holidays")
            }
            return runCatching { LocalDate.parse(raw) }.getOrNull()
                ?: invalid("peakHours.holidays")
        }

        private fun invalid(field: String): Nothing =
            throw IllegalArgumentException("价目快照字段不合法：$field")

        /**
         * 只认 JSON 字符串；数字或 null 都不算。
         * 布尔值在 kotlinx 里也是 JsonPrimitive（isString=false），后面数值解析自然会拒绝。
         */
        private fun JsonObject.stringValue(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** 数字字段从原文解析成 BigDecimal，避免先把 0.04 转成二进制浮点再显示成 0.040000000…。 */
        private fun JsonObject.numberValue(key: String): BigDecimal? =
            (this[key] as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.content
                ?.toBigDecimalOrNull()

        private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject

        private fun JsonObject.arrayValue(key: String): JsonArray? = this[key] as? JsonArray

        private fun JsonObject.stringArray(key: String): List<String>? {
            val array = this[key] as? JsonArray ?: return null
            val values = ArrayList<String>(array.size)
            for (element in array) {
                val primitive = element as? JsonPrimitive ?: return null
                if (!primitive.isString) {
                    return null
                }
                values += primitive.content
            }
            return values
        }
    }
}

/** 文档里的峰谷规则；[timeZone] 已解析成 IANA 时区，节假日是当地日期。 */
data class PeakHours(
    val timeZone: ZoneId,
    val days: Set<DayOfWeek>,
    val windows: List<PeakWindow>,
    val holidays: Set<LocalDate>,
)

/** 高峰窗口 `[start, end)`，分钟精度。 */
data class PeakWindow(val start: LocalTime, val end: LocalTime)

/** 一个模型的价格表；[aliases] 是消息里可能出现的旧名/实验名。 */
data class ModelPricing(
    val aliases: List<String>,
    val contextWindow: BigDecimal,
    val peak: TokenRates,
    val offPeak: TokenRates,
) {
    fun rates(tier: PriceTier): TokenRates = if (tier == PriceTier.PEAK) peak else offPeak
}

/** 每百万 token 的单价；字段名与服务端快照一致。 */
data class TokenRates(
    val cacheHit: BigDecimal,
    val cacheMiss: BigDecimal,
    val output: BigDecimal,
)

enum class PriceTier { PEAK, OFF_PEAK }
