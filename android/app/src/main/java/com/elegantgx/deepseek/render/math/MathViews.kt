package com.elegantgx.deepseek.render.math

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.elegantgx.deepseek.render.MdBlock
import com.elegantgx.deepseek.render.MdInline
import com.halilibo.richtext.ui.string.InlineContent

/**
 * 公式渲染的上下文：由正文入口（`AssistantBody`）量一次列宽、经
 * [com.elegantgx.deepseek.render.MarkdownText] 下传，用 CompositionLocal 传给公式。
 * 三个值都是位图缓存的输入（或超宽判定输入），放一个对象里是为了让 `remember` 的键简单、
 * 且深浅色/字号变化时自动重算。
 *
 * [maxWidthPx] 是气泡里正文的可用宽度（px）；<= 0 或 [Int.MAX_VALUE] 表示未知，不做超宽判定。
 */
internal data class MathRenderContext(
    val textSizePx: Float,
    val colorArgb: Int,
    val maxWidthPx: Int,
)

internal val LocalMathRenderContext = compositionLocalOf<MathRenderContext?> { null }

/**
 * 失败上报钩子（`docs/android-render.md` §6「失败原因用枚举上报」）。聊天界面暂时不传，
 * 留着给诊断/验收用：枚举 + 源码比一句「渲染失败」好定位得多。
 */
internal val LocalMathFailureReporter =
    staticCompositionLocalOf<((MathFailure, String) -> Unit)?> { null }

/** 行内公式在文本流里的两种形态：嵌位图，或降级成源码文字。 */
internal sealed interface MathInlineVisual {
    data class Bitmap(val content: InlineContent) : MathInlineVisual
    data class Source(val text: String) : MathInlineVisual
}

/**
 * 行内公式的垂直对齐方案。
 *
 * Compose 的 `PlaceholderVerticalAlign` 只有七种对齐方式，其中 [PlaceholderVerticalAlign.AboveBaseline]
 * 的语义是「占位盒的**底边**贴文字基线」（见 Compose 源码 `Placeholder.kt` 与
 * `AndroidParagraph.placeholderRects`：`left/top = getLineBaseline(line) - heightPx`）。
 * 公式位图的底边不是基线——基线以下还有下标、分母这些「深度」。所以：
 *
 * - 只用「基线以上」的高度作占位盒高度，位图从盒顶往下画，深度部分会画到盒子外面。
 *   这样位图里的基线正好落在文字基线上（`top + aboveBaseline = 基线`），基线对齐是**精确的**。
 *   Compose 的行内内容是用 `Placeable.place()` 摆的、不裁剪超出布局的绘制，`BasicText` 的
 *   clip 只包住文字绘制本身（见 foundation `TextAnnotatedStringNode.draw`），所以这是可靠的。
 *   代价：行高只算了基线以上的部分，深公式的深度会落到行框下方；正文行高 24sp 有富余，
 *   通常被行距吃掉，极端深的分式可能压到下一行一点点。
 * - 如果真机验收发现深度被裁掉或压行，把这里改成 false 退回保守方案：占位盒用整张位图高度，
 *   公式会整体抬高一个深度（基线对不齐，但不会越界）。两种方案只差这一个常量和下面的盒子高度。
 */
private const val INLINE_RESERVE_ONLY_ABOVE_BASELINE = true

/** 空公式/失败时的降级文本：tex 为空就用含定界符的原文，保证永远有东西可显示（docs §6）。 */
private fun fallbackText(tex: String, source: String): String = if (tex.isBlank()) source else tex

/**
 * 渲染一个行内公式（带缓存与失败上报），供 [com.elegantgx.deepseek.render.MarkdownText] 在
 * 构建 `RichTextString` 前调用。必须是 Composable：位图要在组合期拿到尺寸，
 * HaliLib 的 `InlineContent.initialSize` 才不会先闪一下 0 宽。
 */
@Composable
internal fun rememberMathInlineVisual(math: MdInline.Math): MathInlineVisual {
    val context = LocalMathRenderContext.current
        ?: return MathInlineVisual.Source(fallbackText(math.tex, math.source))
    val outcome = remember(math.tex, context.textSizePx, context.colorArgb) {
        MathRenderer.render(
            tex = math.tex,
            textSizePx = context.textSizePx,
            colorArgb = context.colorArgb,
            display = false,
        )
    }
    val failure = when (outcome) {
        is MathRenderOutcome.Failed -> outcome.failure
        is MathRenderOutcome.Rendered ->
            MathFailureClassifier.forWidth(outcome.image.widthPx, context.maxWidthPx)
    }
    if (failure != null) {
        ReportMathFailure(failure, math.tex)
        // 行内失败只显示源码文字、不插提示行：一句话中间塞「公式渲染失败」比源码本身更吵，
        // Web 端（KaTeX 回退）也只显示源码。块级的提示见 [MathBlockView]。
        return MathInlineVisual.Source(fallbackText(math.tex, math.source))
    }
    val image = (outcome as MathRenderOutcome.Rendered).image
    return MathInlineVisual.Bitmap(remember(outcome) { mathInlineContent(image, math.tex) })
}

/**
 * 块级公式：居中的位图。**宽度超过当前列时可横向滚动**（不换行、不缩字，照 KaTeX display 的行为），
 * 只有空公式/解析失败/位图超过渲染器单边上限这类真失败才降级成「源码 + 一行轻提示」。
 *
 * 放在 HaliLib 的 `RichText` 内容流里，宽度来自当前列（列表/引用里的缩进已经算进去了），
 * 所以滚动判定用的是真实可用宽度而不是整屏宽度。横向滚动只吃横向手势，纵向拖动照常交给
 * 外面的 LazyColumn，不会抢滚动。
 */
@Composable
internal fun MathBlockView(math: MdBlock.Math) {
    val context = LocalMathRenderContext.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (context == null) {
            MathSourceFallback(fallbackText(math.tex, math.source), MathFailure.RENDERER_UNAVAILABLE)
            return@BoxWithConstraints
        }
        val outcome = remember(math.tex, context.textSizePx, context.colorArgb) {
            MathRenderer.render(
                tex = math.tex,
                textSizePx = context.textSizePx,
                colorArgb = context.colorArgb,
                display = true,
            )
        }
        val failure = (outcome as? MathRenderOutcome.Failed)?.failure
        if (failure != null) {
            ReportMathFailure(failure, math.tex)
            MathSourceFallback(fallbackText(math.tex, math.source), failure)
            return@BoxWithConstraints
        }
        val image = (outcome as MathRenderOutcome.Rendered).image
        // 有界宽度才谈得上「放不下」；无界（Infinity）时按放得下处理，避免把溢出当滚动。
        val overflow = constraints.hasBoundedWidth && image.widthPx > constraints.maxWidth
        if (overflow) {
            val scrollState = rememberScrollState()
            // 换一条公式（重新生成/分支切换）时回到最左，不继承上一条的滚动位置。
            LaunchedEffect(math.tex) { scrollState.scrollTo(0) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
                contentAlignment = Alignment.CenterStart,
            ) {
                MathBitmapImage(image, math.tex)
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                MathBitmapImage(image, math.tex)
            }
        }
    }
}

@Composable
private fun MathBitmapImage(image: MathImage, tex: String) {
    Image(
        bitmap = image.bitmap,
        contentDescription = tex,
        contentScale = ContentScale.None,
        filterQuality = FilterQuality.None,
    )
}

/**
 * 行内位图的 Compose 载体。
 *
 * 位图尺寸是 px，占位盒也要 px：`initialSize` 用 px，布局时再用 density 转 dp 喂给 `requiredSize`，
 * 这样不同密度下都是 1:1 物理像素绘制（`FilterQuality.None` 避免缩放把数学字体糊掉）。
 */
private fun mathInlineContent(image: MathImage, alternateText: String): InlineContent {
    val boxHeightPx = if (INLINE_RESERVE_ONLY_ABOVE_BASELINE) image.aboveBaselinePx else image.heightPx
    return InlineContent(
        initialSize = { IntSize(image.widthPx, boxHeightPx) },
        // 语义见 INLINE_RESERVE_ONLY_ABOVE_BASELINE 的说明：底边贴基线，盒子只报基线以上的高度。
        placeholderVerticalAlign = PlaceholderVerticalAlign.AboveBaseline,
    ) { text ->
        val density: Density = this
        val width = with(density) { image.widthPx.toDp() }
        val boxHeight = with(density) { boxHeightPx.toDp() }
        val drawHeight = with(density) { image.heightPx.toDp() }
        Box(modifier = Modifier.requiredSize(width, boxHeight)) {
            Image(
                bitmap = image.bitmap,
                // 无障碍把 TeX 源码读出来（公式位图本身不可选、不可朗读）。
                contentDescription = text.ifEmpty { alternateText },
                modifier = Modifier.requiredSize(width, drawHeight),
                contentScale = ContentScale.None,
                filterQuality = FilterQuality.None,
            )
        }
    }
}

/**
 * 失败时显示「源码 + 一行轻提示」。等宽字体让 TeX 源码的括号/反斜杠可读；
 * 提示用 labelSmall + onSurfaceVariant，只起标注作用，不抢正文注意力。
 */
@Composable
private fun MathSourceFallback(text: String, failure: MathFailure) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(failure.hintRes()),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 组合期把失败枚举交给上报钩子（写到 state/日志由调用方决定，这里不做 I/O）。 */
@Composable
private fun ReportMathFailure(failure: MathFailure, tex: String) {
    val reporter = LocalMathFailureReporter.current ?: return
    LaunchedEffect(failure, tex) { reporter(failure, tex) }
}
