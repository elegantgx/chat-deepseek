package com.elegantgx.deepseek.render.mermaid

import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 显示尺寸 → canvas 像素的全部换算。
 *
 * 这些是纯函数，单测钉住四条边界：小图不拉伸、大图不出界、超高图整体缩放、非法输入返回 null
 * 让调用方降级（宁可不画，也不能拿错误尺寸把图拉花）。WebView/Compose 只消费结果。
 *
 * 为什么这里要乘 density：SVG 的 viewBox 单位是 CSS px，Web 端按 `max-width: 100%` 显示；
 * 手机上显示同样的 CSS 宽度要的是 `CSS px × density` 个物理像素，这样文字才清晰。
 */
internal object MermaidSizing {
    data class CanvasSize(val widthPx: Int, val heightPx: Int)

    // 占位高度照 Web 的 `.md-mermaid-status` min-height 160px 起算，按源码行数粗估，
    // 再夹在上下限里：占位太小图到了会整段跳，太大又会留一大块空白。
    private const val PLACEHOLDER_MIN_DP = 160f
    private const val PLACEHOLDER_MAX_DP = 420f
    private const val PLACEHOLDER_PER_LINE_DP = 24f
    private const val PLACEHOLDER_BASE_LINES = 3

    /** 可用宽度（dp）→ 物理像素，单边不超过 [MermaidInfo.MAX_DIMENSION_PX]。 */
    fun displayWidthPx(widthDp: Float, density: Float): Int {
        if (!widthDp.isFinite() || widthDp <= 0f) return 1
        if (!density.isFinite() || density <= 0f) return 1
        return (widthDp * density).roundToInt().coerceIn(1, MermaidInfo.MAX_DIMENSION_PX)
    }

    /**
     * 结合 SVG 内容尺寸算 canvas 像素。
     *
     * - 小图按自身尺寸画（等价于 Web 的 `max-width` 不放大）：108 CSS px 的图不会撑满 360dp 宽，
     *   否则文字被放大成糊图，也和 Web 的观感不一致；
     * - 大图缩到可用宽度；
     * - 两条硬上限：单边 4000px、总面积 [maxPixelArea]（防止 4000×4000 的 64MB 位图）。
     */
    fun canvasSize(
        availableWidthPx: Int,
        density: Float,
        svgWidth: Float,
        svgHeight: Float,
        maxDimensionPx: Int = MermaidInfo.MAX_DIMENSION_PX,
        maxPixelArea: Int = MermaidInfo.MAX_PIXEL_AREA,
    ): CanvasSize? {
        if (availableWidthPx <= 0) return null
        if (!density.isFinite() || density <= 0f) return null
        if (!svgWidth.isFinite() || !svgHeight.isFinite() || svgWidth <= 0f || svgHeight <= 0f) return null

        val intrinsicWidthPx = (svgWidth * density).roundToInt().coerceAtLeast(1)
        val baseWidth = min(availableWidthPx, intrinsicWidthPx).coerceIn(1, maxDimensionPx)
        val baseHeight = (baseWidth * (svgHeight / svgWidth)).roundToInt().coerceAtLeast(1)

        // 高度超限时按比例整体缩小，而不是只压高度把图压扁。
        var scale = 1.0
        if (baseHeight > maxDimensionPx) scale = maxDimensionPx.toDouble() / baseHeight
        val area = baseWidth.toDouble() * baseHeight * scale * scale
        if (area > maxPixelArea) scale = min(scale, sqrt(maxPixelArea / area))
        if (scale >= 1.0) return CanvasSize(baseWidth, baseHeight)

        val width = (baseWidth * scale).roundToInt().coerceIn(1, maxDimensionPx)
        val height = (baseHeight * scale).roundToInt().coerceIn(1, maxDimensionPx)
        return CanvasSize(width, height)
    }

    /**
     * 位图应该以多宽显示（dp）：位图像素 ÷ density，且不超过可用宽度。
     * 这样小图按物理尺寸 1:1 显示，大图被压到气泡宽度，与 Web 的显示结果一致。
     */
    fun displayWidthDp(bitmapWidthPx: Int, density: Float, availableWidthDp: Float): Float {
        if (bitmapWidthPx <= 0) return 0f
        if (!density.isFinite() || density <= 0f) return 0f
        val widthDp = bitmapWidthPx / density
        if (!availableWidthDp.isFinite() || availableWidthDp <= 0f) return widthDp
        return min(widthDp, availableWidthDp)
    }

    /** 渲染中的占位高度（dp）：按源码行数估算，行数越多图通常越高。 */
    fun placeholderHeightDp(code: String): Float {
        val lines = code.count { it == '\n' } + 1
        val extraLines = (lines - PLACEHOLDER_BASE_LINES).coerceAtLeast(0)
        return (PLACEHOLDER_MIN_DP + extraLines * PLACEHOLDER_PER_LINE_DP)
            .coerceAtMost(PLACEHOLDER_MAX_DP)
    }
}
