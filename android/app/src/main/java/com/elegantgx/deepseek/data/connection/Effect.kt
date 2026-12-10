package com.elegantgx.deepseek.data.connection

/**
 * 状态机要求执行器做的**命令**：结果会改屏的才配当命令，执行完必须回报一个 [UiEvent]。
 * 写档案这类没有回报的记账不是命令。密码只在这里出现一次——它不能进 [UiState]。
 */
sealed interface Effect {
    /** 冷启动的复合命令：读档案 → 起 ipc → 探一次 → 需要就拉 serve → 恢复会话。 */
    data object Boot : Effect

    /** 拉起 ipc 并回报三件事：初始化过没、登录过没、服务在不在跑。 */
    data object StartIpc : Effect

    /** 离开本机：停掉 serve（在跑才停）+ 关 ipc + 关掉当前连接。 */
    data object CloseLocal : Effect

    /** 首次使用的头两步：建目录、建库。 */
    data object InitLocalData : Effect

    /** 06 的「创建」：建第一个 Owner，随后直接登录进去。 */
    data class CreateOwner(val username: String, val password: String) : Effect

    data object StartServe : Effect
    data object RestartServe : Effect
    data object StopServe : Effect

    /** 探活一个远程地址；成功才允许走到登录。 */
    data class Probe(val origin: String) : Effect

    /** 45 的「重连」：不走探活，直接用档案里的凭据恢复远程会话（探通不等于会话恢复）。 */
    data class ReconnectRemote(val origin: String) : Effect

    /**
     * 登录并进入聊天。**目标随命令一起走**，执行时不再去读任何共享状态——
     * 否则「转移表说去本机、执行器说去远程」可以同时成立。
     */
    data class Login(
        val server: Server,
        val username: String,
        val password: String,
    ) : Effect

    /** 18 的「断开」：只掐连接，保留凭据与档案。 */
    data object CloseSession : Effect

    /** 47 的「退出登录」：关连接、停 serve、关 ipc、清凭据。 */
    data object Logout : Effect
}

/** 过程屏：进屏后立刻自己往前走（08）。返回 null 表示这一屏要等人。 */
fun autoAdvance(state: UiState): UiEvent? =
    if (state.route == Route.ServerReady) UiEvent.AutoAdvance else null

/** 一条边该发哪些命令。**读的是转移前**的 state：地址类事件只存在于转移前那一帧。 */
fun effects(state: UiState, event: UiEvent): List<Effect> = when (val route = state.route) {
    Route.Launch -> when (event) {
        UiEvent.Boot -> listOf(Effect.Boot)
        else -> emptyList()
    }

    is Route.Picker -> when (event) {
        // 从远程切回本机：先把远程的会话硬重置掉（产品文档 §3：换服务器是硬重置），
        // 再起 ipc。已经是本机（或压根没选过）时不要多此一举——那会把正在用的本机 store 也关掉。
        UiEvent.PickLocal -> listOfNotNull(
            if (route.current is Server.Remote) Effect.CloseSession else null,
            Effect.StartIpc,
        )
        // 选远程就离开本机：CloseLocal 会停 serve、关 ipc 再关连接。
        UiEvent.PickRemote -> listOf(Effect.CloseLocal)
        else -> emptyList()
    }

    Route.ServerUninit -> if (event == UiEvent.InitLocal) listOf(Effect.InitLocalData) else emptyList()

    Route.ServerFailed -> if (event == UiEvent.RetryInit) listOf(Effect.InitLocalData) else emptyList()

    Route.AccountCreate -> when (event) {
        is UiEvent.SubmitAccount -> listOf(Effect.CreateOwner(event.username, event.password))
        else -> emptyList()
    }

    Route.ServerStopped -> when (event) {
        UiEvent.StartService -> listOf(Effect.StartServe)
        else -> emptyList()
    }

    Route.ServerLocal -> when (event) {
        UiEvent.RestartService -> listOf(Effect.RestartServe)
        UiEvent.StopService -> listOf(Effect.StopServe)
        else -> emptyList()
    }

    Route.Healthz -> when (event) {
        is UiEvent.SubmitOrigin -> listOf(Effect.Probe(event.origin))
        else -> emptyList()
    }

    is Route.RemoteOffline -> when (event) {
        // 19 的「连接」和 45 的「重连」是同一件事：用档案里已存的凭据恢复会话。
        // 只探 `/healthz` 会假「已连接」——`_info`（用户名/头像/分组/偏好）和 store 都没重建。
        UiEvent.Connect -> listOf(Effect.ReconnectRemote(route.origin))
        else -> emptyList()
    }

    // 45 的「重连」不是探活：它拿档案里的凭据恢复会话，所以不需要重输地址与密码。
    is Route.RemoteFailed -> when (event) {
        UiEvent.Reconnect -> listOf(Effect.ReconnectRemote(route.origin))
        else -> emptyList()
    }

    // 46 与 16 只差一个事实：目标服务器。它是屏的类型参数，不需要再判断谁是不是空。
    Route.LocalLogin -> if (event is UiEvent.SubmitLogin) {
        listOf(Effect.Login(Server.Local, event.username, event.password))
    } else {
        emptyList()
    }

    is Route.RemoteLogin -> if (event is UiEvent.SubmitLogin) {
        listOf(Effect.Login(Server.Remote(route.origin), event.username, event.password))
    } else {
        emptyList()
    }

    is Route.RemoteDetail -> if (event == UiEvent.Disconnect) listOf(Effect.CloseSession) else emptyList()

    is Route.LogoutConfirm -> if (event == UiEvent.ConfirmLogout) listOf(Effect.Logout) else emptyList()

    else -> emptyList()
}
