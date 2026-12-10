package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowPolicyTest {

    private fun policy(thresholdPx: Int = 100) = FollowPolicy(restoreThresholdPx = thresholdPx)

    private fun distance(
        canScrollForward: Boolean = true,
        totalItems: Int = 5,
        lastVisibleIndex: Int = 4,
        lastVisibleEndOffset: Int = 990,
        viewportEndOffset: Int = 1_000,
        trailingGapPx: Int = 21,
    ): Int = distanceToBottomPx(
        canScrollForward = canScrollForward,
        totalItems = totalItems,
        lastVisibleIndex = lastVisibleIndex,
        lastVisibleEndOffset = lastVisibleEndOffset,
        viewportEndOffset = viewportEndOffset,
        trailingGapPx = trailingGapPx,
    )

    @Test
    fun `首条消息默认跟随，换会话是全新策略`() {
        val policy = policy()
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
        assertTrue(policy.requestProgrammaticFollow())

        policy.onUserScrollStart()
        policy.onUserScrollPosition(400)
        assertFalse(policy.onUserScrollEnd(400))
        val next = policy()
        assertTrue(next.following)
        assertFalse(next.userScrolling)
        assertTrue(next.requestProgrammaticFollow())
    }

    @Test
    fun `程序化贴底不改变状态，手势中的跟随也不会被它打开`() {
        val policy = policy()
        repeat(3) { assertTrue(policy.requestProgrammaticFollow()) }
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
        policy.onUserScrollPosition(distanceToBottomPx = 5_000)
        assertTrue(policy.following)
        assertFalse(policy.userScrolling)
        assertTrue(policy.requestProgrammaticFollow())

        policy.onUserScrollStart()
        policy.onUserScrollPosition(distanceToBottomPx = 500)
        assertFalse(policy.requestProgrammaticFollow())
        assertFalse(policy.following)
    }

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
        assertFalse(policy.requestProgrammaticFollow())
    }

    @Test
    fun `回到底部或阈值内松手恢复跟随，超过阈值不恢复`() {
        val bottom = policy()
        bottom.onUserScrollStart()
        bottom.onUserScrollPosition(distanceToBottomPx = 0)
        assertTrue(bottom.onUserScrollEnd(distanceToBottomPx = 0))
        assertTrue(bottom.following)
        assertTrue(bottom.requestProgrammaticFollow())

        val near = policy(thresholdPx = 100)
        near.onUserScrollStart()
        near.onUserScrollPosition(distanceToBottomPx = 100)
        assertTrue(near.onUserScrollEnd(distanceToBottomPx = 100))
        assertTrue(near.following)

        val over = policy(thresholdPx = 100)
        over.onUserScrollStart()
        over.onUserScrollPosition(distanceToBottomPx = 101)
        assertFalse(over.onUserScrollEnd(distanceToBottomPx = 101))
        assertFalse(over.following)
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
        policy.onUserScrollPosition(distanceToBottomPx = 0)
        assertTrue(policy.onUserScrollEnd(distanceToBottomPx = 300))
        assertTrue(policy.following)
    }

    @Test
    fun `短内容不能滚动时滑动后仍跟随`() {
        val policy = policy()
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

    @Test
    fun `不能往下滚或空列表时距离为 0`() {
        assertEquals(0, distance(canScrollForward = false, totalItems = 5, lastVisibleIndex = 3, lastVisibleEndOffset = 700))
        assertEquals(0, distance(totalItems = 0, lastVisibleIndex = 0, lastVisibleEndOffset = 0))
    }

    @Test
    fun `锚点可见时距离是视口末尾到锚点末尾`() {
        assertEquals(10, distance())
    }

    @Test
    fun `最后一条消息的末尾已经在视口下方时，剩余距离是还差多少到底`() {
        assertEquals(
            321,
            distance(totalItems = 6, lastVisibleIndex = 4, lastVisibleEndOffset = 1_300),
        )
    }

    @Test
    fun `最后一条消息完整可见、锚点还没画时不往回算成负距离`() {
        assertEquals(0, distance(lastVisibleIndex = 3, lastVisibleEndOffset = 900))
    }

    @Test
    fun `后面还隔着整条消息时距离取最大值`() {
        assertEquals(
            Int.MAX_VALUE,
            distance(totalItems = 8, lastVisibleIndex = 5, lastVisibleEndOffset = 900),
        )
    }

    @Test
    fun `内容刚变长导致锚点越过视口末尾时距离不为负`() {
        assertEquals(0, distance(totalItems = 4, lastVisibleIndex = 3, lastVisibleEndOffset = 1_020))
    }
}
