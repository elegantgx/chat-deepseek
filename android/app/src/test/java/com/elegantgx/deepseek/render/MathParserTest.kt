package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 数学公式的解析行为契约（`docs/android-render.md` §6 与 §8 的数学部分）。
 *
 * 每条期望值都是拿 Web 端同一套扩展（`src/services/markdown/parse.ts` 的
 * `micromark-extension-llm-math` + `singleDollarTextMath: true`）实跑出来的结果，
 * 不是凭印象写的——两端定稿必须一致，中间过程才允许不同。
 *
 * 断言粒度：这里钉「哪些写法成公式、tex/source 是什么、块级/行内怎么落」，
 * 不钉普通文本节点怎么切分（那是 [MarkdownParserTest] 的范围，切分变了不算数学行为变化）。
 */
class MathParserTest {

    // ---- 工具 ----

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

    // ---- 行内：四种分隔符 ----

    @Test
    fun `单美元是行内公式`() {
        val math = inlineMath("行内 \$a+b\$ 公式")
        assertEquals("a+b", math.tex)
        assertEquals("\$a+b\$", math.source)
    }

    @Test
    fun `反斜杠圆括号是行内公式`() {
        val math = inlineMath("行内 \\(a+b\\) 公式")
        assertEquals("a+b", math.tex)
        assertEquals("\\(a+b\\)", math.source)
    }

    @Test
    fun `反斜杠方括号在行内位置是行内公式`() {
        // 只有行首的 `\[` 是块级；句中的 `\[...\]` 与 Web 端一样是行内公式。
        val math = inlineMath("行内 \\[a+b\\] 公式")
        assertEquals("a+b", math.tex)
    }

    @Test
    fun `圆括号在行首仍然是行内公式`() {
        // 块级只有 `\[`，`\(` 任何位置都是行内（Web 端实测一致）。
        val blocks = parse("\\(a\\)\nnext")
        assertTrue(blocks[0] is MdBlock.Paragraph)
        assertEquals("a", inlineMath("\\(a\\)").tex)
        assertTrue(blocks.none { it is MdBlock.Math })
    }

    @Test
    fun `单行双美元是行内公式而不是块级`() {
        // Web 端怪癖：`$$` 块级要求开栏后换行；同一行还有 `$` 时 micromark 的 meta 会让块级构造失败，
        // 于是 `$$a+b$$` 退回行内。这里必须同样处理，否则同一篇回复两端排版不一致。
        val blocks = parse("\$\$a+b\$\$")
        assertTrue(blocks.single() is MdBlock.Paragraph)
        assertEquals("a+b", inlineMath("\$\$a+b\$\$").tex)
    }

    // ---- 块级 ----

    @Test
    fun `双美元围栏是块级公式`() {
        val math = blockMath("\$\$\na+b\n\$\$")
        assertEquals("a+b", math.tex)
        assertEquals("$$", math.source)
    }

    @Test
    fun `反斜杠方括号围栏是块级公式`() {
        val math = blockMath("\\[\na+b\n\\]")
        assertEquals("a+b", math.tex)
    }

    @Test
    fun `方括号开栏行可以带内容`() {
        // `\[ a` 的第一行内容就是公式内容（Web 端先吃掉 `\[` 后的空白）。
        assertEquals("a", blockMath("\\[ a").tex)
    }

    @Test
    fun `方括号关栏可以在内容行行尾`() {
        val blocks = parse("\\[\na \\]\n后")
        assertEquals("a ", (blocks[0] as MdBlock.Math).tex)
        assertTrue(blocks[1] is MdBlock.Paragraph)
    }

    @Test
    fun `双美元开栏行的 meta 被忽略`() {
        // 与 Web 端一致：开栏 `$$` 之后到行尾是 meta，不是公式内容。
        assertEquals("x < y", blockMath("\$\$asciimath\nx < y\n\$\$").tex)
    }

    @Test
    fun `双美元围栏保留内容行的空白`() {
        assertEquals("  a  ", blockMath("\$\$\n  a  \n\$\$").tex)
    }

    @Test
    fun `双美元围栏剥掉与开栏等量的缩进`() {
        // 实测 Web 端剥的是「开栏缩进」这么多空格，比如开栏缩进 2、内容行缩进 4 → 还剩 2 个空格。
        assertEquals("  a", blockMath("  \$\$\n    a\n  \$\$").tex)
        assertEquals("a", blockMath("  \$\$\n  a\n  \$\$").tex)
    }

    @Test
    fun `双美元关栏允许缩进`() {
        assertEquals("a", blockMath("\$\$\na\n     \$\$").tex)
    }

    @Test
    fun `双美元关栏必须独占一行`() {
        // 关栏行后面还有别的字符时不算关栏，按 Web 端行为整段吞进公式（不渲染成两块）。
        assertEquals("a\n\$\$ x", blockMath("\$\$\na\n\$\$ x").tex)
    }

    @Test
    fun `块级公式可以打断段落`() {
        val blocks = parse("para\n\$\$\nx\n\$\$")
        assertEquals(MdBlock.Paragraph(listOf(MdInline.Text("para"))), blocks[0])
        assertEquals("x", (blocks[1] as MdBlock.Math).tex)
    }

    @Test
    fun `块级公式在引用与列表里`() {
        val quoted = parse("> \$\$\n> x\n> \$\$").single() as MdBlock.BlockQuote
        assertEquals("x", (quoted.blocks.single() as MdBlock.Math).tex)
        val list = parse("- 项\n  \$\$\n  x\n  \$\$").single() as MdBlock.ListBlock
        assertEquals(1, list.items.size)
        assertTrue(list.items[0].blocks.any { it is MdBlock.Math })
    }

    @Test
    fun `空块级公式保留原文`() {
        // 空公式必须降级显示源码（docs §6「任何情况都不许留白」），所以 source 必须非空。
        val double = blockMath("\$\$")
        assertEquals("", double.tex)
        assertEquals("\$\$", double.source)
        val bracket = blockMath("\\[\\]")
        assertEquals("", bracket.tex)
        assertTrue(bracket.source.isNotBlank())
    }

    // ---- padding ----

    @Test
    fun `公式首尾裁掉一层 padding`() {
        assertEquals("a", inlineMath("\$ a \$").tex)
        // 只裁一层：`$  a  $` 两端各剩一个空格（micromark 的 resolver 只标一个 padding 事件）。
        assertEquals(" a ", inlineMath("\$  a  \$").tex)
        assertEquals("a", inlineMath("\\( a \\)").tex)
    }

    @Test
    fun `公式可以跨软换行但不能跨空行`() {
        assertEquals("a\nb", inlineMath("\$a\nb\$").tex)
        // 空行分段落，公式就断了，两端都按普通文本保留。
        val blocks = parse("\$a\n\nb\$")
        assertEquals(2, blocks.size)
        assertNoMath("\$a\n\nb\$")
    }

    // ---- 转义与优先级 ----

    @Test
    fun `转义美元不是公式`() {
        assertEquals(
            listOf(MdInline.Text("\$a\$")),
            paragraph("\\\$a\\\$").inlines,
        )
    }

    @Test
    fun `转义美元后紧跟的美元仍可开公式`() {
        // Web 端 `\$` 是 characterEscape，紧随的 `$` 允许开公式；这里同样要能开。
        val math = inlineMath("x \\\$\$a\$ y")
        assertEquals("a", math.tex)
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
    fun `不等长的美元串算内容`() {
        // micromark：闭合定界符必须与开栏等长，不等长的整串 `$` 是内容。
        assertEquals("a\$\$b", inlineMath("\$a\$\$b\$").tex)
    }

    @Test
    fun `紧挨未转义美元的美元不能再开公式`() {
        // Web 端 `previous` 回调：`$$a$` 不会从第二个 `$` 重新解释出一个公式。
        assertNoMath("x \$\$a\$ y")
        // 一串 4 个美元没有等长闭合，也不成公式。
        assertNoMath("x \$\$\$\$ y")
    }

    @Test
    fun `三个美元与四个美元可以配成行内公式`() {
        assertEquals("a", inlineMath("x \$\$\$a\$\$\$ y").tex)
        assertEquals("a", inlineMath("x \$\$\$\$a\$\$\$\$ y").tex)
    }

    @Test
    fun `行内公式里的反斜杠不做转义`() {
        // Web 端 mathText 不处理转义：`\)` 在 `$...$` 里就是普通字符，闭合只看 `$`。
        assertEquals("a\\)b", inlineMath("\$a\\)b\$").tex)
        // `\(...\)` 里 `\` + 非闭合字符成对当内容，TeX 命令原样带进去。
        assertEquals("a\\ b", inlineMath("x \\(a\\ b\\) y").tex)
        assertEquals("a\\zb", inlineMath("x \\(a\\zb\\) y").tex)
    }

    @Test
    fun `未闭合的行内公式保留原文`() {
        assertEquals(
            listOf(MdInline.Text("开头 \$a 没有闭合")),
            paragraph("开头 \$a 没有闭合").inlines,
        )
        assertNoMath("x \\(a y")
        assertNoMath("x \\[a y")
    }

    @Test
    fun `空行内公式保留原文`() {
        val paren = inlineMath("前 \\(\\) 后")
        assertEquals("", paren.tex)
        assertEquals("\\(\\)", paren.source)
        val bracket = inlineMath("前 \\[\\] 后")
        assertEquals("", bracket.tex)
        val dollar = inlineMath("前 \$ \$ 后")
        // 只有一个空格、没有实质内容：padding 不裁，tex 就是空白串，渲染层按空公式降级。
        assertTrue(dollar.tex.isBlank())
    }

    // ---- 与其他语法互不干扰 ----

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
        // 公式内部的星号是 TeX 内容，不参与 Markdown 加粗解析。
        assertEquals("**a**", inlineMath("\$\$**a**\$\$").tex)
    }

    @Test
    fun `链接与 HTML 里的美元`() {
        // 链接目的地里的 `$` 不参与公式解析。
        val link = paragraph("[x](https://a.com/\$b\$)").inlines.single() as MdInline.Link
        assertEquals("https://a.com/\$b\$", link.url)
        // 行内 HTML 两侧照旧，公式在中间。
        assertEquals(1, collectMath(paragraph("<b>\$a\$</b>").inlines).size)
        // HTML 块整块当字面文本，不解析公式。
        assertEquals(MdBlock.Literal("<div>\n\$a\$\n</div>"), parse("<div>\n\$a\$\n</div>").single())
    }

    @Test
    fun `标题与表格单元格里的公式`() {
        val heading = parse("# 标题 \$x\$").single() as MdBlock.Heading
        assertEquals("x", collectMath(heading.inlines).single().tex)
        val table = parse("| a | b |\n| - | - |\n| \$x\$ | y |").single() as MdBlock.Table
        assertEquals("x", collectMath(table.rows.single()[0]).single().tex)
    }

    @Test
    fun `货币写法的美元会跨空格配对`() {
        // Web 端怪癖也照抄：`$5 和 $6` 会被当成一个行内公式 `5 和 `，而不是两个货币符号。
        assertEquals("5 和 ", inlineMath("价格 \$5 和 \$6").tex)
    }

    @Test
    fun `缩进四空格的公式是代码块`() {
        // Web 端关掉了 codeIndented，那里是公式；Android 保留 commonmark 默认（§8 已有记录的差异）。
        assertTrue(parse("    \$\$a\$\$").single() is MdBlock.CodeBlock)
    }
}
