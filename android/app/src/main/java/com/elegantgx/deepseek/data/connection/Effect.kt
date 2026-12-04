package com.elegantgx.deepseek.data.connection

/**
 * 状态机要求执行器做的**命令**。
 *
 * 判据只有一条：**结果会改屏的才配当命令**。它执行完必须回报一个 [UiEvent]（或没事可报时返回 null），
 * 状态机据此再走一步——所以命令是「一次性、纯输入」的，不持有进度。
 *
 * 写档案这类记账**不是**命令：它们没有回报，也就不会改屏，
 * 留在执行器里当普通函数调用。全部做成命令只会让表被噪音淹掉。
 *
 * 命令里不含密码以外的界面状态；密码在这里出现一次，是因为登录必须把它交给网络层，
 * 而它又不能进 [UiState]（那才是真不该存密码的地方）。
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

    /**
     * 45 的「重连」：不走探活，直接用档案里的凭据恢复远程会话。
     *
     * 以前 45 的「重连」只发 [Probe]，探通后跳 18「已连接」但会话根本没恢复——
     * 用户只能去重输地址和密码。重连是「接着用上次那台」，会话恢复必须是一等动作。
     */
    data class ReconnectRemote(val origin: String) : Effect

    /**
     * 登录并进入聊天。**目标随命令一起走**，执行时不再去读任何共享状态。
     *
     * 这条以前是 `Login(username, password)`，目标由执行器现场读 `_state.value.origin` 决定。
     * 于是「转移表说去本机、执行器说去远程」是可以同时成立的——真机上输本机密码、
     * 请求打到远程，连撞三次 401 就是这么来的。现在目标是 [Server]，本机与远程是两个
     * 不同的值，命令自己带着它，各说各话不可能发生。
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

/**
 * 一条边该发哪些命令。**读的是转移前**的 state：`SubmitOrigin` 的地址、`Connect` 的 origin
 * 都只存在于转移前的那一帧里，转移之后就已经落到新屏了。
 *
 * 与 [transition] 分开写是为了两件事：转移函数保持纯查表（它的表外测试才能简单成立），
 * 命令表可以单独被断言「这一步到底该不该碰网络」。
 */
/**
 * 过程屏：进屏后立刻自己往前走，没有按钮可点（08 的「显示完就走」）。
 *
 * 单独一个函数而不是塞进 [effects]，因为它不是「执行器要做的事」，而是「这一屏不该停留」。
 * 返回 null 表示这一屏要等人。
 */
fun autoAdvance(state: UiState): UiEvent? =
    if (state.route == Route.ServerReady) UiEvent.AutoAdvance else null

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
