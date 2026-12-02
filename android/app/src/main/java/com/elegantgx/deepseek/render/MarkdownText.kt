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
import com.elegantgx.deepseek.render.math.LocalMathFailureReporter
import com.elegantgx.deepseek.render.math.LocalMathRenderContext
import com.elegantgx.deepseek.render.math.MathBlockView
import com.elegantgx.deepseek.render.math.MathFailure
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

/**
 * HaliLib 的默认标题样式：HaliLib 只给 fontSize/fontWeight，没有 lineHeight。
 * 它会和当前正文样式合并，正文的 24sp 行高留下，标题换行后行与行会叠在一起。
 * 这里按 HaliLib 的级别字号补一对合适的行高；字号也跟着写死，避免依赖库的默认表。
 */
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
 * 组合期算出 [MathRenderContext]（字号/主题色/调用方给的列宽）并通过 CompositionLocal 下传，
 * 块与行内的公式渲染、以及「太宽」判定都用它。`maxWidthPx` 是**气泡正文列**的宽度（px），
 * 由调用方量一次传进来；列表/引用内部的缩进不会从里层再扣一次，超宽判定按整列算，偏保守。
 *
 * [streaming] 是流式排版档位：结构（段落/标题/列表/引用/表格）照常排，**代码块不高亮、
 * 公式只显示源码、Mermaid 按代码块显示**。这三样每 250ms 全量重做一次代价太高
 * （Prism4j 重新分词、JLaTeXMath 重新出位图、离屏 WebView 重新出图），而且半截公式/半截图
 * 每次都会生成新的缓存键。定稿后由调用方把这一档关掉，再完整渲染一次。
 *
 * [maxWidthPx] 是正文列的可用宽度，只用于公式超宽判定；<= 0 表示未知。由调用方量一次传进来，
 * **不再在这里套 `BoxWithConstraints`**：它是子组合布局，内容在测量阶段才组合，更新会晚一帧
 * （2026-12-01 真机：流式每拍会把上一拍的 layout 先画出来，表现为正文从第一句重排闪一下）。
 * 宽度不属于「每次文本变化都要重新计算」的东西，放在调用方量一次即可。
 *
 * [onCitationClick] 是可选的角标点击回调，参数是 `[citation:N]` 里的 N（1 起的来源编号）。
 * 传了才把定稿角标画成稿子 `.cite` 的灰色圆角徽标（`InlineContent`，整块可点）；传 null
 * （流式档位 [MarkdownBlock]、或没有来源表的调用方）时仍是纯 10sp 上标数字。
 */
@Composable
fun MarkdownText(
    markdown: String,
    sources: List<CitationSource> = emptyList(),
    modifier: Modifier = Modifier,
    onMathFailure: ((MathFailure, String) -> Unit)? = null,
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
    RichTextBody(blocks, streaming, modifier, maxWidthPx, onMathFailure, onCitationClick)
}

/**
 * 渲染**一个**已经解析好的块（流式正文按块拆开渲染时用）。
 *
 * 和 [MarkdownText] 的区别只是不在这里解析 markdown：调用方已经拿到 `MdBlock`。
 * 把它单独拆出来是因为真机录屏里「整段一个 RichText」在流式拍点上会丢掉前面的块；
 * 每块一个 `RichText` 后，没变的块可以被 Compose 跳过，变了的块也只重排自己。
 */
@Composable
fun MarkdownBlock(
    block: MdBlock,
    modifier: Modifier = Modifier,
    onMathFailure: ((MathFailure, String) -> Unit)? = null,
    streaming: Boolean = false,
    maxWidthPx: Int = 0,
) {
    RichTextBody(listOf(block), streaming, modifier, maxWidthPx, onMathFailure, null)
}

@Composable
private fun RichTextBody(
    blocks: List<MdBlock>,
    streaming: Boolean,
    modifier: Modifier,
    maxWidthPx: Int,
    onMathFailure: ((MathFailure, String) -> Unit)?,
    /** 角标点击回调；null 时角标退回纯上标数字（流式档也传 null）。 */
    onCitationClick: ((Int) -> Unit)?,
) {
    val bodyStyle = DsType.body
    val density = LocalDensity.current
    // 公式字号跟着正文字号走（含服务端字号偏好乘进 LocalDensity 的 fontScale，sp→px 时会带上），
    // 再乘一个观感系数，见 MathRenderer.FONT_SCALE。
    val textSizePx = with(density) { bodyStyle.fontSize.toPx() } * MathRenderer.FONT_SCALE
    val colorArgb = dsColors.text.toArgb()
    // 标题行高必须自己给：HaliLib 默认只设字号/字重，lineHeight 会沿用正文的 24sp，
    // 36sp 的 h1 一旦换行，两行就会叠在一起（2026-12-01 真机截图定位）。
    val richTextStyle = remember { RichTextStyle.Default.copy(headingStyle = HeadingStyle) }
    val mathContext = remember(textSizePx, colorArgb, maxWidthPx) {
        MathRenderContext(textSizePx = textSizePx, colorArgb = colorArgb, maxWidthPx = maxWidthPx)
    }
    CompositionLocalProvider(
        LocalMathRenderContext provides mathContext,
        LocalMathFailureReporter provides onMathFailure,
    ) {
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
        // 代码块自带背景、语言角标与复制按钮，不复用 HaliLib 的 CodeBlock（它只收纯文本）。
        // mermaid 围栏改走离屏 WebView 出图；语言名判定与 Web 一致（忽略大小写）。
        // 流式档位三样都退化为普通代码块/源码，定稿再走完整管线。
        is MdBlock.CodeBlock -> {
            // 围栏没写语言、或被列表/引用缩进成 IndentedCodeBlock 时，靠首行关键字兜底；
            // 否则用户看到的是永远不出图的代码块（2026-12-01 真机反馈）。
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
            // Web 的任务列表把勾选框画成正文里的字形。它必须**接在第一段的行内内容里**：
            // 单独发一个 RichTextStringText 会被 FormattedList 当成另一个块，勾选框和正文
            // 就会分成两行（2026-12-01 真机反馈）。
            val marker = item.task?.let { checked -> if (checked) "☑  " else "□  " }
            val blocks = if (marker == null) item.blocks else item.withTaskMarker(marker)
            blocks.forEach { RenderBlock(it, streaming, onCitationClick) }
        }
        is MdBlock.Table -> RenderTable(block, streaming, onCitationClick)
        MdBlock.ThematicBreak -> HorizontalRule()
        is MdBlock.Literal -> RichTextStringText(richTextString { append(block.text) })
    }
}

/**
 * 把任务列表的勾选框接进第一段，而不是作为独立的文本块。
 *
 * 任务项通常只有一个段落；没有段落（极少见，比如第一块就是代码块）时才单独补一个
 * 只含勾选框的段落——宁可多一行，也不能把勾选状态丢掉。
 */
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
 * 段落/标题/表格单元格/列表项的行内内容 → `RichTextString`。
 *
 * 公式必须先作为 Composable 渲染成位图（[rememberMathInlineVisual]），再交给**非 Composable**
 * 的 builder 追加——因为 `richTextString {}` 的 builder lambda 不是 Composable 上下文。
 * 做法是先按节点收集一次渲染结果（key 是模型节点本身，相同公式自然复用同一份），
 * 再在构建时按节点查表。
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
    // 引用角标和公式一样要在组合期先备好 InlineContent，再交给非 Composable 的 builder。
    // 同一个编号在一段正文里可能出现多次，按编号去重，只建一份徽标。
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

/**
 * 深度优先收集所有引用角标编号（含粗体/斜体/链接里嵌套的），按出现顺序、允许重复。
 * 组合期先用它把要画的徽标备好，非 Composable 的 builder 只按编号查表。
 */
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
 * 正文引用角标：稿子 `.cite` 的灰色圆角徽标（15dp 高、4 圆角、fill3 底、10sp 等宽数字）。
 *
 * 为什么用 `InlineContent` 而不是 `SpanStyle`：SpanStyle 的 background 只能画矩形，
 * 圆角、内边距、整块命中区都做不到。行内内容是一块真正的 Composable，可以自己裁圆角、
 * 自己接点击（命中区从原来的「10sp 数字」扩到整块徽标，更好点）。
 *
 * 抬到基线上方用「`AboveBaseline` + 占位盒比徽标高 [DsDimens.citeBadgeRaise]」实现：
 * 占位盒底边贴基线、徽标画在盒子顶部，于是徽标底边正好在基线之上 5dp（稿子的
 * `vertical-align: 5px`）。文字宽度先量一次再算徽标宽度，两位数/三位数不会被裁。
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
