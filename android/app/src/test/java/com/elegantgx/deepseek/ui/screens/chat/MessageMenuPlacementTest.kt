package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.ui.unit.IntOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** 38 浮卡的避让算术：右手习惯下优先右下方，越界翻边，最后按屏幕夹住。 */
class MessageMenuPlacementTest {

    private val width = 220
    private val height = 155
    private val viewportWidth = 1080
    private val viewportHeight = 2000
    private val margin = 16
    private val gap = 10

    @Test
    fun `手指下方有空间时放在右下方`() {
        assertEquals(
            IntOffset(110, 210),
            menuCardPosition(100f, 200f, width, height, viewportWidth, viewportHeight, margin, gap),
        )
    }

    @Test
    fun `靠右边缘时贴右不出去`() {
        assertEquals(
            IntOffset(844, 210),
            menuCardPosition(1000f, 200f, width, height, viewportWidth, viewportHeight, margin, gap),
        )
    }

    @Test
    fun `下方放不下时翻到手指上方`() {
        assertEquals(
            IntOffset(110, 1735),
            menuCardPosition(100f, 1900f, width, height, viewportWidth, viewportHeight, margin, gap),
        )
    }

    @Test
    fun `右下角同时越界时两边都翻`() {
        assertEquals(
            IntOffset(844, 1735),
            menuCardPosition(1000f, 1900f, width, height, viewportWidth, viewportHeight, margin, gap),
        )
    }

    @Test
    fun `屏幕比卡片还小时按边距夹住`() {
        assertEquals(
            IntOffset(16, 16),
            menuCardPosition(0f, 0f, width, height, 200, 100, margin, gap),
        )
    }
}
