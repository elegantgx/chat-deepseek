package com.elegantgx.deepseek.data.connection

/**
 * 界面状态：一屏 + 它压着的来路。
 *
 * 只放「会让画面不同」的东西：当前屏、栈、远程地址、备份 id、本机服务在不在跑。
 * 表单里的实时文字、开关、滚动位置都不在这里——那些是界面自己的事，混进来就又变成
 * 「一坨」了。
 */
data class UiState(
    val route: Route = Route.Launch,
    /** 来路栈：`Back` 弹一个。只支持一层层退，没有「回到某屏」这种命令。 */
    val stack: List<Route> = emptyList(),
    /** 02 的两种画法：[true] 首次（无徽章、两个按钮），[false] 日常（有「当前」徽章）。 */
    val firstUse: Boolean = true,
    /** 当前远程服务器的完整 origin；为 [null] 表示当前是本机。 */
    val origin: String? = null,
    val backupId: String? = null,
    val localRunning: Boolean = false,
    val busy: Busy = Busy.None,
    /** 同屏红字：07 / 15 / 17 就是「原屏 + error」，不另占路由。 */
    val error: String? = null,
)

/**
 * 进行中的动作。稿子定的规矩是**进行中不换屏**（04 的「正在初始化」就是本屏禁用按钮），
 * 所以它只改按钮，不改 [UiState.route]。
 */
enum class Busy {
    None,
    Probing,
    Initializing,
    Starting,
    Stopping,
    Restarting,
    LoggingIn,
    Connecting,
}

/**
 * 状态机的全部规则：一行一条边，表外的（状态, 事件）原样返回，就是显式 no-op。
 *
 * 出口表在 `docs/android-product.md` §8.1，这里的每个分支都能对上那一行；
 * 单测 [ConnectionMachineTest] 反过来逐行断言，改了这里不改表（或反过来）就会红。
 */
fun transition(state: UiState, event: UiEvent): UiState = when (state.route) {
    Route.Launch -> when (event) {
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = true)
        else -> state
    }

    Route.Picker -> when (event) {
        // 先起 ipc 探一次，结果由 IpcReady 带回来；探测期间留在本屏、按钮禁用。
        UiEvent.PickLocal -> state.copy(busy = Busy.Probing)
        UiEvent.PickRemote -> state.push(Route.Healthz).copy(origin = null)
        is UiEvent.IpcReady -> when {
            !event.initialized -> state.swap(Route.ServerUninit)
            !event.loggedIn -> state.push(Route.LocalLogin)
            event.serveRunning -> state.swap(Route.ServerLocal).copy(localRunning = true)
            else -> state.swap(Route.ServerStopped).copy(localRunning = false)
        }
        UiEvent.IpcFailed -> state.swap(Route.ServerFailed)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ServerUninit -> when (event) {
        UiEvent.InitLocal -> state.swap(Route.ServerPreparing).copy(busy = Busy.Initializing)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        UiEvent.IpcFailed -> state.swap(Route.ServerFailed)
        else -> state
    }

    Route.ServerPreparing -> when (event) {
        // 前两步（建目录、建库）跑完，第三步「创建本机账户」就是 06 那张表。
        UiEvent.InitFinished -> state.swap(Route.AccountCreate)
        UiEvent.InitFailed -> state.swap(Route.ServerFailed)
        else -> state
    }

    Route.ServerFailed -> when (event) {
        UiEvent.RetryInit -> state.swap(Route.ServerPreparing)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    Route.AccountCreate -> when (event) {
        UiEvent.SubmitAccount -> state.swap(Route.ServerReady)
        UiEvent.AccountRejected -> state.copy(error = "创建失败，换个用户名再试。")
        else -> state
    }

    Route.ServerReady -> when (event) {
        UiEvent.AutoAdvance -> state.swap(Route.ServerStopped)
        else -> state
    }

    Route.ServerStopped -> when (event) {
        UiEvent.StartService -> state.copy(busy = Busy.Starting)
        UiEvent.ServeStarted -> state.swap(Route.ChatWelcome).copy(localRunning = true)
        UiEvent.ServeFailed -> state.copy(busy = Busy.None, error = "服务没起来，检查存储空间后重试。")
        UiEvent.OpenServerAccounts -> state.push(Route.ServerAccounts)
        UiEvent.OpenBackups -> state.push(Route.ServerBackups)
        UiEvent.OpenHost -> state.push(Route.ServerHost)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    Route.ServerLocal -> when (event) {
        UiEvent.RestartService -> state.copy(busy = Busy.Restarting)
        UiEvent.StopService -> state.copy(busy = Busy.Stopping)
        // 重启完还留在这屏（稿子上「重启」不换页）；启动完才去聊天。
        UiEvent.ServeStarted ->
            if (state.busy == Busy.Restarting) state.copy(busy = Busy.None, localRunning = true)
            else state.swap(Route.ChatWelcome).copy(localRunning = true)
        UiEvent.ServeStopped -> state.swap(Route.ServerStopped).copy(localRunning = false)
        UiEvent.ServeFailed -> state.copy(busy = Busy.None, error = "服务没起来，检查存储空间后重试。")
        UiEvent.OpenServerAccounts -> state.push(Route.ServerAccounts)
        UiEvent.OpenBackups -> state.push(Route.ServerBackups)
        UiEvent.OpenHost -> state.push(Route.ServerHost)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    // 空态没有消息，所以长按/选中/来源卡/站内浏览都进不来，只能发第一条。
    Route.ChatWelcome -> when (event) {
        UiEvent.OpenDrawer -> state.push(Route.ChatDrawer)
        UiEvent.HoldToTalk -> state.push(Route.ChatHold)
        UiEvent.NewChat -> state.swap(Route.ChatWelcome)
        UiEvent.MessageSent -> state.swap(Route.ChatMain)
        UiEvent.AuthExpired -> state.push(state.loginRoute())
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed)
        else -> state
    }

    Route.ChatMain -> when (event) {
        UiEvent.OpenDrawer -> state.push(Route.ChatDrawer)
        UiEvent.HoldToTalk -> state.push(Route.ChatHold)
        UiEvent.LongPressMessage -> state.push(Route.ChatMenu)
        UiEvent.SelectText -> state.push(Route.ChatSelect)
        UiEvent.OpenSourceCard -> state.push(Route.SourceCard)
        UiEvent.OpenBrowse -> state.push(Route.ChatBrowse)
        UiEvent.AuthExpired -> state.push(state.loginRoute())
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed)
        else -> state
    }

    Route.ChatDrawer -> when (event) {
        UiEvent.OpenSession -> state.swap(Route.ChatMain)
        UiEvent.OpenSettings -> state.push(Route.Settings)
        UiEvent.CloseDrawer, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.Settings -> when (event) {
        UiEvent.OpenServerDetail ->
            if (state.origin != null) state.push(Route.RemoteDetail)
            else if (state.localRunning) state.push(Route.ServerLocal)
            else state.push(Route.ServerStopped)
        UiEvent.OpenAccountManage -> state.push(Route.AccountManage)
        UiEvent.OpenDataManage -> state.push(Route.DataManage)
        UiEvent.OpenLanguage -> state.push(Route.LanguageDialog)
        UiEvent.OpenAppearance -> state.push(Route.AppearanceDialog)
        UiEvent.OpenFontSize -> state.push(Route.FontSize)
        UiEvent.OpenLicense -> state.push(Route.License)
        UiEvent.Logout -> state.push(Route.LogoutConfirm)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.Healthz -> when (event) {
        is UiEvent.SubmitOrigin -> state.copy(origin = event.origin, busy = Busy.Probing, error = null)
        UiEvent.ProbeOk -> state.push(Route.HealthzOk)
        UiEvent.ProbeFailed -> state.copy(busy = Busy.None, error = "连不上这个地址，检查地址和网络。")
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.HealthzOk -> when (event) {
        UiEvent.SubmitLogin -> state.push(Route.RemoteLogin)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.RemoteLogin -> when (event) {
        UiEvent.SubmitLogin -> state.copy(busy = Busy.LoggingIn, error = null)
        UiEvent.LoginOk -> state.toChat()
        UiEvent.LoginFailed -> state.copy(busy = Busy.None, error = "用户名或密码不对，再试一次。")
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed)
        UiEvent.Back -> state.pop()
        else -> state
    }

    // 本机走回环，请求失败基本是服务自己倒了：留在本屏贴字，让用户重试，别推去远程的失败页。
    Route.LocalLogin -> when (event) {
        UiEvent.SubmitLogin -> state.copy(busy = Busy.LoggingIn, error = null)
        UiEvent.LoginOk -> state.toChat()
        UiEvent.LoginFailed -> state.copy(busy = Busy.None, error = "用户名或密码不对，再试一次。")
        UiEvent.RequestFailed -> state.copy(busy = Busy.None, error = "连不上本机服务，检查服务是否在跑。")
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.RemoteDetail -> when (event) {
        UiEvent.Disconnect -> state.swap(Route.RemoteOffline)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    Route.RemoteOffline -> when (event) {
        UiEvent.Connect -> state.copy(busy = Busy.Connecting, error = null)
        UiEvent.ProbeOk -> state.swap(Route.RemoteDetail)
        UiEvent.AuthExpired -> state.push(Route.RemoteLogin)
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    Route.RemoteFailed -> when (event) {
        UiEvent.Reconnect -> state.copy(busy = Busy.Connecting, error = null)
        UiEvent.ProbeOk -> state.swap(Route.RemoteDetail)
        UiEvent.AuthExpired -> state.push(Route.RemoteLogin)
        UiEvent.OpenPicker -> state.push(Route.Picker).copy(firstUse = false)
        else -> state
    }

    Route.ServerAccounts -> when (event) {
        UiEvent.AddAccount -> state.push(Route.ServerAccountsAdd)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ServerAccountsAdd -> when (event) {
        UiEvent.CreateLocalAccount, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ServerBackups -> when (event) {
        is UiEvent.OpenBackup -> state.push(Route.BackupDetail).copy(backupId = event.id)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.BackupDetail -> when (event) {
        UiEvent.RestoreBackup -> state.push(Route.BackupRestoreConfirm)
        UiEvent.DeleteBackup -> state.push(Route.BackupDeleteConfirm)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.BackupRestoreConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        // 服务被重启，落回运行中。
        UiEvent.ConfirmDialog -> state.swap(Route.ServerLocal).copy(localRunning = true, backupId = null)
        else -> state
    }

    Route.BackupDeleteConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        UiEvent.ConfirmDialog -> state.swap(Route.ServerBackups).copy(backupId = null)
        else -> state
    }

    Route.ServerHost -> when (event) {
        UiEvent.SaveHost -> state.pop()
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.AccountManage -> when (event) {
        UiEvent.OpenUsername -> state.push(Route.AccountUsername)
        UiEvent.OpenPassword -> state.push(Route.AccountPassword)
        UiEvent.SwitchUser -> state.push(state.loginRoute())
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.AccountUsername -> when (event) {
        UiEvent.SubmitUsername, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.AccountPassword -> when (event) {
        UiEvent.SubmitPassword, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.DataManage -> when (event) {
        UiEvent.OpenApiKey -> state.push(Route.DataApiKey)
        UiEvent.OpenImport -> state.push(Route.DataImportConfirm)
        UiEvent.OpenDeleteAll -> state.push(Route.DataDeleteConfirm)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.DataApiKey -> when (event) {
        UiEvent.SubmitApiKey, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.DataDeleteConfirm, Route.DataImportConfirm -> when (event) {
        UiEvent.CancelDialog, UiEvent.ConfirmDialog -> state.pop()
        else -> state
    }

    Route.FontSize, Route.License -> when (event) {
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.AppearanceDialog, Route.LanguageDialog -> when (event) {
        UiEvent.ConfirmDialog, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ChatMenu -> when (event) {
        UiEvent.CopyText, UiEvent.SelectText, UiEvent.Regenerate, UiEvent.Speak, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ChatSelect -> when (event) {
        UiEvent.CopyText, UiEvent.SelectAll, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ChatHold -> when (event) {
        UiEvent.ReleaseSend -> state.pop()
        UiEvent.SlideToCancel -> state.swap(Route.ChatHoldCancel)
        else -> state
    }

    Route.ChatHoldCancel -> when (event) {
        UiEvent.SlideBack -> state.swap(Route.ChatHold)
        UiEvent.ReleaseCancel -> state.pop()
        else -> state
    }

    Route.SourceCard -> when (event) {
        UiEvent.OpenBrowse -> state.push(Route.ChatBrowse)
        UiEvent.Back -> state.pop()
        else -> state
    }

    Route.ChatBrowse -> when (event) {
        UiEvent.CloseBrowse, UiEvent.Back -> state.pop()
        else -> state
    }

    Route.LogoutConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        // 完全退出：清掉凭据和服务器选择，回到第一次用。
        UiEvent.ConfirmLogout -> UiState(route = Route.Launch, firstUse = true)
        else -> state
    }
}

private fun UiState.loginRoute(): Route =
    if (origin == null) Route.LocalLogin else Route.RemoteLogin

private fun UiState.push(route: Route): UiState =
    copy(route = route, stack = stack + this.route, busy = Busy.None, error = null)

private fun UiState.swap(route: Route): UiState =
    copy(route = route, busy = Busy.None, error = null)

private fun UiState.pop(): UiState =
    if (stack.isEmpty()) this
    else copy(route = stack.last(), stack = stack.dropLast(1), busy = Busy.None, error = null)

/**
 * 登录成功回聊天：如果登录页下面是聊天（会话过期那种），退回去，别把正在看的会话冲掉；
 * 否则落到空态。
 */
private fun UiState.toChat(): UiState {
    val index = stack.indexOfLast { it == Route.ChatMain || it == Route.ChatWelcome }
    return if (index >= 0) {
        copy(route = stack[index], stack = stack.subList(0, index).toList(), busy = Busy.None, error = null)
    } else {
        copy(route = Route.ChatWelcome, stack = emptyList(), busy = Busy.None, error = null)
    }
}
