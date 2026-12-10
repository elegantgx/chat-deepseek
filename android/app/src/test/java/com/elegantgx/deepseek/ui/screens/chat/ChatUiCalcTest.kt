package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUiCalcTest {

    @Test
    fun `不足 1KB 显示字节，0 与负数不出现负号`() {
        assertEquals("0 B", formatFileSize(0))
        assertEquals("0 B", formatFileSize(-1))
        assertEquals("1 B", formatFileSize(1))
        assertEquals("1023 B", formatFileSize(1023))
        assertEquals("1 KB", formatFileSize(1024))
    }

    @Test
    fun `KB 与 MB 保留一位小数并去掉尾随 0`() {
        assertEquals("820 KB", formatFileSize(820L * 1024L))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("1 MB", formatFileSize(1024L * 1024L))
        assertEquals("1.8 MB", formatFileSize(1_887_437))
        assertEquals("12 MB", formatFileSize(12L * 1024L * 1024L))
    }

    private val viewport = Size(1000f, 2000f)

    @Test
    fun `1x 时没有平移空间`() {
        assertEquals(Offset.Zero, viewerOffsetLimit(1f, viewport))
        assertEquals(Offset.Zero, clampViewerOffset(Offset(800f, 1600f), Offset.Zero, 1f, viewport))
    }

    @Test
    fun `放大后边界是视口多出来的那一半，拖动被钳住`() {
        assertEquals(Offset(1000f, 2000f), viewerOffsetLimit(3f, viewport))
        assertEquals(
            Offset(1000f, 2000f),
            clampViewerOffset(Offset.Zero, Offset(5000f, 5000f), 3f, viewport),
        )
        assertEquals(
            Offset(900f, 1900f),
            clampViewerOffset(Offset(1000f, 2000f), Offset(-100f, -100f), 3f, viewport),
        )
    }

    @Test
    fun `慢速拖动过四分之一才吸附`() {
        assertFalse(drawerShouldOpen(open = false, progress = 0.24f, velocity = 0f))
        assertTrue(drawerShouldOpen(open = false, progress = 0.26f, velocity = 0f))
        assertTrue(drawerShouldOpen(open = true, progress = 0.76f, velocity = 0f))
        assertFalse(drawerShouldOpen(open = true, progress = 0.74f, velocity = 0f))
    }

    @Test
    fun `快速滑动优先于位移`() {
        assertTrue(drawerShouldOpen(open = false, progress = 0.05f, velocity = 900f))
        assertFalse(drawerShouldOpen(open = true, progress = 0.95f, velocity = -900f))
    }

    @Test
    fun `速度等于一屏除以秒数，非法视口不为负`() {
        assertEquals(800f, SendReveal().speedPxPerSecond(2_000f), 0.001f)
        assertEquals(500f, SendReveal(screenSeconds = 4f).speedPxPerSecond(2_000f), 0.001f)
        assertEquals(1f, SendReveal().speedPxPerSecond(0f), 0f)
    }

    @Test
    fun `按时间累积且单帧封顶，非法输入不动`() {
        val reveal = SendReveal()
        assertEquals(800f / 60f, reveal.stepPx(800f, 1f / 60f), 0.001f)
        assertEquals(800f * SendReveal.MAX_FRAME_SECONDS, reveal.stepPx(800f, 10f), 0.001f)
        assertEquals(0f, reveal.stepPx(0f, 1f / 60f), 0f)
        assertEquals(0f, reveal.stepPx(-1f, 1f / 60f), 0f)
        assertEquals(0f, reveal.stepPx(100f, Float.NaN), 0f)
    }

    @Test
    fun `气泡完全移出上沿的判据`() {
        assertFalse(isFullyAboveViewport(offsetPx = -100, sizePx = 200))
        assertTrue(isFullyAboveViewport(offsetPx = -200, sizePx = 200))
        assertTrue(isFullyAboveViewport(offsetPx = -300, sizePx = 200))
    }
}
