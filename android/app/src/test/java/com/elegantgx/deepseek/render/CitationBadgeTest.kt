package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Test

class CitationBadgeTest {

    @Test
    fun `宽度取文字宽加内边距，且不小于最小宽度`() {
        assertEquals(15, citationBadgeWidthPx(textWidthPx = 6, minWidthPx = 15, padPx = 3))
        assertEquals(18, citationBadgeWidthPx(textWidthPx = 12, minWidthPx = 15, padPx = 3))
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
