package com.elegantgx.deepseek.data.connection

/**
 * 本机初始化/完成的界面节奏（04 的三步卡与 08 的完成页）。
 *
 * 初始化通常不到一秒，这里给展示补一个最短停留；真实初始化比它慢时以真实为准。
 * 执行器与界面共用这组常量，改节奏只改这一处。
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
     * 只有真的会被自动离开的屏才有停留；其它屏返回 0（不拖延）。
     */
    fun autoAdvanceDwell(state: UiState): Long =
        if (state.route == Route.ServerReady) READY_DISPLAY_MS else 0L
}
