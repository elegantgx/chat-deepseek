package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「定帧格式化 + 连续纯文本尾巴」的接缝规则。
 *
 * 这些断言钉住的是：尾巴必须接进最后一个块（不能每次 tick 断一段），
 * 而且尾巴里的 markdown 不能被提前解析；解析只发生在下一拍把尾巴并入前缀时。
 */
class PlainTailTest {

    private fun append(prefix: String, tail: String): List<MdBlock> =
        MarkdownParser.parse(prefix).appendPlainTail(prefix, tail)

    @Test
    fun `段落尾巴接在同一段`() {
        val blocks = append("这是 **粗体**", "，后面")
        assertEquals(1, blocks.size)
        val paragraph = blocks[0] as MdBlock.Paragraph
        assertEquals(MdInline.Text("，后面"), paragraph.inlines.last())
    }

    @Test
    fun `段落换行后的尾巴保留换行但不空行`() {
        val paragraph = append("第一行\n", "第二行")[0] as MdBlock.Paragraph
        val text = paragraph.inlines.filterIsInstance<MdInline.Text>().joinToString("") { it.text }
        assertEquals("第一行\n第二行", text)
    }

    @Test
    fun `尾巴里的 markdown 不被提前解析`() {
        val blocks = append("正文", " **不是粗体**")
        val paragraph = blocks[0] as MdBlock.Paragraph
        assertEquals(MdInline.Text(" **不是粗体**"), paragraph.inlines.last())
        assertTrue(paragraph.inlines.none { it is MdInline.Bold })
    }

    @Test
    fun `空行后的尾巴另起一段`() {
        val blocks = append("第一段\n\n", "第二段")
        assertEquals(2, blocks.size)
        assertEquals(
            MdBlock.Paragraph(listOf(MdInline.Text("第二段"))),
            blocks[1],
        )
    }

    @Test
    fun `未换行的标题继续写标题`() {
        val blocks = append("## 标题", "续")
        val heading = blocks[0] as MdBlock.Heading
        assertEquals(MdInline.Text("续"), heading.inlines.last())
    }

    @Test
    fun `标题换行后尾巴另起一段`() {
        val blocks = append("## 标题\n", "正文")
        assertEquals(2, blocks.size)
        assertTrue(blocks[1] is MdBlock.Paragraph)
    }

    @Test
    fun `未闭合围栏的尾巴仍属于代码`() {
        val blocks = append("```kotlin\nfun main() {", "\n}")
        val code = blocks[0] as MdBlock.CodeBlock
        assertEquals("fun main() {\n}", code.code)
        assertEquals(1, blocks.size)
    }

    @Test
    fun `围栏闭合后尾巴另起一段`() {
        val blocks = append("```\ncode\n```", "after")
        assertEquals(2, blocks.size)
        assertEquals("code", (blocks[0] as MdBlock.CodeBlock).code)
        assertEquals(MdBlock.Paragraph(listOf(MdInline.Text("after"))), blocks[1])
    }

    @Test
    fun `只有一个开围栏时不会被误判成已闭合`() {
        val blocks = append("```", "code")
        assertEquals(1, blocks.size)
        assertEquals("code", (blocks[0] as MdBlock.CodeBlock).code)
    }

    @Test
    fun `未闭合代码里的空行仍是代码`() {
        val blocks = append("```\ncode\n\n", "more")
        assertEquals(1, blocks.size)
        assertTrue((blocks[0] as MdBlock.CodeBlock).code.contains("more"))
    }

    @Test
    fun `列表尾巴接在最后一项`() {
        val blocks = append("- 一\n- 二", "续")
        val list = blocks[0] as MdBlock.ListBlock
        val paragraph = list.items.last().blocks.last() as MdBlock.Paragraph
        assertEquals(MdInline.Text("续"), paragraph.inlines.last())
    }

    @Test
    fun `表格后尾巴另起一段`() {
        val blocks = append("| a | b |\n| --- | --- |\n| 1 | 2 |", "after")
        assertEquals(2, blocks.size)
        assertTrue(blocks[1] is MdBlock.Paragraph)
    }

    @Test
    fun `空前缀时尾巴成段`() {
        val blocks = emptyList<MdBlock>().appendPlainTail("", "第一句")
        assertEquals(MdBlock.Paragraph(listOf(MdInline.Text("第一句"))), blocks.single())
    }
}
