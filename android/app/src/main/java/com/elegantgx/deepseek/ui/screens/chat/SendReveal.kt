package com.elegantgx.deepseek.ui.screens.chat

import kotlin.math.min

/**
 * 发送后的匀速揭示（官方 App 的观感）：从发送时开始，以**固定速度**一直滚，
 * 直到用户气泡完全移出视口、用户触摸或没有内容可滚为止；不按时间结束，也不追内容。
 *
 * 速度按「一屏约 2.5 秒」定：`viewportHeight / 5s`。这样不同屏幕高度观感一致；
 * 气泡离视口多远都按同一速度走，不再出现“距离越远追得越快”。
 *
 * 如果发送时用户气泡不在视口内，界面层先瞬移到最底部，再按同一速度滚（见 `MessageList.kt`）。
 *
 * 这里只做纯计算；停止条件、触摸和帧循环在界面层。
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
