package com.elegantgx.deepseek.ui.screens.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 抽屉松手吸附：速度优先；两个方向阈值对称（开 25% / 关拉回 25%）。 */
class DrawerGestureTest {
    @Test
    fun 关闭态拖过四分之一就开() {
        assertFalse(drawerShouldOpen(open = false, progress = 0.24f, velocity = 0f))
        assertTrue(drawerShouldOpen(open = false, progress = 0.26f, velocity = 0f))
    }

    @Test
    fun 打开态拉回四分之一就关() {
        assertTrue(drawerShouldOpen(open = true, progress = 0.76f, velocity = 0f))
        assertFalse(drawerShouldOpen(open = true, progress = 0.74f, velocity = 0f))
    }

    @Test
    fun 快速右滑即使位移很小也打开() {
        assertTrue(drawerShouldOpen(open = false, progress = 0.05f, velocity = 900f))
    }

    @Test
    fun 快速左滑即使位移很小也关闭() {
        assertFalse(drawerShouldOpen(open = true, progress = 0.95f, velocity = -900f))
    }
}
