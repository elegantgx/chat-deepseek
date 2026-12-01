package com.elegantgx.deepseek.render

import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 标题行高回归：HaliLib 的默认标题样式不带 lineHeight，曾经继承正文 24sp，
 * 36sp 的 h1 换行后两行直接叠在一起（2026-12-01 真机截图）。
 * 这里钉住「每一级的行高都严格大于字号」，防止以后换字号时又忘了行高。
 */
class HeadingStyleTest {

    @Test
    fun `每一级标题的行高都大于字号`() {
        for (level in 0..5) {
            val style = HeadingStyle(level, TextStyle.Default)
            assertTrue(
                "level=$level fontSize=${style.fontSize} lineHeight=${style.lineHeight}",
                style.lineHeight.value > style.fontSize.value,
            )
        }
    }
}
