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
 * 公式渲染上下文：由正文入口量一次列宽后经 [com.elegantgx.deepseek.render.MarkdownText] 下传。
 * 三个值都是位图缓存的输入，放一个对象里让 `remember` 的键简单。[maxWidthPx] <= 0 表示宽度未知。
 */
internal data class MathRenderContext(
    val textSizePx: Float,
    val colorArgb: Int,
    val maxWidthPx: Int,
)

internal val LocalMathRenderContext = compositionLocalOf<MathRenderContext?> { null }

/** 行内公式在文本流里的两种形态：嵌位图，或降级成源码文字。 */
internal sealed interface MathInlineVisual {
    data class Bitmap(val content: InlineContent) : MathInlineVisual
    data class Source(val text: String) : MathInlineVisual
}

/**
 * 行内公式对齐：占位盒只留基线以上的高度、位图从盒顶往下画，深度部分画到盒外——这样位图基线
 * 精确落在文字基线上（Compose 行内内容的绘制不裁剪）。代价是极深分式可能压到下一行一点点。
 * 真机验收若发现深度被裁或压行，把这里改成 false，退回「占位盒用整张位图高度」的保守方案。
 */
private const val INLINE_RESERVE_ONLY_ABOVE_BASELINE = true

/** 空公式/失败时的降级文本：tex 为空就用含定界符的原文，保证永远有东西可显示（docs §6）。 */
private fun fallbackText(tex: String, source: String): String = if (tex.isBlank()) source else tex

/** 渲染行内公式（带缓存）；必须在组合期拿到位图尺寸，HaliLib 的 initialSize 才不会先闪 0 宽。 */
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
        // 行内失败只显示源码（Web 的 KaTeX 回退也如此），一句话中间插提示比源码更吵。
        return MathInlineVisual.Source(fallbackText(math.tex, math.source))
    }
    val image = (outcome as MathRenderOutcome.Rendered).image
    return MathInlineVisual.Bitmap(remember(outcome) { mathInlineContent(image, math.tex) })
}

/**
 * 块级公式：居中位图，宽度超过当前列时横向滚动（不换行、不缩字，照 KaTeX display）；
 * 只有空公式/解析失败/超上限这类真失败才降级为「源码 + 一行轻提示」。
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

/** 行内位图载体：尺寸用 px，布局时再按 density 转 dp，保证 1:1 物理像素绘制。 */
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

/** 失败时显示「源码 + 一行轻提示」；提示只起标注作用，不抢正文注意力。 */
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
