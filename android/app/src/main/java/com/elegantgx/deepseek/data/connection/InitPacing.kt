package com.elegantgx.deepseek.data.connection

/**
 * 本机初始化/完成的界面节奏（04 的三步卡与 08 的完成页）。
 *
 * 为什么要有它：`initLocalData()` 通常不到一秒，04 的三步卡会一闪而过；稿子画的是
 * 「正在一步步推进」的中间态。执行器按 [MIN_DISPLAY_MS] 兜住 04 的最短停留，
 * 界面按 [STEP_MS] 推进步骤，两边用同一组常量，改节奏只改这一处。
 *
 * 08 同理：08 落屏时第三步刚刚完成，如果立刻跳 09，用户只会看到一张「都完成」的卡
 * 闪一下。执行器按 [READY_DISPLAY_MS] 停住，界面在这段时间里把第三步的对钩补上。
 *
 * 这是**展示节奏**，不是业务耗时：真实初始化比它慢时以真实为准（不会提前离开）。
 */
object InitPacing {
    /** 每一步在界面上停留的时长。 */
    const val STEP_MS = 2_000L

    /** 04 的最短停留：前两步各看一遍，再加一点收尾。 */
    const val MIN_DISPLAY_MS = STEP_MS * 2 + 500L

    /** 08 的最短停留：让「创建本机账户」的对钩被看见，再自动进 09。 */
    const val READY_DISPLAY_MS = 2_500L

    /**
     * 过程屏落屏后要停多久才自动前进。
     *
     * 只有真的会被自动离开的屏才有停留；其它屏返回 0，行为与以前完全一样。
     */
    fun autoAdvanceDwell(state: UiState): Long =
        if (state.route == Route.ServerReady) READY_DISPLAY_MS else 0L
}
