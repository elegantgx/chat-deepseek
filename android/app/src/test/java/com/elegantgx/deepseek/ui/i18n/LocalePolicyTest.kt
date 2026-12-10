package com.elegantgx.deepseek.ui.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalePolicyTest {

    @Test
    fun `只认识 zh-CN 与 en-US`() {
        assertEquals("zh-CN", LocalePolicy.normalize("zh-CN"))
        assertEquals("en-US", LocalePolicy.normalize("en-US"))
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
        assertFalse(LocalePolicy.shouldRecreate("en-US", null, "en-US"))
        assertTrue(LocalePolicy.shouldRecreate("zh-CN", null, "en-US"))
        assertFalse(LocalePolicy.shouldRecreate("en-US", "fr-FR", "en-US"))
    }

    @Test
    fun `系统语言不是中英时不会被强行改掉`() {
        assertFalse(LocalePolicy.shouldRecreate("ja-JP", null, "ja-JP"))
        assertTrue(LocalePolicy.shouldRecreate("ja-JP", "zh-CN", "ja-JP"))
    }
}
