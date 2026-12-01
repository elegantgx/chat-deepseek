package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `SendReveal` 的 JVM 单测：发送后的揭示只做纯计算。
 *
 * 覆盖点：固定速度 = 一屏 / 5 秒、单帧时间封顶、以及「完全移出视口上沿」的判据。
 * 帧循环、触摸停止和瞬移到底部在界面层，依赖真机。
 */
class SendRevealTest {

    @Test
    fun `速度等于一屏除以 2_5 秒`() {
        assertEquals(800f, SendReveal().speedPxPerSecond(2_000f), 0.001f)
    }

    @Test
    fun `可以换成别的一屏秒数`() {
        assertEquals(500f, SendReveal(screenSeconds = 4f).speedPxPerSecond(2_000f), 0.001f)
    }

    @Test
    fun `视口高度为 0 时速度也不为负`() {
        assertEquals(1f, SendReveal().speedPxPerSecond(0f), 0f)
    }

    @Test
    fun `固定速度按时间累积，单帧时间封顶`() {
        val reveal = SendReveal()
        assertEquals(800f / 60f, reveal.stepPx(800f, 1f / 60f), 0.001f)
        // 掉帧 10 秒也只按 50ms 走，避免一次冲出去。
        assertEquals(800f * SendReveal.MAX_FRAME_SECONDS, reveal.stepPx(800f, 10f), 0.001f)
    }

    @Test
    fun `速度或时间非法时不动`() {
        val reveal = SendReveal()
        assertEquals(0f, reveal.stepPx(0f, 1f / 60f), 0f)
        assertEquals(0f, reveal.stepPx(-1f, 1f / 60f), 0f)
        assertEquals(0f, reveal.stepPx(100f, 0f), 0f)
        assertEquals(0f, reveal.stepPx(100f, Float.NaN), 0f)
    }

    @Test
    fun `气泡完全移出上沿的判据`() {
        assertFalse(isFullyAboveViewport(offsetPx = -100, sizePx = 200))
        assertTrue(isFullyAboveViewport(offsetPx = -200, sizePx = 200))
        assertTrue(isFullyAboveViewport(offsetPx = -300, sizePx = 200))
    }
}
