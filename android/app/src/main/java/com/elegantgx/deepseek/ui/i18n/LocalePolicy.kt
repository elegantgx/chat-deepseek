package com.elegantgx.deepseek.ui.i18n

import java.util.Locale

/**
 * 运行时语言的**纯判据**：tag 归一化与「要不要重建 Activity」。
 *
 * 不碰 Android 的 Context / Configuration，才能在 JVM 单测里直接钉住
 * （见 `LocalePolicyTest`）；真正读 SharedPreferences、包 Configuration 的部分在
 * `LocaleStore.kt`，Activity 生命周期相关部分在 `MainActivity`。
 *
 * 语言值只有 `zh-CN` / `en-US` / null 三种；null = 跟随系统（服务端上是删掉 `locale` 键，
 * 本地是删掉缓存键，都不写哨兵值）。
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
     * 当前这份 Configuration 是否已经等于「服务端要的语言」；返回 false 才需要落缓存并重建。
     *
     * - [serverLocale] 为 null 或未识别值 = 跟随系统，用 [systemLocaleTag] 参与比较；
     * - [currentConfigTag] 是 `Resources.configuration.locales[0]`，即当下真正生效的 tag。
     *
     * 重建后 `attachBaseContext` 会按刚写好的缓存包 Configuration，下一次判定两边相等，
     * 所以不会来回重建（循环的闭环靠「先存缓存、再重建」这一条保证）。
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
