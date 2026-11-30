package com.elegantgx.deepseek.render.mermaid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 尺寸换算的边界：小图不拉伸（与 Web 的 max-width 行为一致）、大图不出界、
 * 超高/超大面积整体缩放、非法输入返回 null 让调用方降级。
 *
 * 这些断言同时钉住「canvas 像素 = 显示物理像素」这个前提：一旦算错，
 * 图不是被放大成糊图，就是每张都多占几 MB 内存。
 */
class MermaidSizingTest {

    @Test
    fun `dp 宽度换算成物理像素`() {
        // 360dp × 2.625 = 945px
        assertEquals(945, MermaidSizing.displayWidthPx(360f, 2.625f))
        assertEquals(4000, MermaidSizing.displayWidthPx(4000f, 1f))
    }

    @Test
    fun `物理宽度有 4000px 上限`() {
        assertEquals(MermaidInfo.MAX_DIMENSION_PX, MermaidSizing.displayWidthPx(5000f, 2f))
    }

    @Test
    fun `非法宽度退回 1 像素`() {
        assertEquals(1, MermaidSizing.displayWidthPx(-1f, 2f))
        assertEquals(1, MermaidSizing.displayWidthPx(Float.NaN, 2f))
        assertEquals(1, MermaidSizing.displayWidthPx(360f, 0f))
    }

    @Test
    fun `小图按自身尺寸画，不撑满可用宽度`() {
        // 108×358 的内容尺寸在 2.625 密度下是 284×941 物理像素，远小于 945 的可用宽度。
        val size = MermaidSizing.canvasSize(
            availableWidthPx = 945,
            density = 2.625f,
            svgWidth = 108f,
            svgHeight = 358f,
        )
        assertEquals(MermaidSizing.CanvasSize(284, 941), size)
    }

    @Test
    fun `大图被压到可用宽度`() {
        val size = MermaidSizing.canvasSize(
            availableWidthPx = 945,
            density = 2.625f,
            svgWidth = 1000f,
            svgHeight = 500f,
        )
        assertEquals(MermaidSizing.CanvasSize(945, 473), size)
    }

    @Test
    fun `超高图按比例整体缩小到单边上限`() {
        val size = MermaidSizing.canvasSize(
            availableWidthPx = 2000,
            density = 1f,
            svgWidth = 400f,
            svgHeight = 10_000f,
        )
        assertEquals(MermaidSizing.CanvasSize(160, MermaidInfo.MAX_DIMENSION_PX), size)
    }

    @Test
    fun `正方形大图受总面积上限约束`() {
        val size = MermaidSizing.canvasSize(
            availableWidthPx = 4000,
            density = 1f,
            svgWidth = 4000f,
            svgHeight = 4000f,
        )!!
        assertTrue("单边不能超过 4000", size.widthPx <= MermaidInfo.MAX_DIMENSION_PX)
        assertTrue("单边不能超过 4000", size.heightPx <= MermaidInfo.MAX_DIMENSION_PX)
        assertTrue(
            "总面积不能超过上限，实际 ${size.widthPx}x${size.heightPx}",
            size.widthPx.toLong() * size.heightPx <= MermaidInfo.MAX_PIXEL_AREA,
        )
    }

    @Test
    fun `畸形 SVG 尺寸返回 null 让调用方降级`() {
        assertNull(MermaidSizing.canvasSize(945, 2.625f, 0f, 358f))
        assertNull(MermaidSizing.canvasSize(945, 2.625f, 108f, -1f))
        assertNull(MermaidSizing.canvasSize(945, 2.625f, Float.NaN, 358f))
        assertNull(MermaidSizing.canvasSize(945, 2.625f, 108f, Float.POSITIVE_INFINITY))
        assertNull(MermaidSizing.canvasSize(0, 2.625f, 108f, 358f))
        assertNull(MermaidSizing.canvasSize(945, 0f, 108f, 358f))
    }

    @Test
    fun `显示宽度是位图像素除以 density 且不超过可用宽度`() {
        assertEquals(360f, MermaidSizing.displayWidthDp(945, 2.625f, 360f), 0.001f)
        assertEquals(108.19f, MermaidSizing.displayWidthDp(284, 2.625f, 360f), 0.01f)
        // 旧缓存来自更宽的窗口时要收敛到当前可用宽度，不然图会横向溢出。
        assertEquals(360f, MermaidSizing.displayWidthDp(4000, 2.625f, 360f), 0.001f)
        assertEquals(0f, MermaidSizing.displayWidthDp(0, 2.625f, 360f), 0.001f)
    }

    @Test
    fun `占位高度按行数估算并夹在上下限内`() {
        assertEquals(160f, MermaidSizing.placeholderHeightDp("flowchart TD"), 0.001f)
        assertEquals(160f, MermaidSizing.placeholderHeightDp("a\nb\nc"), 0.001f)
        assertEquals(328f, MermaidSizing.placeholderHeightDp("1\n2\n3\n4\n5\n6\n7\n8\n9\n10"), 0.001f)
        assertEquals(420f, MermaidSizing.placeholderHeightDp(List(200) { "line" }.joinToString("\n")), 0.001f)
    }
}
