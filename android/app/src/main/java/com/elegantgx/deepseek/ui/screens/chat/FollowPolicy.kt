package com.elegantgx.deepseek.ui.screens.chat

/**
 * 消息列表「贴底跟随」的**纯状态机**：不碰 Compose，状态迁移可以直接用 JVM 单测钉住。
 *
 * 旧实现只看两件事：`snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }`——
 * 滚动中且还能往下就关跟随，不能往下就恢复跟随。它有两个硬伤，正好对上真机上的两种观感：
 *
 * 1. **程序化贴底自己把跟随关掉。** 内容一变就 `scrollToItem`，而 suspend 滚动期间
 *    `isScrollInProgress` 也是 true；这一帧又恰好还有新内容没画出来（`canScrollForward` 仍为 true），
 *    于是「我正在贴底」被当成「用户往上翻」，follow 被置 false。流式时每个增量都这样，
 *    跟随就随节奏时开时关，看起来就是「跟两拍、停一下」。
 * 2. **`!canScrollForward` 不能代表用户到底。** 内容不满一屏、内容刚变短、用户正在翻历史
 *    都会让它为 false；用它恢复跟随，等于在用户读历史时把位置交还给新内容。
 *
 * 所以这里把输入拆成三类，并在类型上分开：
 * - 用户手势（滚动开始/位置变化/结束）才能改变 [following]；
 * - 程序化贴底走 [requestProgrammaticFollow]，**只问能不能贴，不改任何状态**；
 * - 内容/尺寸变化由调用方在 [requestProgrammaticFollow] 为 true 时自己贴底。
 *
 * @param restoreThresholdPx 距列表末尾多少像素内算「回到（或接近）底部」。由界面层按 dp 换算，
 *   不在这里依赖 `Density`，纯逻辑才能直接单测。
 */
internal class FollowPolicy(private val restoreThresholdPx: Int) {

    /** 新内容到达时是否应该贴底。false = 用户正在往回读，新内容不许抢位置。 */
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
     * 用户手势结束（含惯性停止）。返回 true 表示此刻在跟随状态、可以贴一次底。
     *
     * 贴底发生在松手之后，不和手势抢；如果松手时离底部还远，[following] 保持 false，
     * 这是「用户上翻后新内容不抢位置」的核心保证。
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
 * 列表距离内容末尾还有多少像素（纯函数，输入就是从 `LazyListLayoutInfo` 取的那几个数）。
 *
 * - `canScrollForward == false` 时返回 0：正好贴底、内容不满一屏、内容刚变短，这三种情况
 *   下面都没有东西可滚，在「离底部多远」的语义上等价（旧实现把这三者混成「恢复跟随」，
 *   问题不在这里，而在于它不区分是谁造成的）；
 * - 末尾的 1dp 锚点单独算：最后一条消息还可见、锚点还没画时，剩余距离 = 消息末尾到视口末尾
 *   再加上「条间距 + 锚点高度」，否则有 20dp 的间距被漏掉，恢复阈值会显得偏紧；
 * - 中间还隔着整条消息时返回 [Int.MAX_VALUE]：不必去估未绘制 item 的高度，反正远大于阈值。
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
    val end = if (missingItems == 1) lastVisibleEndOffset + trailingGapPx else lastVisibleEndOffset
    return (viewportEndOffset - end).coerceAtLeast(0)
}
