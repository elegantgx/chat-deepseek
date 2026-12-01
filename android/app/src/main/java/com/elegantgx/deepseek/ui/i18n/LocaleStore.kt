package com.elegantgx.deepseek.ui.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

/**
 * 上次使用的语言缓存在 SharedPreferences 里，冷启动时先按它套 Configuration，
 * 避免连上服务端之前先闪一帧系统语言；连上后由 [com.elegantgx.deepseek.MainActivity]
 * 拿服务端 `preferences.locale` 校正。
 *
 * 只存 zh-CN / en-US；null（跟随系统）是**删键**，不写哨兵值。
 */
class LocaleStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun read(): String? = LocalePolicy.normalize(preferences.getString(KEY_LOCALE, null))

    /**
     * 写缓存用 `commit()` 而不是 `apply()`：调用方紧接着就 `recreate()`，
     * 新 Activity 的 `attachBaseContext` 必须读到刚写的值。一次几十字节的同步写可以接受。
     */
    fun save(tag: String?) {
        val value = LocalePolicy.normalize(tag)
        preferences.edit().apply {
            if (value == null) {
                remove(KEY_LOCALE)
            } else {
                putString(KEY_LOCALE, value)
            }
        }.commit()
    }

    private companion object {
        const val PREFS_NAME = "ui_locale"
        const val KEY_LOCALE = "locale"
    }
}

/**
 * `MainActivity.attachBaseContext` 用：按本地缓存的语言包一层 Configuration。
 *
 * 缓存为空 = 跟随系统：原样返回，不碰 `Locale.setDefault`，也就不会影响任何系统行为。
 * 有缓存时同步 `Locale.setDefault`，让 `DateTimeFormatter` 之类不读 Context 的地方也一致。
 */
fun wrapLocaleContext(base: Context): Context {
    val tag = LocaleStore(base).read()
    if (tag == null) {
        // 跟随系统：Configuration 原样返回；但进程级 `Locale.getDefault()` 可能还停在上一次
        // 覆盖的语言上（同一个进程里 recreate 不会清它），所以这里也同步回系统默认。
        Locale.setDefault(systemLocale())
        return base
    }
    val locale = Locale.forLanguageTag(tag)
    Locale.setDefault(locale)
    val configuration = Configuration(base.resources.configuration)
    configuration.setLocale(locale)
    return base.createConfigurationContext(configuration)
}

/** 系统默认 Locale；`Resources.getSystem()` 的配置不受 App 自己语言覆盖影响。 */
private fun systemLocale(): Locale =
    Resources.getSystem().configuration.locales[0] ?: Locale.getDefault()

/** 当下真正生效的语言 tag（Activity 的 Configuration 可能已被本地缓存覆盖）。 */
fun currentLocaleTag(context: Context): String? =
    context.resources.configuration.locales[0]?.toLanguageTag()

/** 系统默认语言 tag：跟随系统时以它为准，不受 App 自己 `Locale.setDefault` 的影响。 */
fun systemLocaleTag(): String? =
    Resources.getSystem().configuration.locales[0]?.toLanguageTag()
