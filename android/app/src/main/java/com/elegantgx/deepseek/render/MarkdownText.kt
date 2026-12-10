package com.elegantgx.deepseek.render

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elegantgx.deepseek.render.math.LocalMathRenderContext
import com.elegantgx.deepseek.render.math.MathBlockView
import com.elegantgx.deepseek.render.math.MathInlineVisual
import com.elegantgx.deepseek.render.math.MathRenderContext
import com.elegantgx.deepseek.render.math.MathRenderer
import com.elegantgx.deepseek.render.math.rememberMathInlineVisual
import com.elegantgx.deepseek.render.mermaid.MermaidBlockView
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import com.halilibo.richtext.ui.BlockQuote
import com.halilibo.richtext.ui.FormattedList
import com.halilibo.richtext.ui.Heading
import com.halilibo.richtext.ui.HorizontalRule
import com.halilibo.richtext.ui.ListType
import com.halilibo.richtext.ui.RichTextScope
import com.halilibo.richtext.ui.RichTextStyle
import com.halilibo.richtext.ui.Table
import com.halilibo.richtext.ui.material3.RichText
import com.halilibo.richtext.ui.string.InlineContent
import com.halilibo.richtext.ui.string.RichTextString
import com.halilibo.richtext.ui.string.Text as RichTextStringText
import com.halilibo.richtext.ui.string.richTextString
import com.halilibo.richtext.ui.string.withFormat

/** HaliLib 的标题样式没有 lineHeight，会沿用正文行高导致换行叠行；这里按级别补行高并写死字号。 */
internal val HeadingStyle: (Int, TextStyle) -> TextStyle = { level, base ->
    val (size, line) = when (level) {
        0 -> 34.sp to 44.sp
        1 -> 24.sp to 32.sp
        2 -> 21.sp to 29.sp
        3 -> 19.sp to 27.sp
        4 -> 17.sp to 25.sp
        else -> 15.sp to 23.sp
    }
    base.copy(fontSize = size, lineHeight = line, fontWeight = FontWeight.Bold)
}

/**
 * 正文 Markdown 的渲染入口：只用 HaliLib 的排版原语，AST 遍历与块分派见 [MarkdownParser]。
 *
 * [maxWidthPx] 是气泡正文列宽度（px），只用于公式超宽判定，<=0 表示未知；由调用方量一次传入，
 * 不在这里套 `BoxWithConstraints`（子组合晚一帧更新，流式会闪）。[streaming] 为流式档位：
 * 结构照排，但代码块不高亮、公式只显源码、Mermaid 按代码块显示，定稿后再完整渲染一次。
 * [onCitationClick] 传了才把定稿角标画成可点徽标，否则仍是纯上标数字。
 */
@Composable
fun MarkdownText(
    markdown: String,
    sources: List<CitationSource> = emptyList(),
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    maxWidthPx: Int = 0,
    onCitationClick: ((Int) -> Unit)? = null,
) {
    // 解析与流式档位无关：同一份文本只解析一次，定稿时只是换渲染分支，不重新解析。
    val blocks = remember(markdown, sources) {
        if (markdown.isBlank()) emptyList() else MarkdownParser.parse(markdown, sources)
    }
    if (blocks.isEmpty()) {
        return
    }
    RichTextBody(blocks, streaming, modifier, maxWidthPx, onCitationClick)
}

/** 渲染一个已解析好的块；流式按块拆开时，没变的块能被 Compose 跳过，变了的只重排自己。 */
@Composable
fun MarkdownBlock(
    block: MdBlock,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    maxWidthPx: Int = 0,
) {
    RichTextBody(listOf(block), streaming, modifier, maxWidthPx, null)
}

@Composable
private fun RichTextBody(
    blocks: List<MdBlock>,
    streaming: Boolean,
    modifier: Modifier,
    maxWidthPx: Int,
    /** 角标点击回调；null 时角标退回纯上标数字（流式档也传 null）。 */
    onCitationClick: ((Int) -> Unit)?,
) {
    val bodyStyle = DsType.body
    val density = LocalDensity.current
    // 公式字号跟正文走（含服务端字号偏好带来的 fontScale），再乘观感系数 FONT_SCALE。
    val textSizePx = with(density) { bodyStyle.fontSize.toPx() } * MathRenderer.FONT_SCALE
    val colorArgb = dsColors.text.toArgb()
    // 标题行高必须自己给：HaliLib 默认沿用正文 24sp，h1 换行会叠行。
    val richTextStyle = remember { RichTextStyle.Default.copy(headingStyle = HeadingStyle) }
    val mathContext = remember(textSizePx, colorArgb, maxWidthPx) {
        MathRenderContext(textSizePx = textSizePx, colorArgb = colorArgb, maxWidthPx = maxWidthPx)
    }
    CompositionLocalProvider(LocalMathRenderContext provides mathContext) {
        // HaliLib 的 RichText 取 LocalTextStyle；正文按 bodyLarge 排版，与纯文本阶段的行高一致。
        ProvideTextStyle(bodyStyle) {
            RichText(modifier = modifier, style = richTextStyle) {
                blocks.forEach { RenderBlock(it, streaming, onCitationClick) }
            }
        }
    }
}

@Composable
private fun RichTextScope.RenderBlock(
    block: MdBlock,
    streaming: Boolean,
    onCitationClick: ((Int) -> Unit)?,
) {
    when (block) {
        is MdBlock.Paragraph -> RenderedInlineText(block.inlines, streaming, onCitationClick)
        // Markdown 的 h1–h6 对应 HaliLib 的 0–5 级。
        is MdBlock.Heading -> Heading(level = (block.level - 1).coerceAtLeast(0)) {
            RenderedInlineText(block.inlines, streaming, onCitationClick)
        }
        // 代码块用自己的外壳（背景/角标/复制）；mermaid 围栏出图，流式与失败都退回代码块。
        is MdBlock.CodeBlock -> {
            // 无语言围栏/缩进代码块靠首行关键字兜底识别，否则永远不出图。
            val mermaid = block.language?.equals("mermaid", ignoreCase = true) == true ||
                (block.language == null && looksLikeMermaid(block.code))
            when {
                streaming -> CodeBlockView(
                    code = block.code,
                    language = block.language,
                    highlight = false,
                )
                mermaid -> MermaidBlockView(code = block.code)
                else -> CodeBlockView(code = block.code, language = block.language)
            }
        }
        is MdBlock.Math -> if (streaming) {
            // 半截 tex 排版没有意义，还会给每个中间态生成一张位图；先让人看清源码。
            RichTextStringText(richTextString { append(block.source) })
        } else {
            MathBlockView(block)
        }
        is MdBlock.BlockQuote -> BlockQuote {
            block.blocks.forEach { RenderBlock(it, streaming, onCitationClick) }
        }
        is MdBlock.ListBlock -> FormattedList(
            listType = if (block.ordered) ListType.Ordered else ListType.Unordered,
            items = block.items,
            startIndex = (block.start - 1).coerceAtLeast(0),
        ) { item ->
            // 勾选框必须接在第一段行内内容里，否则会被 FormattedList 当成另一个块而分行。
            val marker = item.task?.let { checked -> if (checked) "☑  " else "□  " }
            val blocks = if (marker == null) item.blocks else item.withTaskMarker(marker)
            blocks.forEach { RenderBlock(it, streaming, onCitationClick) }
        }
        is MdBlock.Table -> RenderTable(block, streaming, onCitationClick)
        MdBlock.ThematicBreak -> HorizontalRule()
        is MdBlock.Literal -> RichTextStringText(richTextString { append(block.text) })
    }
}

/** 把任务列表勾选框接进第一段；没有段落时才单独补一段，不能让勾选状态丢掉。 */
internal fun MdBlock.ListItem.withTaskMarker(marker: String): List<MdBlock> {
    val firstParagraph = blocks.indexOfFirst { it is MdBlock.Paragraph }
    if (firstParagraph < 0) {
        return listOf(MdBlock.Paragraph(listOf(MdInline.Text(marker)))) + blocks
    }
    val paragraph = blocks[firstParagraph] as MdBlock.Paragraph
    return blocks.toMutableList().apply {
        this[firstParagraph] = paragraph.copy(
            inlines = listOf(MdInline.Text(marker)) + paragraph.inlines,
        )
    }
}

@Composable
private fun RichTextScope.RenderedInlineText(
    inlines: List<MdInline>,
    streaming: Boolean,
    onCitationClick: ((Int) -> Unit)?,
) {
    RichTextStringText(inlines.toRichTextString(streaming, onCitationClick))
}

@Composable
private fun RichTextScope.RenderTable(
    table: MdBlock.Table,
    streaming: Boolean,
    onCitationClick: ((Int) -> Unit)?,
) {
    Table(
        headerRow = if (table.header.isEmpty()) {
            null
        } else {
            {
                table.header.forEach { inlines ->
                    cell { RenderedInlineText(inlines, streaming, onCitationClick) }
                }
            }
        },
        bodyRows = {
            table.rows.forEach { cells ->
                row {
                    cells.forEach { inlines ->
                        cell { RenderedInlineText(inlines, streaming, onCitationClick) }
                    }
                }
            }
        },
    )
}

/**
 * 行内内容 → `RichTextString`：公式/角标要先按节点在组合期备好 InlineContent，再交给
 * 非 Composable 的 builder 查表（`richTextString {}` 的 lambda 不是组合上下文）。
 */
@Composable
private fun List<MdInline>.toRichTextString(
    streaming: Boolean,
    onCitationClick: ((Int) -> Unit)?,
): RichTextString {
    val mathVisuals = LinkedHashMap<MdInline.Math, MathInlineVisual>()
    // 流式中不渲染公式位图：半截 tex 每个 tick 都会产生新缓存键，而且排版结果马上作废。
    if (!streaming) {
        for (node in mathNodesInOrder()) {
            // 相同源码的节点（数据类相等）共用一个 InlineContent，少渲染一份位图。
            if (!mathVisuals.containsKey(node)) {
                mathVisuals[node] = rememberMathInlineVisual(node)
            }
        }
    }
    // 角标同理：同一编号可能出现多次，按编号去重只建一份。
    val citationBadges = LinkedHashMap<Int, InlineContent>()
    if (!streaming && onCitationClick != null) {
        for (number in citationNumbersInOrder()) {
            if (!citationBadges.containsKey(number)) {
                citationBadges[number] = rememberCitationInlineContent(number, onCitationClick)
            }
        }
    }
    return richTextString {
        appendInlines(this@toRichTextString, mathVisuals, citationBadges, streaming)
    }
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
    citationBadges: Map<Int, InlineContent>,
    streaming: Boolean,
) {
    inlines.forEach { inline ->
        when (inline) {
            is MdInline.Text -> append(inline.text)
            is MdInline.Bold -> withFormat(RichTextString.Format.Bold) {
                appendInlines(inline.children, mathVisuals, citationBadges, streaming)
            }
            is MdInline.Italic -> withFormat(RichTextString.Format.Italic) {
                appendInlines(inline.children, mathVisuals, citationBadges, streaming)
            }
            is MdInline.CodeSpan -> withFormat(RichTextString.Format.Code) { append(inline.text) }
            // 链接交给 Compose 的 LinkAnnotation；Compose 默认用系统浏览器/mailto 打开。
            is MdInline.Link -> withFormat(RichTextString.Format.Link(inline.url)) {
                appendInlines(inline.children, mathVisuals, citationBadges, streaming)
            }
            // 引用角标：定稿且给了点击回调时画稿子的灰色圆角徽标（整块可点）；否则退回纯上标数字。
            is MdInline.Citation -> {
                val badge = citationBadges[inline.number]
                if (badge == null) {
                    withFormat(RichTextString.Format.Superscript) {
                        append(inline.number.toString())
                    }
                } else {
                    appendInlineContent(inline.number.toString(), badge)
                }
            }
            is MdInline.Math -> if (streaming) {
                // 流式中只显示源码（含定界符），定稿后换成位图。
                append(inline.source)
            } else {
                when (val visual = mathVisuals[inline]) {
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
}

/** 深度优先收集角标编号（含嵌套），按出现顺序、允许重复。 */
internal fun List<MdInline>.citationNumbersInOrder(): List<Int> = buildList {
    fun visit(nodes: List<MdInline>) {
        for (node in nodes) {
            when (node) {
                is MdInline.Citation -> add(node.number)
                is MdInline.Bold -> visit(node.children)
                is MdInline.Italic -> visit(node.children)
                is MdInline.Link -> visit(node.children)
                else -> Unit
            }
        }
    }
    visit(this@citationNumbersInOrder)
}

/**
 * 引用角标徽标。用 InlineContent 而不是 SpanStyle：圆角、内边距、整块命中区只能由 Composable 做。
 * 占位盒底边贴基线、盒高比徽标多 [DsDimens.citeBadgeRaise]，徽标就抬到基线上方。
 */
@Composable
private fun rememberCitationInlineContent(
    number: Int,
    onCitationClick: (Int) -> Unit,
): InlineContent {
    val text = number.toString()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val textLayout = remember(measurer, text) {
        measurer.measure(AnnotatedString(text), style = DsType.cite)
    }
    val minWidthPx = with(density) { DsDimens.citeBadgeMinWidth.roundToPx() }
    val padPx = with(density) { DsDimens.citeBadgePadH.roundToPx() }
    val marginPx = with(density) { DsDimens.citeBadgeMargin.roundToPx() }
    val badgeHeightTokenPx = with(density) { DsDimens.citeBadgeHeight.roundToPx() }
    val raisePx = with(density) { DsDimens.citeBadgeRaise.roundToPx() }
    val textPadPx = with(density) { 3.dp.roundToPx() }
    val badgeWidthPx = citationBadgeWidthPx(textLayout.size.width, minWidthPx, padPx)
    // 默认字号下就是 15dp；把字号偏好开得很大时让高度跟着文字长，避免数字被裁。
    val badgeHeightPx = maxOf(badgeHeightTokenPx, textLayout.size.height + textPadPx)
    // 占位盒比徽标宽出左右各 2dp（稿子 .cite 的 margin），徽标在盒子里居中。
    val boxWidthPx = badgeWidthPx + marginPx * 2
    val boxHeightPx = badgeHeightPx + raisePx
    return InlineContent(
        initialSize = { IntSize(boxWidthPx, boxHeightPx) },
        placeholderVerticalAlign = PlaceholderVerticalAlign.AboveBaseline,
    ) {
        val boxWidth = with(this) { boxWidthPx.toDp() }
        val boxHeight = with(this) { boxHeightPx.toDp() }
        val badgeWidth = with(this) { badgeWidthPx.toDp() }
        val badgeHeight = with(this) { badgeHeightPx.toDp() }
        Box(
            modifier = Modifier.size(boxWidth, boxHeight),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .size(badgeWidth, badgeHeight)
                    .clip(DsShapes.cite)
                    .background(dsColors.fill3)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onCitationClick(number) },
                contentAlignment = Alignment.Center,
            ) {
                DsText(
                    text = text,
                    style = DsType.cite,
                    color = dsColors.text3,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 徽标宽度：数字自身宽度 + 左右内边距，且不小于稿子的 min-width（15dp）。纯函数，有单测。 */
internal fun citationBadgeWidthPx(textWidthPx: Int, minWidthPx: Int, padPx: Int): Int =
    maxOf(minWidthPx, textWidthPx + padPx * 2)
