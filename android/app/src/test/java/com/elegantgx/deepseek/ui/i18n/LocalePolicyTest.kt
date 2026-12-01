package com.elegantgx.deepseek.ui.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 运行时语言的纯判据：服务端/缓存 tag 归一化 + 什么时候必须 recreate。
 *
 * 不碰 Android 框架（只用 java.util.Locale），所以是普通 JVM 单测。
 * 「避免 recreate 循环」的闭环也在这里钉住：目标语言与当前 Configuration 一致时不再重建。
 */
class LocalePolicyTest {

    @Test
    fun `只认识 zh-CN 与 en-US`() {
        assertEquals("zh-CN", LocalePolicy.normalize("zh-CN"))
        assertEquals("en-US", LocalePolicy.normalize("en-US"))
        // null / system / 服务端脏数据 / 别的语言：一律当「跟随系统」。
        assertNull(LocalePolicy.normalize(null))
        assertNull(LocalePolicy.normalize("system"))
        assertNull(LocalePolicy.normalize("zh"))
        assertNull(LocalePolicy.normalize("fr-FR"))
    }

    @Test
    fun `同一语言的 tag 比较`() {
        assertTrue(LocalePolicy.sameLocale("zh-CN", "zh-CN"))
        assertTrue(LocalePolicy.sameLocale(null, null))
        assertFalse(LocalePolicy.sameLocale("zh-CN", "en-US"))
        assertFalse(LocalePolicy.sameLocale("zh-CN", null))
    }

    @Test
    fun `目标与当前 Configuration 一致时不重建`() {
        // 冷启动缓存 / 上一次 recreate 之后就是这种状态：不重建，循环到此为止。
        assertFalse(LocalePolicy.shouldRecreate("zh-CN", "zh-CN", "en-US"))
        assertFalse(LocalePolicy.shouldRecreate("en-US", "en-US", "zh-CN"))
    }

    @Test
    fun `目标语言与当前 Configuration 不一致时重建`() {
        assertTrue(LocalePolicy.shouldRecreate("zh-CN", "en-US", "zh-CN"))
        assertTrue(LocalePolicy.shouldRecreate("en-US", "zh-CN", "en-US"))
    }

    @Test
    fun `跟随系统时以系统语言为准`() {
        // 系统英文、服务端未设置（null）：当前英文就不必重建。
        assertFalse(LocalePolicy.shouldRecreate("en-US", null, "en-US"))
        // 之前是中文缓存、服务端改成跟随系统（系统英文）：要重建回系统语言。
        assertTrue(LocalePolicy.shouldRecreate("zh-CN", null, "en-US"))
        // 服务端写了未识别的值（例如 Web 端未来加了语言）也按跟随系统处理。
        assertFalse(LocalePolicy.shouldRecreate("en-US", "fr-FR", "en-US"))
    }

    @Test
    fun `系统语言不是中英时不会被强行改掉`() {
        assertFalse(LocalePolicy.shouldRecreate("ja-JP", null, "ja-JP"))
        assertTrue(LocalePolicy.shouldRecreate("ja-JP", "zh-CN", "ja-JP"))
    }
}
