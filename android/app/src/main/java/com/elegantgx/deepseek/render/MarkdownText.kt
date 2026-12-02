package com.elegantgx.deepseek.render

import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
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
 * 传 null（默认）时整条链路与以前完全一致：角标只有 10sp 上标数字，不带任何可点注解。
 * 传了才在每个定稿角标上注入一个**透明**的 `LinkAnnotation.Clickable`（styles = null），
 * 视觉不变、点击落到监听器里的回调；流式档位（[MarkdownBlock]）不传，保持原样。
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
    val citationListener = rememberCitationLinkListener(onCitationClick)
    RichTextBody(blocks, streaming, modifier, maxWidthPx, onMathFailure, citationListener)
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
    /** 注入角标可点注解用的监听器；null 表示这批块保持纯文本角标（流式档也传 null）。 */
    citationListener: LinkInteractionListener?,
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
                blocks.forEach { RenderBlock(it, streaming, citationListener) }
            }
        }
    }
}

@Composable
private fun RichTextScope.RenderBlock(
    block: MdBlock,
    streaming: Boolean,
    citationListener: LinkInteractionListener?,
) {
    when (block) {
        is MdBlock.Paragraph -> RenderedInlineText(block.inlines, streaming, citationListener)
        // Markdown 的 h1–h6 对应 HaliLib 的 0–5 级。
        is MdBlock.Heading -> Heading(level = (block.level - 1).coerceAtLeast(0)) {
            RenderedInlineText(block.inlines, streaming, citationListener)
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
            block.blocks.forEach { RenderBlock(it, streaming, citationListener) }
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
            blocks.forEach { RenderBlock(it, streaming, citationListener) }
        }
        is MdBlock.Table -> RenderTable(block, streaming, citationListener)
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
    citationListener: LinkInteractionListener?,
) {
    RichTextStringText(inlines.toRichTextString(streaming, citationListener))
}

@Composable
private fun RichTextScope.RenderTable(
    table: MdBlock.Table,
    streaming: Boolean,
    citationListener: LinkInteractionListener?,
) {
    Table(
        headerRow = if (table.header.isEmpty()) {
            null
        } else {
            {
                table.header.forEach { inlines ->
                    cell { RenderedInlineText(inlines, streaming, citationListener) }
                }
            }
        },
        bodyRows = {
            table.rows.forEach { cells ->
                row {
                    cells.forEach { inlines ->
                        cell { RenderedInlineText(inlines, streaming, citationListener) }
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
    citationListener: LinkInteractionListener?,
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
    return richTextString {
        appendInlines(this@toRichTextString, mathVisuals, streaming, citationListener)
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
    streaming: Boolean,
    citationListener: LinkInteractionListener?,
) {
    inlines.forEach { inline ->
        when (inline) {
            is MdInline.Text -> append(inline.text)
            is MdInline.Bold -> withFormat(RichTextString.Format.Bold) {
                appendInlines(inline.children, mathVisuals, streaming, citationListener)
            }
            is MdInline.Italic -> withFormat(RichTextString.Format.Italic) {
                appendInlines(inline.children, mathVisuals, streaming, citationListener)
            }
            is MdInline.CodeSpan -> withFormat(RichTextString.Format.Code) { append(inline.text) }
            // 链接交给 Compose 的 LinkAnnotation；Compose 默认用系统浏览器/mailto 打开。
            is MdInline.Link -> withFormat(RichTextString.Format.Link(inline.url)) {
                appendInlines(inline.children, mathVisuals, streaming, citationListener)
            }
            // A′：角标默认仍是 10sp 上标数字；只有调用方给了点击回调时才额外注入注解。
            is MdInline.Citation -> if (citationListener == null) {
                withFormat(RichTextString.Format.Superscript) {
                    append(inline.number.toString())
                }
            } else {
                append(citationBadge(inline.number, citationListener))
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
 * 角标点击监听器：**整篇正文只建一次**，回调用 `State` 取最新的那份。
 *
 * 稳定性是性能前提：`LinkAnnotation.Clickable.equals` 会比较 tag/styles/listener，监听器若每次
 * 重组都新建，新旧注解就不相等；HaliLib 的 `Text` 会认为整段 `AnnotatedString` 变了，
 * 于是整篇正文重新排版（流式定稿后仍有公式/图片高度变化触发的重组）。`remember` 住监听器、
 * 只让 `rememberUpdatedState` 里的回调随组合更新，注解的相等性就只由 tag（与来源编号绑定）决定。
 *
 * 回调为 null 时返回 null，[MdInline.Citation] 走原来的「纯 10sp 上标数字」分支，行为与接
 * A′ 之前完全一致。
 */
@Composable
private fun rememberCitationLinkListener(
    onCitationClick: ((Int) -> Unit)?,
): LinkInteractionListener? {
    val latest = rememberUpdatedState(onCitationClick)
    return remember(onCitationClick == null) {
        if (onCitationClick == null) {
            null
        } else {
            object : LinkInteractionListener {
                // 只有 Clickable 注解会调到这里；角标的 N 存在 tag 里。
                override fun onClick(link: LinkAnnotation) {
                    val tag = (link as? LinkAnnotation.Clickable)?.tag ?: return
                    citationIndexFromTag(tag)?.let { index -> latest.value?.invoke(index) }
                }
            }
        }
    }
}

/**
 * A′ 的角标注入：10sp 上标数字 + 一层**透明**的可点注解。
 *
 * 做法是先把角标包成一个迷你 `RichTextString`（外观仍由 `withFormat(Superscript)` 决定：
 * 10sp 上标数字，与 A′ 之前完全相同），再用 `withAnnotatedString` 在这段数字上 `addLink`，
 * 最后 `append` 回当前 builder。链路成立的原因是：
 * - HaliLib `Builder.append(RichTextString)` 直接调 Compose `AnnotatedString.Builder.append`，
 *   后者会复制 span/paragraph/annotations（含 `LinkAnnotation`，见 Compose `addLink` 把注解
 *   放进 `annotations` 列表）；`formatObjects` 也由 `append` 合并；
 * - HaliLib `RichTextString.toAnnotatedString` 开头同样先 append 原串再上样式，注解一路带到
 *   交给 Compose `Text` 的最终 `AnnotatedString`。
 *
 * **不用 `Format.Link`**：它按链接渲染（链接色/下划线），会改掉角标的视觉；
 * `styles = null` 的 [LinkAnnotation.Clickable] 不带任何样式，命中区就是这 10sp 数字本身。
 */
internal fun citationBadge(
    number: Int,
    listener: LinkInteractionListener,
): RichTextString = richTextString {
    withFormat(RichTextString.Format.Superscript) { append(number.toString()) }
    withAnnotatedString {
        // 命中区就是这段 10sp 数字本身：不扩范围、不加 padding。
        addLink(
            LinkAnnotation.Clickable(
                tag = citationTag(number),
                styles = null,
                linkInteractionListener = listener,
            ),
            0,
            length,
        )
    }
}

/** 角标可点注解的 tag 前缀；tag 只用于点击时还原 N，不参与视觉。 */
internal const val CITATION_TAG_PREFIX = "citation:"

/** `[citation:N]` 角标可点注解的 tag。N 是 1 起的来源编号，与 [MdInline.Citation.number] 同源。 */
internal fun citationTag(index: Int): String = "$CITATION_TAG_PREFIX$index"

/**
 * 从注解 tag 还原来源编号；不是本渲染器造的 tag 时返回 null（以后正文里别的链接不会误触发）。
 * 只认规范形状 `citation:<十进制正整数>`：前导零、负数、带后缀的一律不认。
 */
internal fun citationIndexFromTag(tag: String): Int? {
    if (!tag.startsWith(CITATION_TAG_PREFIX)) return null
    val digits = tag.substring(CITATION_TAG_PREFIX.length)
    if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
    val index = digits.toIntOrNull() ?: return null
    return index.takeIf { it > 0 && it.toString() == digits }
}
