package com.elegantgx.deepseek.ui.i18n

import java.util.Locale

/**
 * 运行时语言的纯判据：tag 归一化与「要不要重建 Activity」。不碰 Context/Configuration 才能
 * JVM 单测；语言值只有 `zh-CN` / `en-US` / null（null = 跟随系统，两端都是删键，不写哨兵值）。
 */
object LocalePolicy {
    const val ZH_CN = "zh-CN"
    const val EN_US = "en-US"

    /** 服务端/本地缓存里的值 → 认识的 tag；null、`system` 或不认识的值一律当「跟随系统」。 */
    fun normalize(tag: String?): String? = when (tag) {
        ZH_CN -> ZH_CN
        EN_US -> EN_US
        else -> null
    }

    /** 两个 tag 是否指向同一个 Locale；null 只与 null 相等。 */
    fun sameLocale(left: String?, right: String?): Boolean {
        if (left == null || right == null) {
            return left == right
        }
        return Locale.forLanguageTag(left) == Locale.forLanguageTag(right)
    }

    /**
     * 当前 Configuration 是否已等于服务端要的语言；false 才需要落缓存并重建。重建后
     * `attachBaseContext` 会按刚写好的缓存包 Configuration，下一次判定两边相等，不会来回重建。
     */
    fun shouldRecreate(
        currentConfigTag: String?,
        serverLocale: String?,
        systemLocaleTag: String?,
    ): Boolean {
        val target = normalize(serverLocale) ?: systemLocaleTag
        return !sameLocale(currentConfigTag, target)
    }
}
