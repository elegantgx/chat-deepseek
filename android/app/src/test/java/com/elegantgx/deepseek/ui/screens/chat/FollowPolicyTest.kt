package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `FollowPolicy` 的 JVM 单测：只碰纯状态机，不碰 Compose。
 *
 * 覆盖点与真机现象一一对应：程序化贴底不算用户滚动、用户上翻后新内容不抢位置、
 * 回到底部（或接近）才恢复、短内容始终跟随、换会话重置。
 */
class FollowPolicyTest {

    private fun policy(thresholdPx: Int = 100) = FollowPolicy(restoreThresholdPx = thresholdPx)

    // ---------- 默认与重置 ----------

    @Test
    fun `首条消息默认跟随`() {
        val policy = policy()
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
        assertTrue(policy.requestProgrammaticFollow())
    }

    @Test
    fun `换会话是全新策略实例，不带上个会话的上翻状态`() {
        val previous = policy()
        previous.onUserScrollStart()
        previous.onUserScrollPosition(400)
        assertFalse(previous.onUserScrollEnd(400))

        // 界面层用 remember(sessionId) 重建 FollowPolicy：新会话必须回到默认跟随。
        val next = policy()
        assertTrue(next.following)
        assertFalse(next.userScrolling)
        assertTrue(next.requestProgrammaticFollow())
    }

    // ---------- 程序化滚动不算用户滚动 ----------

    @Test
    fun `程序化贴底不改变状态`() {
        val policy = policy()
        repeat(3) { assertTrue(policy.requestProgrammaticFollow()) }
        // 贴底会让列表滚动，但「滚了」不等于「用户在翻」——状态必须原样。
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
    }

    @Test
    fun `用户手势之外的位置变化不影响状态`() {
        val policy = policy()
        // 没有 onUserScrollStart 的位置变化只可能来自程序化滚动/布局变化，必须忽略。
        policy.onUserScrollPosition(distanceToBottomPx = 5_000)
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
        assertTrue(policy.requestProgrammaticFollow())
    }

    @Test
    fun `程序化贴底不会把手势中的跟随打开`() {
        val policy = policy()
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 500)
        assertFalse(policy.requestProgrammaticFollow())
        assertFalse(policy.following)
    }

    // ---------- 用户手势 ----------

    @Test
    fun `用户开始滚动立即关闭跟随`() {
        val policy = policy()
        policy.onUserScrollStart()

        assertTrue(policy.userScrolling)
        assertFalse(policy.following)
        assertFalse(policy.requestProgrammaticFollow())
    }

    @Test
    fun `用户上翻后松手仍不跟随`() {
        val policy = policy()
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 400)
        assertFalse(policy.onUserScrollEnd(distanceToBottomPx = 400))

        assertFalse(policy.following)
        assertFalse(policy.userScrolling)
        // 新内容到达时不许抢位置。
        assertFalse(policy.requestProgrammaticFollow())
    }

    @Test
    fun `用户回到底部松手恢复跟随`() {
        val policy = policy()
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 0)
        assertTrue(policy.onUserScrollEnd(distanceToBottomPx = 0))

        assertTrue(policy.following)
        assertTrue(policy.requestProgrammaticFollow())
    }

    @Test
    fun `用户回到接近底部松手恢复跟随`() {
        val policy = policy(thresholdPx = 100)
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 100)
        assertTrue(policy.onUserScrollEnd(distanceToBottomPx = 100))
        assertTrue(policy.following)
    }

    @Test
    fun `距底恰好超过阈值松手不恢复跟随`() {
        val policy = policy(thresholdPx = 100)
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 101)
        assertFalse(policy.onUserScrollEnd(distanceToBottomPx = 101))
        assertFalse(policy.following)
    }

    @Test
    fun `拖回底部后又越过阈值会重新关闭跟随`() {
        val policy = policy(thresholdPx = 100)
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 10)
        assertTrue(policy.following)

        policy.onUserScrollPosition(distanceToBottomPx = 300)
        assertFalse(policy.following)
        assertFalse(policy.onUserScrollEnd(distanceToBottomPx = 300))
    }

    @Test
    fun `拖回底部后内容又长了一截松手仍恢复跟随`() {
        val policy = policy(thresholdPx = 100)
        policy.onUserScrollStart()
        // 拖到底部时先重新武装跟随。
        policy.onUserScrollPosition(distanceToBottomPx = 0)
        // 松手前流式又追加了一截，距底被推到阈值外。内容增长不会产生「用户位置变化」事件
        // （手指没动），所以这里只是最终距底变大；用户已经在底部，不能判成没回来。
        assertTrue(policy.onUserScrollEnd(distanceToBottomPx = 300))
        assertTrue(policy.following)
    }

    @Test
    fun `短内容不能滚动时滑动后仍跟随`() {
        val policy = policy()
        // 短列表的距底距离恒为 0（见 distanceToBottomPx 的 !canScrollForward 分支）。
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 0)
        assertTrue(policy.onUserScrollEnd(distanceToBottomPx = 0))

        assertTrue(policy.following)
        assertTrue(policy.requestProgrammaticFollow())
    }

    @Test
    fun `滚动结束后迟到的位置变化不再影响状态`() {
        val policy = policy()
        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 10)
        policy.onUserScrollEnd(distanceToBottomPx = 10)

        policy.onUserScrollPosition(distanceToBottomPx = 5_000)

        assertTrue(policy.following)
        assertTrue(policy.requestProgrammaticFollow())
    }

    // ---------- 距底距离（纯函数） ----------

    @Test
    fun `不能往下滚时距离为 0（贴底或内容不满一屏）`() {
        assertEquals(
            0,
            distanceToBottomPx(
                canScrollForward = false,
                totalItems = 5,
                lastVisibleIndex = 3,
                lastVisibleEndOffset = 700,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `空列表距离为 0`() {
        assertEquals(
            0,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 0,
                lastVisibleIndex = 0,
                lastVisibleEndOffset = 0,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `锚点可见时距离是视口末尾到锚点末尾`() {
        assertEquals(
            10,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 5,
                lastVisibleIndex = 4,
                lastVisibleEndOffset = 990,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `最后一条消息的末尾已经在视口下方时，剩余距离是还差多少到底`() {
        // 流式回复是一条很高的 item：它的末尾通常在视口下面，锚点还没出现。
        // 距底 = 消息末尾 + 条间距/锚点 - 视口末尾，必须是正数；否则用户读到长回答中间时
        // 会被误判成「已经到底」，跟随提前打开，新内容把阅读位置抢走。
        assertEquals(
            321,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 6,
                lastVisibleIndex = 4,
                lastVisibleEndOffset = 1_300,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `最后一条消息完整可见、锚点还没画时不往回算成负距离`() {
        // 几何上这是过渡帧（消息末尾在视口上方，锚点本该出现）；没有可滚内容就按 0 处理，
        // 不能把「视口到锚点的空档」当成距底距离。
        assertEquals(
            0,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 5,
                lastVisibleIndex = 3,
                lastVisibleEndOffset = 900,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `后面还隔着整条消息时距离取最大值`() {
        assertEquals(
            Int.MAX_VALUE,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 8,
                lastVisibleIndex = 5,
                lastVisibleEndOffset = 900,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }

    @Test
    fun `内容刚变长导致锚点越过视口末尾时距离不为负`() {
        assertEquals(
            0,
            distanceToBottomPx(
                canScrollForward = true,
                totalItems = 4,
                lastVisibleIndex = 3,
                lastVisibleEndOffset = 1_020,
                viewportEndOffset = 1_000,
                trailingGapPx = 21,
            ),
        )
    }
}
