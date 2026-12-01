package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/**
 * 大图缩放后的平移边界与钳制。
 *
 * 放大到 `scale` 倍时，图片比视口多出来的部分每边是 `(scale - 1) * 视口 / 2`；
 * 平移超过这个量图就会被拖出屏幕、再也找不回来，所以在拖动时逐次钳制。
 * 1x 或更小时上限是 0（只剩完整显示，不需要平移）。
 *
 * 纯函数，JVM 单测覆盖（见 `AttachmentZoomTest`），组合里只负责把结果塞进 `graphicsLayer`。
 */
internal fun viewerOffsetLimit(scale: Float, viewport: Size): Offset {
    if (scale <= 1f) {
        return Offset.Zero
    }
    return Offset(
        (scale - 1f) * viewport.width / 2f,
        (scale - 1f) * viewport.height / 2f,
    )
}

/**
 * 在当前偏移上叠加一次拖动，并把结果钳在 [viewerOffsetLimit] 之内。
 *
 * [scale] 用本次缩放后的倍数：先缩放再平移，边界才是新尺寸对应的边界。
 */
internal fun clampViewerOffset(offset: Offset, pan: Offset, scale: Float, viewport: Size): Offset {
    val limit = viewerOffsetLimit(scale, viewport)
    return Offset(
        (offset.x + pan.x).coerceIn(-limit.x, limit.x),
        (offset.y + pan.y).coerceIn(-limit.y, limit.y),
    )
}
