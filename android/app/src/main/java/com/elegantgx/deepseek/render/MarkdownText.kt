package com.elegantgx.deepseek.render

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import com.elegantgx.deepseek.render.math.LocalMathFailureReporter
import com.elegantgx.deepseek.render.math.LocalMathRenderContext
import com.elegantgx.deepseek.render.math.MathBlockView
import com.elegantgx.deepseek.render.math.MathFailure
import com.elegantgx.deepseek.render.math.MathInlineVisual
import com.elegantgx.deepseek.render.math.MathRenderContext
import com.elegantgx.deepseek.render.math.MathRenderer
import com.elegantgx.deepseek.render.math.rememberMathInlineVisual
import com.elegantgx.deepseek.render.mermaid.MermaidBlockView
import com.halilibo.richtext.ui.BlockQuote
import com.halilibo.richtext.ui.FormattedList
import com.halilibo.richtext.ui.Heading
import com.halilibo.richtext.ui.HorizontalRule
import com.halilibo.richtext.ui.ListType
import com.halilibo.richtext.ui.RichTextScope
import com.halilibo.richtext.ui.Table
import com.halilibo.richtext.ui.material3.RichText
import com.halilibo.richtext.ui.string.RichTextString
import com.halilibo.richtext.ui.string.Text as RichTextStringText
import com.halilibo.richtext.ui.string.richTextString
import com.halilibo.richtext.ui.string.withFormat

/**
 * 正文 Markdown 的 Compose 渲染入口。
 *
 * 只用 HaliLib 的排版原语（RichTextString / Heading / FormattedList / Table），
 * **AST 遍历与块分派是自己写的**（[MarkdownParser]）：这样加自定义节点、按块给稳定 key、
 * 换渲染实现都不用改库源码，也不需要 fork。代码块是高亮过的 [CodeBlockView]，
 * 没有用 HaliLib 的 CodeBlock（它只收纯文本、没法上色）。
 *
 * 公式按 `docs/android-render.md` §11 第 4 步接上：行内公式是嵌进文本流的位图
 *（`InlineContent` + 基线对齐，见 `render/math/MathViews.kt`），块级公式是居中的位图；
 * 失败一律降级为源码，不留白。第 5 步的 Mermaid 代码块改走 `render/mermaid/` 的
 * 离屏 WebView 管线（SVG → canvas → PNG），渲染失败时 `MermaidBlockView` 自己降级回代码块。
 *
 * 组合期一次性算出 [MathRenderContext]（字号/主题色/可用宽度）并通过 CompositionLocal 下传，
 * 块与行内的公式渲染、以及「太宽」判定都用它；`maxWidthPx` 取的是**这一列**的可用宽度，
 * 所以引用、列表里的缩进会被算进去。
 */
@Composable
fun MarkdownText(
    markdown: String,
    sources: List<CitationSource> = emptyList(),
    modifier: Modifier = Modifier,
    onMathFailure: ((MathFailure, String) -> Unit)? = null,
) {
    if (markdown.isBlank()) {
        return
    }
    val blocks = remember(markdown, sources) { MarkdownParser.parse(markdown, sources) }
    if (blocks.isEmpty()) {
        return
    }
    val bodyStyle = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    // 公式字号跟着正文字号走（含服务端字号偏好乘进 LocalDensity 的 fontScale，sp→px 时会带上），
    // 再乘一个观感系数，见 MathRenderer.FONT_SCALE。
    val textSizePx = with(density) { bodyStyle.fontSize.toPx() } * MathRenderer.FONT_SCALE
    val colorArgb = MaterialTheme.colorScheme.onSurface.toArgb()
    BoxWithConstraints(modifier) {
        val maxWidthPx = if (constraints.maxWidth == Constraints.Infinity) 0 else constraints.maxWidth
        val mathContext = remember(textSizePx, colorArgb, maxWidthPx) {
            MathRenderContext(textSizePx = textSizePx, colorArgb = colorArgb, maxWidthPx = maxWidthPx)
        }
        CompositionLocalProvider(
            LocalMathRenderContext provides mathContext,
            LocalMathFailureReporter provides onMathFailure,
        ) {
            // HaliLib 的 RichText 取 LocalTextStyle；正文按 bodyLarge 排版，与纯文本阶段的行高一致。
            ProvideTextStyle(bodyStyle) {
                RichText {
                    blocks.forEach { RenderBlock(it) }
                }
            }
        }
    }
}

@Composable
private fun RichTextScope.RenderBlock(block: MdBlock) {
    when (block) {
        is MdBlock.Paragraph -> RenderedInlineText(block.inlines)
        // Markdown 的 h1–h6 对应 HaliLib 的 0–5 级。
        is MdBlock.Heading -> Heading(level = (block.level - 1).coerceAtLeast(0)) {
            RenderedInlineText(block.inlines)
        }
        // 代码块自带背景、语言角标与复制按钮，不复用 HaliLib 的 CodeBlock（它只收纯文本）。
        // mermaid 围栏改走离屏 WebView 出图；语言名判定与 Web 一致（忽略大小写）。
        is MdBlock.CodeBlock -> if (block.language?.equals("mermaid", ignoreCase = true) == true) {
            MermaidBlockView(code = block.code)
        } else {
            CodeBlockView(code = block.code, language = block.language)
        }
        is MdBlock.Math -> MathBlockView(block)
        is MdBlock.BlockQuote -> BlockQuote {
            block.blocks.forEach { RenderBlock(it) }
        }
        is MdBlock.ListBlock -> FormattedList(
            listType = if (block.ordered) ListType.Ordered else ListType.Unordered,
            items = block.items,
            startIndex = (block.start - 1).coerceAtLeast(0),
        ) { item ->
            item.task?.let { checked ->
                // Web 的任务列表把勾选框画成正文里的字形，这里同样不额外造控件。
                RichTextStringText(richTextString { append(if (checked) "☑  " else "□  ") })
            }
            item.blocks.forEach { RenderBlock(it) }
        }
        is MdBlock.Table -> RenderTable(block)
        MdBlock.ThematicBreak -> HorizontalRule()
        is MdBlock.Literal -> RichTextStringText(richTextString { append(block.text) })
    }
}

@Composable
private fun RichTextScope.RenderedInlineText(inlines: List<MdInline>) {
    RichTextStringText(inlines.toRichTextString())
}

@Composable
private fun RichTextScope.RenderTable(table: MdBlock.Table) {
    Table(
        headerRow = if (table.header.isEmpty()) {
            null
        } else {
            {
                table.header.forEach { inlines ->
                    cell { RenderedInlineText(inlines) }
                }
            }
        },
        bodyRows = {
            table.rows.forEach { cells ->
                row {
                    cells.forEach { inlines ->
                        cell { RenderedInlineText(inlines) }
                    }
                }
            }
        },
    )
}

/**
 * 段落/标题/表格单元格/列表项的行内内容 → `RichTextString`。
 *
 * 公式必须先作为 Composable 渲染成位图（[rememberMathInlineVisual]），再交给**非 Composable**
 * 的 builder 追加——因为 `richTextString {}` 的 builder lambda 不是 Composable 上下文。
 * 做法是先按节点收集一次渲染结果（key 是模型节点本身，相同公式自然复用同一份），
 * 再在构建时按节点查表。
 */
@Composable
private fun List<MdInline>.toRichTextString(): RichTextString {
    val mathVisuals = LinkedHashMap<MdInline.Math, MathInlineVisual>()
    for (node in mathNodesInOrder()) {
        // 相同源码的节点（数据类相等）共用一个 InlineContent，少渲染一份位图。
        if (!mathVisuals.containsKey(node)) {
            mathVisuals[node] = rememberMathInlineVisual(node)
        }
    }
    return richTextString { appendInlines(this@toRichTextString, mathVisuals) }
}

/** 深度优先收集所有数学节点（含粗体/斜体/链接里嵌套的）。 */
private fun List<MdInline>.mathNodesInOrder(): List<MdInline.Math> = buildList {
    fun visit(nodes: List<MdInline>) {
        for (node in nodes) {
            when (node) {
                is MdInline.Math -> add(node)
                is MdInline.Bold -> visit(node.children)
                is MdInline.Italic -> visit(node.children)
                is MdInline.Link -> visit(node.children)
                else -> Unit
            }
        }
    }
    visit(this@mathNodesInOrder)
}

private fun RichTextString.Builder.appendInlines(
    inlines: List<MdInline>,
    mathVisuals: Map<MdInline.Math, MathInlineVisual>,
) {
    inlines.forEach { inline ->
        when (inline) {
            is MdInline.Text -> append(inline.text)
            is MdInline.Bold -> withFormat(RichTextString.Format.Bold) {
                appendInlines(inline.children, mathVisuals)
            }
            is MdInline.Italic -> withFormat(RichTextString.Format.Italic) {
                appendInlines(inline.children, mathVisuals)
            }
            is MdInline.CodeSpan -> withFormat(RichTextString.Format.Code) { append(inline.text) }
            // 链接交给 Compose 的 LinkAnnotation；Compose 默认用系统浏览器/mailto 打开。
            is MdInline.Link -> withFormat(RichTextString.Format.Link(inline.url)) {
                appendInlines(inline.children, mathVisuals)
            }
            is MdInline.Citation -> withFormat(RichTextString.Format.Superscript) {
                append(inline.number.toString())
            }
            is MdInline.Math -> when (val visual = mathVisuals[inline]) {
                is MathInlineVisual.Bitmap -> appendInlineContent(
                    alternateText = inline.tex.ifBlank { inline.source },
                    content = visual.content,
                )
                is MathInlineVisual.Source -> append(visual.text)
                // 理论走不到：同一次组合里收集与查找用的是同一棵树。兜底仍然显示源码而不是空白。
                null -> append(inline.tex.ifBlank { inline.source })
            }
        }
    }
}
