package com.elegantgx.deepseek.data.settings

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 服务端保存的用户偏好（`/api/v1/settings` 的 `preferences` 字段）。服务端把它当**不透明对象**，
 * 所以照 [com.elegantgx.deepseek.data.chat.SessionDoc] 的做法整份 JSON 原样持有、只给已知键做
 * 类型化视图：读时认不出的值返回 null/默认值；写时只改明确要改的键，其余（包括 `location`、
 * `ttsVoice` 这些 Android 不认识的）原样留下——Web 端整包写会顺手丢掉未知键，Android 不学。
 */
class Preferences private constructor(val raw: JsonObject) {

    /** 与 `src/services/settings.ts` 的初始值一致：未设置过时跟随系统。 */
    val locale: String? get() = known("locale", LOCALES)

    val themePreference: String? get() = known("themePreference", THEMES)

    val ttsVoice: String? get() = known("ttsVoice", VOICES)

    val thinking: Boolean get() = bool("thinking")

    val search: Boolean get() = bool("search")

    /** 位置只在 Web 端使用；Android 不解释它，但必须原样保留。 */
    val location: JsonElement? get() = raw["location"]

    fun withLocale(value: String): Preferences = set("locale", JsonPrimitive(value))

    /** 回到「跟随系统」：删键而不是写一个哨兵值，服务端上就是没设置过。 */
    fun withoutLocale(): Preferences = Preferences(JsonObject(raw - "locale"))

    fun withThemePreference(value: String): Preferences = set("themePreference", JsonPrimitive(value))

    fun withThinking(value: Boolean): Preferences = set("thinking", JsonPrimitive(value))

    fun withSearch(value: Boolean): Preferences = set("search", JsonPrimitive(value))

    /**
     * 字号是否跟随系统。**默认 true**：没设置过时不该让 App 自己定一个字号，
     * 系统设置才是用户已经表达过的偏好。
     */
    val fontFollowSystem: Boolean get() = bool("fontFollowSystem", default = true)

    /** 自定义字号缩放百分比；只认 [FONT_PERCENTS] 里的档位，其余当没设置过。 */
    val fontSizePercent: Int? get() = (raw["fontSize"] as? JsonPrimitive)
        ?.intOrNull
        ?.takeIf { it in FONT_PERCENTS }

    fun withFontFollowSystem(value: Boolean): Preferences =
        set("fontFollowSystem", JsonPrimitive(value))

    fun withFontSizePercent(value: Int): Preferences {
        require(value in FONT_PERCENTS) { "字号档位只有 $FONT_PERCENTS" }
        return set("fontSize", JsonPrimitive(value))
    }

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is Preferences && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    private fun set(key: String, value: JsonElement): Preferences =
        Preferences(JsonObject(raw + (key to value)))

    /** 只接受白名单里的值，其余（旧版本、手工改库）当没设置过。 */
    private fun known(key: String, allowed: Set<String>): String? =
        (raw[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it in allowed }

    private fun bool(key: String, default: Boolean = false): Boolean =
        (raw[key] as? JsonPrimitive)?.booleanOrNull ?: default

    companion object {

        val LOCALES = setOf("zh-CN", "en-US")
        val THEMES = setOf("light", "dark", "system")
        val VOICES = setOf("stella", "tide")

        /**
         * 字号档位（百分比）。稿子画了 5 个刻度，这里就固定 5 档：
         * 连续滑块会把「我的字号」变成一个很难复现的小数，档位写进服务端也更好读。
         */
        val FONT_PERCENTS = setOf(85, 95, 100, 110, 125)

        /** 实际乘在系统字号上的倍数；跟随系统时是 1（系统字号已经由 sp 生效）。 */
        fun fontScale(preferences: Preferences): Float =
            if (preferences.fontFollowSystem) 1f
            else (preferences.fontSizePercent ?: 100) / 100f

        fun empty(): Preferences = Preferences(JsonObject(emptyMap()))

        fun from(json: JsonObject): Preferences = Preferences(json)
    }
}
