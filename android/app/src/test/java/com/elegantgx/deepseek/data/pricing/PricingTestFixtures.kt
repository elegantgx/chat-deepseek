package com.elegantgx.deepseek.data.pricing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * 测试用的最小价目文档：模型名与价格都是虚构的，避免把生产快照里的规则固化进客户端测试。
 * 结构对齐 `internal/pricing/snapshot.json` 与 `/api/v1/pricing` 的字段名。
 */
internal val BASE_PRICING_JSON = """
{
  "asOf": "2026-12-15",
  "currency": "CNY",
  "pricePerTokens": 1000000,
  "source": "https://example.invalid",
  "peakHours": {
    "timeZone": "Asia/Shanghai",
    "days": ["mon", "tue", "wed", "thu", "fri"],
    "windows": [
      { "start": "09:00", "end": "12:00" },
      { "start": "14:00", "end": "18:00" }
    ],
    "holidays": ["2026-01-01"]
  },
  "models": {
    "model-a": {
      "aliases": ["alias-a", "alias-a2"],
      "contextWindow": 1000000,
      "rates": {
        "peak": { "cacheHit": 0.5, "cacheMiss": 2, "output": 8 },
        "offPeak": { "cacheHit": 0.25, "cacheMiss": 1, "output": 4 }
      }
    }
  }
}
""".trimIndent()

internal fun parsePricing(doc: String = BASE_PRICING_JSON): Pricing? =
    Pricing.parse(Json.parseToJsonElement(doc).jsonObject)
