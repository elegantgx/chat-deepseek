package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 大图缩放的平移边界：放大后能拖，但拖不出屏幕；1x 时拖不动。
 *
 * 这些数算错的症状是「放大后一拖图就消失、再也找不回来」，在真机上很扎眼，所以用单测钉住。
 */
class AttachmentZoomTest {

    private val viewport = Size(1000f, 2000f)

    @Test
    fun `1x 时没有平移空间`() {
        assertEquals(Offset.Zero, viewerOffsetLimit(1f, viewport))
        assertEquals(Offset.Zero, clampViewerOffset(Offset.Zero, Offset(500f, 500f), 1f, viewport))
    }

    @Test
    fun `放大后边界是视口多出来的那一半`() {
        // 3x：横向多出 (3-1)*1000=2000，居中时每边可拖 1000。
        assertEquals(Offset(1000f, 2000f), viewerOffsetLimit(3f, viewport))
    }

    @Test
    fun `拖动被钳在边界内`() {
        // 原本居中，向右下猛拖：停在边界。
        assertEquals(
            Offset(1000f, 2000f),
            clampViewerOffset(Offset.Zero, Offset(5000f, 5000f), 3f, viewport),
        )
        // 先拖到边界，再往反方向拖：正常往回走。
        assertEquals(
            Offset(900f, 1900f),
            clampViewerOffset(Offset(1000f, 2000f), Offset(-100f, -100f), 3f, viewport),
        )
    }

    @Test
    fun `缩回 1x 后偏移清零`() {
        // 调用方在 scale <= 1 时直接归零；这里验证 1x 的钳制也只会给 0。
        assertEquals(
            Offset.Zero,
            clampViewerOffset(Offset(800f, 1600f), Offset.Zero, 1f, viewport),
        )
    }
}
