package com.elegantgx.deepseek.ui.screens.chat

import kotlin.math.min

/**
 * 发送后的匀速揭示：从发送起以固定速度一直滚，直到用户气泡移出视口、用户触摸或没有内容可滚；
 * 速度 `viewportHeight / 5s`（一屏约 2.5 秒），不按时间结束、不追内容。
 */
internal class SendReveal(
    val screenSeconds: Float = DEFAULT_SCREEN_SECONDS,
) {

    init {
        require(screenSeconds > 0f) { "screenSeconds 必须为正" }
    }

    /** 固定速度（px/s）：一屏 / [screenSeconds]。 */
    fun speedPxPerSecond(viewportHeightPx: Float): Float =
        (viewportHeightPx / screenSeconds).coerceAtLeast(1f)

    /**
     * 本帧的固定位移；单帧时间封顶 [MAX_FRAME_SECONDS]，掉帧或从后台回来时不会一次冲出去。
     * 返回 0 表示这一帧不动。
     */
    fun stepPx(speedPxPerSecond: Float, elapsedSeconds: Float): Float {
        if (!speedPxPerSecond.isFinite() || speedPxPerSecond <= 0f) return 0f
        if (!elapsedSeconds.isFinite() || elapsedSeconds <= 0f) return 0f
        return speedPxPerSecond * min(elapsedSeconds, MAX_FRAME_SECONDS)
    }

    companion object {
        /** 一屏约 2.5 秒；真机觉得快/慢只调这一个常量。 */
        const val DEFAULT_SCREEN_SECONDS = 2.5f

        /** 单帧最多按 50ms 计算：掉帧时宁可慢一点，也不要一次跳一大段。 */
        const val MAX_FRAME_SECONDS = 0.05f
    }
}

/** 用户气泡是否已经完全移出视口上沿。`offset + size <= 0` 即整个在视口上方。 */
internal fun isFullyAboveViewport(offsetPx: Int, sizePx: Int): Boolean =
    offsetPx + sizePx <= 0
