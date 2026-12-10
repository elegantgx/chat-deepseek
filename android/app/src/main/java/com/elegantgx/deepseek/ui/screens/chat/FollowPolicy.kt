package com.elegantgx.deepseek.ui.screens.chat

/**
 * 消息列表「什么时候可以自动贴底」的纯状态机，可 JVM 单测。流式增长已不再自动跟随
 * （发送后由 `SendReveal` 滚一次），这里只决定换消息/切分支要不要跳到底部，以及用户上翻后
 * 新跳转不许抢位置。旧实现用 `isScrollInProgress to canScrollForward` 判断，会被程序化贴底
 * 自己关掉跟随，也会在用户读历史时误恢复——所以输入拆成三类：用户手势只改 [following]、
 * 程序化贴底只问不改、换消息由调用方决定。
 */
internal class FollowPolicy(private val restoreThresholdPx: Int) {

    /** 换消息/切分支时是否应该贴底。false = 用户正在往回读，新的跳转不许抢位置。 */
    var following: Boolean = true
        private set

    /** 用户手势（拖动 + 松手后的惯性）是否还在进行；期间不请求任何程序化滚动，免得和手势抢。 */
    var userScrolling: Boolean = false
        private set

    /**
     * 用户手势开始。**这是唯一会立刻关跟随的输入**；程序化滚动绝不走这里。
     *
     * 一按下就关，而不是等判明方向：跟随时列表本来就贴在底部，用户往下拖没有可滚的余地，
     * 往上拖才是想读历史；等判明方向再关，中间那几帧新内容已经可能把位置抢走了。
     */
    fun onUserScrollStart() {
        userScrolling = true
        following = false
    }

    /**
     * 用户手势推动的位置变化（拖动帧 / 惯性帧）。
     *
     * 拖回底部时当场重新武装跟随：这样「拖到底 → 松手前又到了一截新内容 → 松手」不会因为
     * 最后一帧距底超过阈值而被判成「没回到底部」，下次内容增长就不跟随了。
     */
    fun onUserScrollPosition(distanceToBottomPx: Int) {
        if (!userScrolling) return
        following = distanceToBottomPx <= restoreThresholdPx
    }

    /**
     * 用户手势结束（含惯性停止）。返回值只表示此刻是否处在跟随状态。
     *
     * **调用方不要拿它去立刻程序化贴底**：在底部附近上滑一点点、松手就被拉回底部，
     * 真机观感是「列表跟手指对抗、一松手就回弹」。跟随只影响之后内容变化时的贴底，
     * 位置停在用户松手的地方；如果松手时离底部还远，[following] 保持 false，
     * 这是「用户上翻后新的跳转不抢位置」的核心保证。
     */
    fun onUserScrollEnd(distanceToBottomPx: Int): Boolean {
        userScrolling = false
        if (distanceToBottomPx <= restoreThresholdPx) following = true
        return following
    }

    /**
     * 程序化贴底前的准入判断：跟随时返回 true，用户手势中/用户在读历史时返回 false。
     *
     * **本方法不改变任何状态**——这是「程序化滚动不算用户滚动」的契约：贴底会让列表滚起来，
     * 但滚动列表不代表用户在翻页，不能因此把跟随关掉。
     */
    fun requestProgrammaticFollow(): Boolean = following && !userScrolling
}

/**
 * 列表距内容末尾的像素数（纯函数）。`canScrollForward == false` 返回 0（贴底/不满屏/刚变短
 * 在这件事上等价）；末尾 1dp 锚点单独算；中间隔着整条消息时返回 [Int.MAX_VALUE]。
 * `missingItems == 1` 时公式取正：流式长回答末尾在视口下方，写反会把「读历史」误判成贴底。
 */
internal fun distanceToBottomPx(
    canScrollForward: Boolean,
    totalItems: Int,
    lastVisibleIndex: Int,
    lastVisibleEndOffset: Int,
    viewportEndOffset: Int,
    trailingGapPx: Int,
): Int {
    if (!canScrollForward || totalItems <= 0) return 0
    val missingItems = totalItems - 1 - lastVisibleIndex
    if (missingItems > 1) return Int.MAX_VALUE
    return if (missingItems == 1) {
        // 锚点还没画：最后一条消息的末尾可能已经在视口下面，差额要取正方向。
        (lastVisibleEndOffset + trailingGapPx - viewportEndOffset).coerceAtLeast(0)
    } else {
        // 锚点自己可见：视口末尾到锚点末尾就是剩余可滚距离。
        (viewportEndOffset - lastVisibleEndOffset).coerceAtLeast(0)
    }
}
