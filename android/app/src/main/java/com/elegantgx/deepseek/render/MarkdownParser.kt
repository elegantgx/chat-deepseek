package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.render.math.MathBlockNode
import com.elegantgx.deepseek.render.math.MathBlockParserFactory
import com.elegantgx.deepseek.render.math.MathInlineNode
import com.elegantgx.deepseek.render.math.MathInlineParserFactory
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.LinkReferenceDefinition
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import java.net.URI

/**
 * Markdown → [MdBlock] 的解析层。
 *
 * 为什么用 commonmark-java 而不是自写：CommonMark 的定界符/优先级规则是「自己写一定会写错」的部分，
 * 照 `docs/android-render.md` 决定 2 用库；但**遍历与行为对齐是自己写的**，不吃 HaliLib 的整套渲染器。
 *
 * 对齐 Web 端 `src/services/markdown/parse.ts` 与 `MarkdownAstRenderer.tsx` 的怪癖：
 * - 不启用删除线扩展（`~~x~~` 保留定界符原样）；
 * - 引用式链接、脚注引用、链接定义都显示原始 markdown 文本（Web 在解析期就把它们换成原文）；
 * - 原始 HTML 当字面文本，`<br>` 视作换行；
 * - 链接只放行 http/https，没写协议补 `https://`，解析失败只留文字；页内锚点只留文字；
 * - `mailto:` 在 Android 上**可点**（主动分叉，Web 只显示文字）；
 * - Markdown 图片渲染成指向图片地址的链接文字，不内嵌；
 * - 关闭 `codeIndented`（Web 的显式选择）：四空格缩进的列表会被当成代码块，这里按列表重解析。
 *
 * 数学（第 4 步）：`$…$`、`$$…$$`、`\(…\)`、`\[…\]` 由 `render/math/` 的两个扩展点解析，
 * 语义对齐 Web 端的 micromark-extension-llm-math；代码块、行内代码、转义里的这些字符不受影响。
 * 模型里只留 tex 与原文，渲染是 Android 侧的事（[MarkdownText]），解析层可以纯 JVM 单测。
 */
object MarkdownParser {

    private val parser: Parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                AutolinkExtension.create(),
                TaskListItemsExtension.create(),
            ),
        )
        // 自定义扩展先于内置解析器尝试：数学的定界符优先级（代码 > 数学 > 文本）由此保证。
        .customBlockParserFactory(MathBlockParserFactory)
        .customInlineContentParserFactory(MathInlineParserFactory)
        .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .build()

    /** 正文里的引用角标；来源不存在时整段删除（与 Web 的 findAndReplace 一致）。 */
    private val citationPattern = Regex("""\[citation:(\d+)]""")

    /**
     * CJK 粗体的补丁：`**注意。**后面` 的闭合 `**` 前是中文标点、后面是中文字符，
     * 按 CommonMark 的 flanking 规则算「不是右闭合」，整对定界符会原样留下。
     * 这里只在「内容以中文标点结尾 + 紧跟中文字符」时补成粗体；嵌套格式不在 v1 范围。
     */
    private val cjkBoldPattern = Regex(
        """\*\*([^*\n]+?[。，、；：！？…—])\*\*(?=[\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF])""",
    )

    /** 段落/列表项首行是否像列表标记；只有这种缩进代码才值得按 Markdown 重解析。 */
    private val listMarkerPattern = Regex("""^\s*([-*+]|\d+[.)])\s+""")

    /** 行内链接/图片的原文形状 `[text](url)` / `![alt](url)`；其余都是引用式链接/脚注。 */
    private val inlineLinkPattern = Regex("""^\[[^\]]*]\(""")
    private val inlineImagePattern = Regex("""^!\[[^\]]*]\(""")

    private val brTagPattern = Regex("""^<br\s*/?>$""", RegexOption.IGNORE_CASE)

    private val schemePattern = Regex("""^[a-zA-Z]+://""")

    fun parse(markdown: String, sources: List<CitationSource> = emptyList()): List<MdBlock> {
        if (markdown.isBlank()) {
            return emptyList()
        }
        return parseBlocks(parser.parse(markdown), markdown, sources)
    }

    private fun parseBlocks(parent: Node, input: String, sources: List<CitationSource>): List<MdBlock> =
        parent.children().flatMap { block(it, input, sources) }.toList()

    private fun block(node: Node, input: String, sources: List<CitationSource>): List<MdBlock> = when (node) {
        is Paragraph -> listOfNotNull(
            MdBlock.Paragraph(inlines(node, input, sources)).takeIf { it.inlines.isNotEmpty() },
        )
        is Heading -> listOf(MdBlock.Heading(node.level, inlines(node, input, sources)))
        is FencedCodeBlock -> listOf(MdBlock.CodeBlock(node.literal.orEmpty().trimEnd('\n'), languageOf(node.info)))
        is IndentedCodeBlock -> indentedFallback(node, input, sources)
        is BlockQuote -> listOf(MdBlock.BlockQuote(parseBlocks(node, input, sources)))
        is BulletList -> listOf(listBlock(node, ordered = false, start = 1, input, sources))
        is OrderedList -> listOf(listBlock(node, ordered = true, start = node.startNumber, input, sources))
        is TableBlock -> listOf(table(node, input, sources))
        is MathBlockNode -> listOf(MdBlock.Math(node.tex, node.source))
        is ThematicBreak -> listOf(MdBlock.ThematicBreak)
        else -> literal(raw(node, input))
    }

    /**
     * `codeIndented` 的替代：commonmark-java 没有关掉缩进代码块的开关。
     * 缩进代码本身是「四空格开头」，若内容首行像列表项，就按 Markdown 重解析；
     * 否则保持代码块（不能把普通缩进代码误拆成段落）。
     */
    private fun indentedFallback(
        node: IndentedCodeBlock,
        input: String,
        sources: List<CitationSource>,
    ): List<MdBlock> {
        val literal = node.literal.orEmpty()
        val code = literal.trimEnd('\n')
        val firstLine = code.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        if (!listMarkerPattern.containsMatchIn(firstLine)) {
            return listOf(MdBlock.CodeBlock(code, language = null))
        }
        val reparsed = parse(code, sources)
        return if (reparsed.any { it.containsList() }) {
            reparsed
        } else {
            listOf(MdBlock.CodeBlock(code, language = null))
        }
    }

    private fun MdBlock.containsList(): Boolean = when (this) {
        is MdBlock.ListBlock -> true
        is MdBlock.BlockQuote -> blocks.any { it.containsList() }
        else -> false
    }

    private fun listBlock(
        node: ListBlock,
        ordered: Boolean,
        start: Int,
        input: String,
        sources: List<CitationSource>,
    ): MdBlock.ListBlock {
        val items = node.children()
            .filterIsInstance<ListItem>()
            .map { item ->
                val marker = item.children().filterIsInstance<TaskListItemMarker>().firstOrNull()
                val children = item.children()
                    .filterNot { it is TaskListItemMarker }
                    .flatMap { block(it, input, sources) }
                    .toList()
                MdBlock.ListItem(children, marker?.isChecked)
            }
            .toList()
        return MdBlock.ListBlock(ordered = ordered, start = start, items = items)
    }

    private fun table(node: TableBlock, input: String, sources: List<CitationSource>): MdBlock.Table {
        val head = node.children()
            .filterIsInstance<TableHead>()
            .flatMap { it.children().filterIsInstance<TableRow>() }
            .toList()
        val body = node.children()
            .filterIsInstance<TableBody>()
            .flatMap { it.children().filterIsInstance<TableRow>() }
            .toList()
        fun row(value: TableRow): List<List<MdInline>> = value.children()
            .filterIsInstance<TableCell>()
            .map { inlines(it, input, sources) }
            .toList()
        return MdBlock.Table(
            header = head.firstOrNull()?.let(::row).orEmpty(),
            rows = body.map(::row),
        )
    }

    private fun literal(text: String?): List<MdBlock> =
        if (text.isNullOrEmpty()) emptyList() else listOf(MdBlock.Literal(text))

    private fun languageOf(info: String?): String? =
        info?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }

    // ---- 行内 ----

    private fun inlines(parent: Node, input: String, sources: List<CitationSource>): List<MdInline> {
        val out = ArrayList<MdInline>()
        for (child in parent.children()) {
            inline(child, input, sources, out)
        }
        return out
    }

    private fun inline(node: Node, input: String, sources: List<CitationSource>, out: MutableList<MdInline>) {
        when (node) {
            is Text -> textInlines(node.literal.orEmpty(), sources, out)
            is SoftLineBreak, is HardLineBreak -> out += MdInline.Text("\n")
            is Emphasis -> out += MdInline.Italic(inlines(node, input, sources))
            is StrongEmphasis -> out += MdInline.Bold(inlines(node, input, sources))
            is Code -> out += MdInline.CodeSpan(node.literal.orEmpty())
            is Link -> link(node, input, sources, out)
            is Image -> image(node, input, out)
            is MathInlineNode -> out += MdInline.Math(node.tex, node.source)
            is HtmlInline -> {
                val value = node.literal.orEmpty()
                out += MdInline.Text(if (brTagPattern.matches(value)) "\n" else value)
            }
            else -> {
                // 认不出的行内节点：有原文就按原文显示，否则继续遍历子节点。
                val raw = raw(node, input)
                if (raw != null) {
                    out += MdInline.Text(raw)
                } else {
                    for (child in node.children()) {
                        inline(child, input, sources, out)
                    }
                }
            }
        }
    }

    private fun link(node: Link, input: String, sources: List<CitationSource>, out: MutableList<MdInline>) {
        val destination = node.destination.orEmpty()
        // 页内锚点只显示链接文字（Web 同判据）。
        if (destination.startsWith("#")) {
            out += inlines(node, input, sources)
            return
        }
        // 引用式链接/脚注引用：Web 显示整段原始 markdown（`[text][ref]`、`[^1]`）。
        val rawText = raw(node, input)
        if (rawText != null && rawText.startsWith("[") && !inlineLinkPattern.containsMatchIn(rawText)) {
            out += MdInline.Text(rawText)
            return
        }
        val url = sanitizeLink(destination) ?: run {
            out += inlines(node, input, sources)
            return
        }
        out += MdInline.Link(url, inlines(node, input, sources))
    }

    private fun image(node: Image, input: String, out: MutableList<MdInline>) {
        val rawText = raw(node, input)
        // 引用式图片同样按原文显示。
        if (rawText != null && rawText.startsWith("![") && !inlineImagePattern.containsMatchIn(rawText)) {
            out += MdInline.Text(rawText)
            return
        }
        val destination = node.destination.orEmpty()
        val url = sanitizeLink(destination)
        if (url == null) {
            if (destination.isNotBlank()) {
                out += MdInline.Text(destination)
            }
        } else {
            // 不内嵌：链接文字就是图片地址，点开在外部浏览器看（与 Web 的 ImageAsLink 一致）。
            out += MdInline.Link(url, listOf(MdInline.Text(url)))
        }
    }

    private fun textInlines(text: String, sources: List<CitationSource>, out: MutableList<MdInline>) {
        var start = 0
        for (match in citationPattern.findAll(text)) {
            plainInlines(text.substring(start, match.range.first), out)
            val number = match.groupValues[1].toIntOrNull()
            if (number != null && sources.any { it.index == number }) {
                out += MdInline.Citation(number)
            }
            // 来源不存在：标记整段删除（Web 的 findAndReplace 返回空串）。
            start = match.range.last + 1
        }
        plainInlines(text.substring(start), out)
    }

    private fun plainInlines(text: String, out: MutableList<MdInline>) {
        if (text.isEmpty()) {
            return
        }
        var start = 0
        for (match in cjkBoldPattern.findAll(text)) {
            if (match.range.first > start) {
                out += MdInline.Text(text.substring(start, match.range.first))
            }
            out += MdInline.Bold(listOf(MdInline.Text(match.groupValues[1])))
            start = match.range.last + 1
        }
        if (start < text.length) {
            out += MdInline.Text(text.substring(start))
        }
    }

    // ---- 工具 ----

    private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

    /** 节点在原文里的片段。块的多行 span 首尾之间可能隔着换行，所以取首 span 起点到末 span 终点。 */
    private fun raw(node: Node, input: String): String? {
        val spans = node.sourceSpans
        if (spans.isEmpty()) {
            return null
        }
        val start = spans.first().inputIndex
        val last = spans.last()
        val end = last.inputIndex + last.length
        if (start < 0 || end > input.length || start > end) {
            return null
        }
        return input.substring(start, end)
    }

    /**
     * 链接白名单：只放行 http/https/mailto；没写协议补 `https://`；解析失败返回 null（只留文字）。
     * 与 Web 的 `sanitizeUrl` 同一套判据。
     */
    internal fun sanitizeLink(url: String): String? {
        var candidate = url.trim()
        if (candidate.isEmpty()) {
            return null
        }
        if (!schemePattern.containsMatchIn(candidate) && !candidate.startsWith("mailto:", ignoreCase = true)) {
            candidate = "https://$candidate"
        }
        return runCatching {
            val uri = URI(candidate)
            when (uri.scheme?.lowercase()) {
                "http", "https" -> uri.takeIf { !it.host.isNullOrBlank() }?.toString()
                "mailto" -> uri.takeIf { candidate.length > "mailto:".length }?.toString()
                else -> null
            }
        }.getOrNull()
    }
}
