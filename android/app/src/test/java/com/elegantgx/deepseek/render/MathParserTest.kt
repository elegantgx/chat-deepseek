package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MathParserTest {

    private fun parse(markdown: String, sources: List<CitationSource> = emptyList()): List<MdBlock> =
        MarkdownParser.parse(markdown, sources)

    private fun paragraph(
        markdown: String,
        sources: List<CitationSource> = emptyList(),
    ): MdBlock.Paragraph = parse(markdown, sources).first() as MdBlock.Paragraph

    private fun collectMath(inlines: List<MdInline>): List<MdInline.Math> = inlines.flatMap { inline ->
        when (inline) {
            is MdInline.Math -> listOf(inline)
            is MdInline.Bold -> collectMath(inline.children)
            is MdInline.Italic -> collectMath(inline.children)
            is MdInline.Link -> collectMath(inline.children)
            else -> emptyList()
        }
    }

    private fun inlineMath(markdown: String): MdInline.Math {
        val found = collectMath(paragraph(markdown).inlines)
        assertEquals("应当恰好有一个行内公式: $markdown", 1, found.size)
        return found[0]
    }

    private fun blockMath(markdown: String): MdBlock.Math {
        val found = parse(markdown).filterIsInstance<MdBlock.Math>()
        assertEquals("应当恰好有一个块级公式: $markdown", 1, found.size)
        return found[0]
    }

    private fun assertNoMath(markdown: String) {
        val blocks = parse(markdown)
        val found = blocks.sumOf { block ->
            when (block) {
                is MdBlock.Math -> 1
                is MdBlock.Paragraph -> collectMath(block.inlines).size
                is MdBlock.Heading -> collectMath(block.inlines).size
                else -> 0
            }
        }
        assertEquals("不应解析出公式: $markdown", 0, found)
    }

    @Test
    fun `四种分隔符都是行内公式`() {
        val dollar = inlineMath("行内 \$a+b\$ 公式")
        assertEquals("a+b", dollar.tex)
        assertEquals("\$a+b\$", dollar.source)
        val paren = inlineMath("行内 \\(a+b\\) 公式")
        assertEquals("a+b", paren.tex)
        assertEquals("\\(a+b\\)", paren.source)
        assertEquals("a+b", inlineMath("行内 \\[a+b\\] 公式").tex)
    }

    @Test
    fun `圆括号在任何位置都是行内，单行双美元也退回行内`() {
        val blocks = parse("\\(a\\)\nnext")
        assertTrue(blocks[0] is MdBlock.Paragraph)
        assertEquals("a", inlineMath("\\(a\\)").tex)
        assertTrue(blocks.none { it is MdBlock.Math })

        val inline = parse("\$\$a+b\$\$")
        assertTrue(inline.single() is MdBlock.Paragraph)
        assertEquals("a+b", inlineMath("\$\$a+b\$\$").tex)
    }

    @Test
    fun `双美元与反斜杠方括号围栏都是块级公式`() {
        val double = blockMath("\$\$\na+b\n\$\$")
        assertEquals("a+b", double.tex)
        assertEquals("$$", double.source)
        assertEquals("a+b", blockMath("\\[\na+b\n\\]").tex)
    }

    @Test
    fun `方括号开栏行可以带内容`() {
        assertEquals("a", blockMath("\\[ a").tex)

        run {
            val blocks = parse("\\[\na \\]\n后")
            assertEquals("a ", (blocks[0] as MdBlock.Math).tex)
            assertTrue(blocks[1] is MdBlock.Paragraph)
        }

    }

    @Test
    fun `双美元开栏行的 meta 被忽略`() {
        assertEquals("x < y", blockMath("\$\$asciimath\nx < y\n\$\$").tex)
    }

    @Test
    fun `双美元围栏保留内容行空白、剥掉开栏缩进，关栏允许缩进`() {
        assertEquals("  a  ", blockMath("\$\$\n  a  \n\$\$").tex)
        assertEquals("  a", blockMath("  \$\$\n    a\n  \$\$").tex)
        assertEquals("a", blockMath("  \$\$\n  a\n  \$\$").tex)
        assertEquals("a", blockMath("\$\$\na\n     \$\$").tex)
    }

    @Test
    fun `双美元关栏必须独占一行`() {
        assertEquals("a\n\$\$ x", blockMath("\$\$\na\n\$\$ x").tex)
    }

    @Test
    fun `块级公式可以打断段落`() {
        val blocks = parse("para\n\$\$\nx\n\$\$")
        assertEquals(MdBlock.Paragraph(listOf(MdInline.Text("para"))), blocks[0])
        assertEquals("x", (blocks[1] as MdBlock.Math).tex)

        run {
            val quoted = parse("> \$\$\n> x\n> \$\$").single() as MdBlock.BlockQuote
            assertEquals("x", (quoted.blocks.single() as MdBlock.Math).tex)
            val list = parse("- 项\n  \$\$\n  x\n  \$\$").single() as MdBlock.ListBlock
            assertEquals(1, list.items.size)
            assertTrue(list.items[0].blocks.any { it is MdBlock.Math })
        }

    }

    @Test
    fun `空块级公式保留原文`() {
        val double = blockMath("\$\$")
        assertEquals("", double.tex)
        assertEquals("\$\$", double.source)
        val bracket = blockMath("\\[\\]")
        assertEquals("", bracket.tex)
        assertTrue(bracket.source.isNotBlank())
    }

    @Test
    fun `公式首尾裁掉一层 padding`() {
        assertEquals("a", inlineMath("\$ a \$").tex)
        assertEquals(" a ", inlineMath("\$  a  \$").tex)
        assertEquals("a", inlineMath("\\( a \\)").tex)
    }

    @Test
    fun `公式可以跨软换行但不能跨空行`() {
        assertEquals("a\nb", inlineMath("\$a\nb\$").tex)
        val blocks = parse("\$a\n\nb\$")
        assertEquals(2, blocks.size)
        assertNoMath("\$a\n\nb\$")
    }

    @Test
    fun `转义美元不是公式`() {
        assertEquals(listOf(MdInline.Text("\$a\$")), paragraph("\\\$a\\\$").inlines)

        run {
            val math = inlineMath("x \\\$\$a\$ y")
            assertEquals("a", math.tex)
        }

    }

    @Test
    fun `行内代码与围栏代码保护美元`() {
        assertEquals(
            listOf(MdInline.CodeSpan("\$a\$"), MdInline.Text(" 行内代码")),
            paragraph("`\$a\$` 行内代码").inlines,
        )
        assertEquals("\$x\$", (parse("```\n\$x\$\n```").single() as MdBlock.CodeBlock).code)
        assertNoMath("`\$a\$`")
        assertNoMath("```\n\$a\$\n```")
    }

    @Test
    fun `美元串按等长配对，紧挨的美元不重新开公式`() {
        assertEquals("a\$\$b", inlineMath("\$a\$\$b\$").tex)
        assertNoMath("x \$\$a\$ y")
        assertNoMath("x \$\$\$\$ y")
        assertEquals("a", inlineMath("x \$\$\$a\$\$\$ y").tex)
        assertEquals("a", inlineMath("x \$\$\$\$a\$\$\$\$ y").tex)
    }

    @Test
    fun `行内公式里的反斜杠不做转义`() {
        assertEquals("a\\)b", inlineMath("\$a\\)b\$").tex)
        assertEquals("a\\ b", inlineMath("x \\(a\\ b\\) y").tex)
        assertEquals("a\\zb", inlineMath("x \\(a\\zb\\) y").tex)
    }

    @Test
    fun `未闭合或空的行内公式保留原文`() {
        assertEquals(listOf(MdInline.Text("开头 \$a 没有闭合")), paragraph("开头 \$a 没有闭合").inlines)
        assertNoMath("x \\(a y")
        assertNoMath("x \\[a y")
        val paren = inlineMath("前 \\(\\) 后")
        assertEquals("", paren.tex)
        assertEquals("\\(\\)", paren.source)
        assertEquals("", inlineMath("前 \\[\\] 后").tex)
        assertTrue(inlineMath("前 \$ \$ 后").tex.isBlank())
    }

    @Test
    fun `引用角标与公式互不干扰`() {
        val sources = listOf(CitationSource(1, "https://example.com", "示例"))
        val inlines = paragraph("[citation:1] \$x\$", sources).inlines
        assertTrue(inlines.contains(MdInline.Citation(1)))
        assertEquals("x", collectMath(inlines).single().tex)
    }

    @Test
    fun `粗体里的公式与公式里的星号`() {
        assertEquals(
            listOf(MdInline.Bold(listOf(MdInline.Math("a", "\$a\$")))),
            paragraph("**\$a\$**").inlines,
        )
        assertEquals("**a**", inlineMath("\$\$**a**\$\$").tex)
    }

    @Test
    fun `链接与 HTML 里的美元`() {
        val link = paragraph("[x](https://a.com/\$b\$)").inlines.single() as MdInline.Link
        assertEquals("https://a.com/\$b\$", link.url)
        assertEquals(1, collectMath(paragraph("<b>\$a\$</b>").inlines).size)
        assertEquals(MdBlock.Literal("<div>\n\$a\$\n</div>"), parse("<div>\n\$a\$\n</div>").single())

        run {
            val heading = parse("# 标题 \$x\$").single() as MdBlock.Heading
            assertEquals("x", collectMath(heading.inlines).single().tex)
            val table = parse("| a | b |\n| - | - |\n| \$x\$ | y |").single() as MdBlock.Table
            assertEquals("x", collectMath(table.rows.single()[0]).single().tex)
        }

    }

    @Test
    fun `货币写法的美元会跨空格配对`() {
        assertEquals("5 和 ", inlineMath("价格 \$5 和 \$6").tex)
    }

    @Test
    fun `缩进四空格的公式是代码块`() {
        assertTrue(parse("    \$\$a\$\$").single() is MdBlock.CodeBlock)
    }
}
