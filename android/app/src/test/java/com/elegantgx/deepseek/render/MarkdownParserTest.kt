package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文解析对 `docs/android-render.md` §8「与 src/ 的行为对齐」表的逐条覆盖。
 *
 * 这些断言就是行为契约：以后换解析库/渲染器，红掉的每一条都得先解释清楚为什么可以不同。
 */
class MarkdownParserTest {

    private fun parse(markdown: String, sources: List<CitationSource> = emptyList()): List<MdBlock> =
        MarkdownParser.parse(markdown, sources)

    private fun paragraph(markdown: String, sources: List<CitationSource> = emptyList()): MdBlock.Paragraph =
        parse(markdown, sources).first() as MdBlock.Paragraph

    @Test
    fun `段落里的粗体 斜体 行内代码`() {
        val inlines = paragraph("**粗** *斜* `code`").inlines
        assertEquals(
            listOf(
                MdInline.Bold(listOf(MdInline.Text("粗"))),
                MdInline.Text(" "),
                MdInline.Italic(listOf(MdInline.Text("斜"))),
                MdInline.Text(" "),
                MdInline.CodeSpan("code"),
            ),
            inlines,
        )
    }

    @Test
    fun `标题保留级别`() {
        val blocks = parse("# 一级\n\n### 三级")
        assertEquals(MdBlock.Heading(1, listOf(MdInline.Text("一级"))), blocks[0])
        assertEquals(MdBlock.Heading(3, listOf(MdInline.Text("三级"))), blocks[1])
    }

    @Test
    fun `中文标点结尾的粗体也能闭合`() {
        // CommonMark 默认把 **注意。**后面 整段当文字（flanking 规则），这里必须补成粗体。
        val inlines = paragraph("**注意。**后面接着写").inlines
        assertEquals(
            listOf(
                MdInline.Bold(listOf(MdInline.Text("注意。"))),
                MdInline.Text("后面接着写"),
            ),
            inlines,
        )
    }

    @Test
    fun `删除线不渲染，保留定界符原样`() {
        // 定界符与后面的文字都在同一个 Text 里原样保留，不做任何删除线样式。
        assertEquals(
            listOf(MdInline.Text("~~删除线~~ 后面")),
            paragraph("~~删除线~~ 后面").inlines,
        )
    }

    @Test
    fun `链接协议白名单与补全`() {
        val inlines = paragraph(
            "[a](example.com) [b](#锚点) [c](mailto:x@y.z) [d](javascript:alert(1)) [e](https://ok.example/x)",
        ).inlines
        // 没写协议补 https；锚点只留文字；mailto 可点（Android 主动分叉）；非法协议只留文字。
        assertEquals(MdInline.Link("https://example.com", listOf(MdInline.Text("a"))), inlines[0])
        assertEquals(MdInline.Text("b"), inlines[2])
        assertEquals(MdInline.Link("mailto:x@y.z", listOf(MdInline.Text("c"))), inlines[4])
        assertEquals(MdInline.Text("d"), inlines[6])
        assertEquals(MdInline.Link("https://ok.example/x", listOf(MdInline.Text("e"))), inlines[8])
    }

    @Test
    fun `GFM 自动链接生效`() {
        val inlines = paragraph("访问 https://example.com 试试").inlines
        assertEquals(
            listOf(
                MdInline.Text("访问 "),
                MdInline.Link("https://example.com", listOf(MdInline.Text("https://example.com"))),
                MdInline.Text(" 试试"),
            ),
            inlines,
        )
    }

    @Test
    fun `图片渲染成指向图片地址的链接文字`() {
        val inlines = paragraph("![alt](https://example.com/a.png)").inlines
        assertEquals(
            listOf(
                MdInline.Link(
                    "https://example.com/a.png",
                    listOf(MdInline.Text("https://example.com/a.png")),
                ),
            ),
            inlines,
        )
    }

    @Test
    fun `引用式链接与链接定义显示原文`() {
        val blocks = parse("看 [链接][bar] 这里\n\n[bar]: https://example.com")
        assertEquals(
            listOf(MdInline.Text("看 "), MdInline.Text("[链接][bar]"), MdInline.Text(" 这里")),
            (blocks[0] as MdBlock.Paragraph).inlines,
        )
        assertEquals(MdBlock.Literal("[bar]: https://example.com"), blocks[1])
    }

    @Test
    fun `原始 HTML 当字面文本，br 视作换行`() {
        assertEquals(
            listOf(MdInline.Text("前 "), MdInline.Text("\n"), MdInline.Text(" 后")),
            paragraph("前 <br> 后").inlines,
        )
        assertEquals(MdBlock.Literal("<div>块</div>"), parse("<div>块</div>")[0])
    }

    @Test
    fun `软换行折成正文换行`() {
        assertEquals(
            listOf(MdInline.Text("第一行"), MdInline.Text("\n"), MdInline.Text("第二行")),
            paragraph("第一行\n第二行").inlines,
        )
    }

    @Test
    fun `引用角标有来源才保留，没有就整段删除`() {
        val sources = listOf(CitationSource(1, "https://example.com", "示例"))
        assertEquals(
            listOf(
                MdInline.Text("正文"),
                MdInline.Citation(1),
                MdInline.Text("尾 "),
            ),
            paragraph("正文[citation:1]尾 [citation:9]", sources).inlines,
        )
        // 没有任何来源时标记整体消失，不留半截方括号。
        assertEquals(
            listOf(MdInline.Text("正文"), MdInline.Text("尾 ")),
            paragraph("正文[citation:1]尾 [citation:9]").inlines,
        )
    }

    @Test
    fun `GFM 表格`() {
        val table = parse("| a | b |\n| --- | --- |\n| 1 | 2 |")[0] as MdBlock.Table
        assertEquals(listOf(listOf(MdInline.Text("a")), listOf(MdInline.Text("b"))), table.header)
        assertEquals(
            listOf(listOf(listOf(MdInline.Text("1")), listOf(MdInline.Text("2")))),
            table.rows,
        )
    }

    @Test
    fun `GFM 任务列表`() {
        val list = parse("- [x] 已完成\n- [ ] 未完成")[0] as MdBlock.ListBlock
        assertEquals(false, list.ordered)
        assertEquals(true, list.items[0].task)
        assertEquals(false, list.items[1].task)
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(MdInline.Text("已完成")))),
            list.items[0].blocks,
        )
    }

    @Test
    fun `有序列表保留起始编号`() {
        val list = parse("3. 三\n4. 四")[0] as MdBlock.ListBlock
        assertEquals(true, list.ordered)
        assertEquals(3, list.start)
        assertEquals(2, list.items.size)
    }

    @Test
    fun `缩进的列表按列表解析，缩进的普通代码仍是代码块`() {
        assertTrue(parse("    - 一\n    - 二")[0] is MdBlock.ListBlock)
        assertTrue(parse("    普通缩进代码")[0] is MdBlock.CodeBlock)
    }

    @Test
    fun `代码块保留语言并去掉尾部换行`() {
        val code = parse("```kotlin\nval x = 1\n```")[0] as MdBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
    }

    @Test
    fun `引用与分隔线`() {
        val blocks = parse("> 引用文字\n\n---")
        assertEquals(
            MdBlock.BlockQuote(listOf(MdBlock.Paragraph(listOf(MdInline.Text("引用文字"))))),
            blocks[0],
        )
        assertEquals(MdBlock.ThematicBreak, blocks[1])
    }

    @Test
    fun `协议补全与白名单`() {
        assertEquals("https://example.com", MarkdownParser.sanitizeLink("example.com"))
        assertEquals("https://example.com/x?y=1", MarkdownParser.sanitizeLink("https://example.com/x?y=1"))
        assertEquals("mailto:a@b.c", MarkdownParser.sanitizeLink("mailto:a@b.c"))
        assertNull(MarkdownParser.sanitizeLink("javascript:alert(1)"))
        assertNull(MarkdownParser.sanitizeLink(""))
        assertNull(MarkdownParser.sanitizeLink("https://"))
    }

    @Test
    fun `任务列表的勾选框接在第一段行内`() {
        val list = parse("- [x] 已完成\n- [ ] 未完成")[0] as MdBlock.ListBlock
        val checked = list.items[0].withTaskMarker("☑  ")
        assertEquals(1, checked.size)
        val paragraph = checked[0] as MdBlock.Paragraph
        assertEquals(
            listOf(MdInline.Text("☑  "), MdInline.Text("已完成")),
            paragraph.inlines,
        )

        val unchecked = list.items[1].withTaskMarker("□  ")
        assertEquals(
            MdInline.Text("□  "),
            (unchecked[0] as MdBlock.Paragraph).inlines.first(),
        )
    }

    @Test
    fun `流式中的半截标记不会抛异常`() {
        // 流式每 250ms 把当前累积文本整段重解析，这一拍拿到半截语法是常态：
        // 未闭合的强调、围栏、公式、表格、链接、HTML 都必须能出一份模型，下一拍再自愈。
        val fragments = listOf(
            "**标题",
            "## 标题",
            "```kotlin\nfun main() {",
            "| 列 A | 列 B |",
            "\$x^2 +",
            "\\[a+b",
            "~~删除",
            "[链接](htt",
            "<div",
        )
        fragments.forEach { fragment ->
            // 只要求不抛异常；具体结构由下一拍（完整文本）的用例负责。
            MarkdownParser.parse(fragment)
        }
    }
}
