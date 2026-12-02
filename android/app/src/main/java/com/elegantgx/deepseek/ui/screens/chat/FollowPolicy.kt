package com.elegantgx.deepseek.ui.screens.chat

/**
 * 消息列表「什么时候可以自动贴底」的**纯状态机**：不碰 Compose，状态迁移可以直接用 JVM 单测钉住。
 * 流式内容增长已经不再自动跟随（发送后由 `SendReveal` 滚一次），这里只决定换消息/切分支时
 * 要不要跳到底部，以及用户上翻后不许新的跳转抢位置。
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
 * - 换消息/切分支由调用方在 [requestProgrammaticFollow] 为 true 时贴底；流式内容增长不贴。
 *
 * @param restoreThresholdPx 距列表末尾多少像素内算「回到（或接近）底部」。由界面层按 dp 换算，
 *   不在这里依赖 `Density`，纯逻辑才能直接单测。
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
 * 列表距离内容末尾还有多少像素（纯函数，输入就是从 `LazyListLayoutInfo` 取的那几个数）。
 *
 * - `canScrollForward == false` 时返回 0：正好贴底、内容不满一屏、内容刚变短，这三种情况
 *   下面都没有东西可滚，在「离底部多远」的语义上等价（旧实现把这三者混成「恢复跟随」，
 *   问题不在这里，而在于它不区分是谁造成的）；
 * - 末尾的 1dp 锚点单独算：最后一条消息还可见、锚点还没画时，锚点底部 = 消息末尾 +
 *   「条间距 + 锚点高度」，剩余距离是它到视口末尾的差；
 * - 中间还隔着整条消息时返回 [Int.MAX_VALUE]：不必去估未绘制 item 的高度，反正远大于阈值。
 *
 * **`missingItems == 1` 时不能把符号写反。** 流式回复是一条很高的 item，它的末尾通常已经
 * 在视口下方；这时「还差多少才到底」是 `消息末尾 + 间距 - 视口末尾` 的正数。旧公式反过来
 * 减，会把「在长回答中间往上翻、锚点还没出现」误判成距底 0，于是跟随被提前打开，新内容
 * 就会把用户正在读的位置抢走。这个函数同时被手势恢复和跟随相机使用，两种场景都要是正的。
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
