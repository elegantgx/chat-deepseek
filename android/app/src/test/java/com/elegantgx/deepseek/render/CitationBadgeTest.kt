package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 正文引用角标的纯逻辑单测：宽度按「文字宽 + 左右内边距，且不小于 15dp」算，
 * 编号收集要能钻进粗体/斜体/链接，并保持正文里的出现顺序。
 *
 * 视觉本身（灰色圆角徽标、抬到基线上方、整块可点）是 Compose 行内内容，真机验收；
 * 这里钉住的是「两位数/三位数不会被裁」和「嵌套里的角标不会漏」。
 */
class CitationBadgeTest {

    @Test
    fun `一位数字走最小宽度`() {
        assertEquals(15, citationBadgeWidthPx(textWidthPx = 6, minWidthPx = 15, padPx = 3))
    }

    @Test
    fun `两位数字按文字宽加内边距`() {
        assertEquals(18, citationBadgeWidthPx(textWidthPx = 12, minWidthPx = 15, padPx = 3))
    }

    @Test
    fun `三位数字继续变宽，不裁数字`() {
        assertEquals(24, citationBadgeWidthPx(textWidthPx = 18, minWidthPx = 15, padPx = 3))
    }

    @Test
    fun `角标编号按出现顺序收集，含粗体斜体链接里的`() {
        val inlines = listOf(
            MdInline.Text("正文"),
            MdInline.Citation(3),
            MdInline.Bold(listOf(MdInline.Text("粗"), MdInline.Citation(11))),
            MdInline.Italic(listOf(MdInline.Citation(2))),
            MdInline.Link("https://example.com", listOf(MdInline.Citation(7))),
        )

        assertEquals(listOf(3, 11, 2, 7), inlines.citationNumbersInOrder())
    }

    @Test
    fun `同一编号出现多次时原样保留，去重在调用方做`() {
        val inlines = listOf(MdInline.Citation(1), MdInline.Text("…"), MdInline.Citation(1))

        assertEquals(listOf(1, 1), inlines.citationNumbersInOrder())
    }
}
