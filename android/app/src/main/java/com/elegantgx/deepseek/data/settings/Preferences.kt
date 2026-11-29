package com.elegantgx.deepseek.data.settings

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * 服务端保存的用户偏好（`/api/v1/settings` 的 `preferences` 字段）。
 *
 * 服务端把它当成**不透明对象**：只负责大小限制、拒绝 `apiKey` 字段、压缩成紧凑 JSON，
 * 具体有哪些键由客户端约定。所以这里沿用 [com.elegantgx.deepseek.data.chat.SessionDoc]
 * 的做法——整份 JSON 原样持有，只给已知键做类型化视图：
 *
 * - **读**：认不出的值一律返回 null/默认值（服务端可能存着旧版本写的垃圾）；
 * - **写**：只改调用方明确要改的键，其余键（包括 Android 还不认识的，比如 `location`、
 *   `ttsVoice`）原样留下。Web 端是整包写它认识的七个键，未知键会被它顺手丢掉；
 *   Android 不学这个行为，少丢一次数据就少一次「用户换设备后设置莫名回默认」。
 */
class Preferences private constructor(val raw: JsonObject) {

    /** 与 `src/services/settings.ts` 的初始值一致：未设置过时跟随系统。 */
    val locale: String? get() = known("locale", LOCALES)

    val themePreference: String? get() = known("themePreference", THEMES)

    val ttsVoice: String? get() = known("ttsVoice", VOICES)

    val thinking: Boolean get() = bool("thinking")

    val search: Boolean get() = bool("search")

    val siderCollapsed: Boolean get() = bool("siderCollapsed")

    /** 位置只在 Web 端使用；Android 不解释它，但必须原样保留。 */
    val location: JsonElement? get() = raw["location"]

    fun withLocale(value: String): Preferences = set("locale", JsonPrimitive(value))

    fun withThemePreference(value: String): Preferences = set("themePreference", JsonPrimitive(value))

    fun withThinking(value: Boolean): Preferences = set("thinking", JsonPrimitive(value))

    fun withSearch(value: Boolean): Preferences = set("search", JsonPrimitive(value))

    fun withSiderCollapsed(value: Boolean): Preferences = set("siderCollapsed", JsonPrimitive(value))

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is Preferences && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    private fun set(key: String, value: JsonElement): Preferences =
        Preferences(JsonObject(raw + (key to value)))

    /** 只接受白名单里的值，其余（旧版本、手工改库）当没设置过。 */
    private fun known(key: String, allowed: Set<String>): String? =
        (raw[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it in allowed }

    private fun bool(key: String): Boolean =
        (raw[key] as? JsonPrimitive)?.booleanOrNull ?: false

    companion object {

        val LOCALES = setOf("zh-CN", "en-US")
        val THEMES = setOf("light", "dark", "system")
        val VOICES = setOf("stella", "tide")

        fun empty(): Preferences = Preferences(JsonObject(emptyMap()))

        fun from(json: JsonObject): Preferences = Preferences(json)
    }
}
