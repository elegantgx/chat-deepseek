package com.elegantgx.deepseek.data.connection

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText

/**
 * 界面状态：一屏 + 它压着的来路。
 *
 * 只放「会让画面不同」的东西：当前屏、栈、首次使用、备份 id、本机服务在不在跑。
 * 表单里的实时文字、开关、滚动位置都不在这里——那些是界面自己的事，混进来就又变成
 * 「一坨」了。
 *
 * **没有 `origin` 字段**（2026-11-30 改）：服务器是 [Route] 的属性。本机屏是
 * [LocalRoute]，没有地方存地址；远程屏是 [RemoteRoute]，地址是必填参数。以前那个
 * 可空字段同时表示「本机」和「还没选」，把「本机屏 + 远程地址」变成了可构造的状态，
 * 真机上就串了台。现在这种状态写不出来。
 */
data class UiState(
    val route: Route = Route.Launch,
    /** 来路栈：`Back` 弹一个。只支持一层层退，没有「回到某屏」这种命令。 */
    val stack: List<Route> = emptyList(),
    /** 02 的两种画法：[true] 首次（无徽章、两个按钮），[false] 日常（有「当前」徽章）。 */
    val firstUse: Boolean = true,
    val backupId: String? = null,
    val localRunning: Boolean = false,
    val busy: Busy = Busy.None,
    /** 同屏红字：07 / 15 / 17 就是「原屏 + error」，不另占路由。 */
    val error: UiText? = null,
) {
    /** 当前屏站在哪台上；`null` 只可能是 01/02/03/14 这种「还没选」的屏。 */
    val server: Server? get() = route.server
}

/**
 * 进行中的动作。稿子定的规矩是**进行中不换屏**（04 的「正在初始化」就是本屏禁用按钮），
 * 所以它只改按钮，不改 [UiState.route]。
 */
enum class Busy {
    None,

    /**
     * 冷启动正在恢复。画面上不显示任何东西（走系统的启动图），
     * 因为这时候还不知道该画哪一屏——猜一个再跳走，只会闪一下。
     */
    Bootstrapping,
    Probing,
    Initializing,
    CreatingAccount,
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
 *
 * 这里**没有任何跨字段一致性维护**：服务器跟着屏走，不需要在转移出口再归一一次。
 * 换服务器那两条边会把来路栈清空（旧屏属于上一台，留着就是串台入口）。
 */
fun transition(state: UiState, event: UiEvent): UiState = when (val route = state.route) {
    Route.Launch -> when (event) {
        // 冷启动：先什么都不画，等执行器把「这台设备上有什么」查清楚再落屏。
        UiEvent.Boot -> state.copy(busy = Busy.Bootstrapping)
        UiEvent.BootedNoProfile -> state.copy(busy = Busy.None, firstUse = true)
        UiEvent.BootedNoCredential -> state.copy(busy = Busy.None, firstUse = false)
        // 冷启动是「从头来一遍」：来路栈一律丢掉。01 是根，留着旧栈只会在返回时
        // 落回上一次运行的屏（比如还挂着一台早就断开的远程）。
        UiEvent.BootedUninitialized -> state.rooted(Route.ServerUninit).copy(firstUse = true)
        is UiEvent.BootedNeedLogin -> state.toLogin(event.server).copy(
            firstUse = false,
            // 本机这条路里 serve 是 `bootLocal` 刚拉起来的（和 AuthExpired 同一个道理）。
            localRunning = if (event.server == Server.Local) true else state.localRunning,
        )
        is UiEvent.BootedAuthExpired ->
            // 本机这条路里 serve 是 `bootLocal` 刚拉起来的：本地凭据过期时服务其实在跑，
            // 不标上 localRunning，设置里会显示「服务已停止」，和事实对不上。
            state.toLogin(event.server).copy(
                firstUse = false,
                error = UiText.res(R.string.android_session_expired),
                localRunning = if (event.server == Server.Local) true else state.localRunning,
            )
        is UiEvent.BootedReady -> state.copy(
            route = Route.ChatWelcome(event.server),
            stack = emptyList(),
            firstUse = false,
            // 本机这条路里 serve 是 `bootLocal` 刚拉起来的：冷启动进聊天后，
            // 设置里的服务器行必须显示「运行中」（10），不能还写着已停止。
            localRunning = event.server == Server.Local,
            busy = Busy.None,
            error = null,
        )
        UiEvent.BootedServeFailed ->
            state.rooted(Route.ServerStopped).copy(
            error = UiText.res(R.string.android_serve_failed_storage),
        )
        // 05 的红色原因行是稿子的一部分；ipc 只报失败、不报阶段，给一句能行动的话。
        UiEvent.BootedIpcFailed -> state.rooted(Route.ServerFailed).copy(
            error = UiText.res(R.string.android_local_init_failed),
        )
        is UiEvent.BootedNetworkFailed -> when (val server = event.server) {
            Server.Local -> state.rooted(Route.ServerFailed).copy(
                error = UiText.res(R.string.android_local_init_failed),
            )
            is Server.Remote -> state.rooted(Route.RemoteFailed(server.origin))
        }
        UiEvent.OpenPicker -> state.push(Route.Picker(current = state.server)).copy(firstUse = true)
        else -> state
    }

    is Route.Picker -> when (event) {
        // 先起 ipc 探一次，结果由 IpcReady 带回来；探测期间留在本屏、按钮禁用。
        //
        // 换服务器是**硬重置**：来路栈整条清掉。旧屏属于上一台，留着它一路返回就会落回
        // 18 却写着「已连接」，而那时已经换到另一台（甚至已经断开）——这就是真机上
        // 「远程和本地串了」的来路。栈清空之后，返回退到 01，不会落回任何旧屏。
        // 来路只留 02 自己：本地那几屏（03/46/09/10）按返回回到选服务器，而不是直接弹到 01。
        UiEvent.PickLocal -> state.copy(
            busy = Busy.Probing,
            stack = listOf(Route.Picker(current = route.current)),
        )
        // 选远程就离开本机：`localRunning` 必须一起清掉。它是「本机 serve 在跑」这个事实，
        // 留着它会让人在设置里看到 10「服务运行中」，而服务其实已经被停掉了。
        // 留着 02 当来路：14 上按返回应该回到选服务器，而不是直接弹到 01。
        UiEvent.PickRemote -> state.swap(Route.Healthz).copy(
            localRunning = false,
            stack = listOf(Route.Picker(current = route.current)),
        )
        // IpcReady 是「本机」的事实：走到这里就是本机那几条链的结果。
        //
        // **先服务、后登录**（2026-11-30 真机踩到才改）：`serve` 是本机服务器的开关，登录是
        // 服务起来之后的事。以前把「登录了没」排在「服务在跑吗」前面，于是 46 在服务没起来时
        // 就出现，而 46 的登录动作还顺手把服务拉起来——两件事混成一步，顺序就反了。
        is UiEvent.IpcReady -> when {
            !event.initialized -> state.swap(Route.ServerUninit).copy(firstUse = true, localRunning = false)
            // 服务停着：先落 09，让用户决定启不启动。
            !event.serveRunning -> state.swap(Route.ServerStopped)
                .copy(firstUse = false, localRunning = false)
            // 服务在跑、磁盘上的会话还能用：这台拿来就能聊，别在服务器详情页停一下。
            event.sessionReady -> state.rooted(Route.ChatWelcome(Server.Local))
                .copy(firstUse = false, localRunning = true)
            // 服务在跑但没有可用会话：46 上那句「已连接」这时候才是真的。
            else -> state.push(Route.LocalLogin).copy(firstUse = false, localRunning = true)
        }
        UiEvent.IpcFailed -> state.swap(Route.ServerFailed).copy(
            error = UiText.res(R.string.android_local_init_failed),
        )
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerUninit -> when (event) {
        UiEvent.InitLocal -> state.swap(Route.ServerPreparing).copy(busy = Busy.Initializing)
        UiEvent.OpenPicker -> state.push(Route.Picker(current = Server.Local)).copy(firstUse = false)
        UiEvent.IpcFailed -> state.swap(Route.ServerFailed).copy(
            error = UiText.res(R.string.android_local_init_failed),
        )
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerPreparing -> when (event) {
        // 前两步（建目录、建库）跑完，第三步「创建本机账户」就是 06 那张表。
        UiEvent.InitFinished -> state.swap(Route.AccountCreate)
        // 05 的红色原因行（稿子 `.loop-note.is-danger`）：ipc 只回「初始化失败」，不报阶段，
        // 所以给一句能行动的话（检查存储空间），具体失败阶段见 05 的已知偏差。
        UiEvent.InitFailed -> state.swap(Route.ServerFailed).copy(
            error = UiText.res(R.string.android_local_init_failed),
        )
        // 04 的返回要等初始化落定：初始化现在有最短展示时长（几秒动画），期间按返回会
        // 排在初始化之后——那时已经落 06，再退一层就回到「未初始化」的 03，和事实矛盾。
        // 所以初始化进行中不响应返回，等它自己转场；空闲态仍可正常退。
        UiEvent.Back -> if (state.busy == Busy.Initializing) state else state.back()
        else -> state
    }

    Route.ServerFailed -> when (event) {
        // 重试也要挂上忙碌：05 直接 swap 到 04，不挂的话 04 上没有任何进度，
        // 用户只能对着「正在初始化」四干等，看不出到底有没有在跑。
        UiEvent.RetryInit -> state.swap(Route.ServerPreparing).copy(busy = Busy.Initializing)
        UiEvent.OpenPicker -> state.push(Route.Picker(current = Server.Local)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.AccountCreate -> when (event) {
        // 不在这里先跳 08：CreateOwner 还没跑完，失败回报必须落在本屏。
        // 以前乐观跳 08，AccountRejected 被 08 吞掉，失败也照样自动进 09。
        is UiEvent.SubmitAccount -> state.copy(busy = Busy.CreatingAccount, error = null)
        UiEvent.AccountCreated -> state.swap(Route.ServerReady)
        UiEvent.AccountRejected -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_account_create_failed),
        )
        is UiEvent.InputRejected -> state.copy(busy = Busy.None, error = event.message)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerReady -> when (event) {
        UiEvent.AutoAdvance -> state.swap(Route.ServerStopped)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerStopped -> when (event) {
        UiEvent.StartService -> state.copy(busy = Busy.Starting)
        // 09 的「启动服务」是进聊天的入口：聊天是根，来路（02）不要压在栈里——
        // 否则在聊天里按一次返回就弹回选服务器，和 11 是根的说法对不上。
        UiEvent.ServeStarted -> state.rooted(Route.ChatWelcome(Server.Local)).copy(localRunning = true)
        UiEvent.ServeFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_serve_failed_storage),
        )
        // ServeNeedLogin 只在 serve 已经起来后发出：底下这一屏应变成 10，而不是继续显示 09。
        // 否则用户从 46 按返回会落回「服务已停止」，服务其实在跑——这就是真机上看到的
        // 「薛定谔的服务」。
        UiEvent.ServeNeedLogin -> state.swap(Route.ServerLocal)
            .copy(localRunning = true)
            .push(Route.LocalLogin)
        UiEvent.OpenServerAccounts -> state.push(Route.ServerAccounts)
        UiEvent.OpenBackups -> state.push(Route.ServerBackups)
        UiEvent.OpenHost -> state.push(Route.ServerHost)
        UiEvent.OpenPicker -> state.push(Route.Picker(current = Server.Local)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerLocal -> when (event) {
        UiEvent.RestartService -> state.copy(busy = Busy.Restarting)
        UiEvent.StopService -> state.copy(busy = Busy.Stopping)
        // 10 上只有「重启」会走到 ServeStarted，重启不换页（稿子上就是留在本屏）。
        UiEvent.ServeStarted -> state.copy(busy = Busy.None, localRunning = true)
        UiEvent.ServeStopped -> state.swap(Route.ServerStopped).copy(localRunning = false)
        UiEvent.ServeFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_serve_failed_storage),
        )
        UiEvent.ServeNeedLogin -> state.push(Route.LocalLogin).copy(localRunning = true)
        UiEvent.OpenServerAccounts -> state.push(Route.ServerAccounts)
        UiEvent.OpenBackups -> state.push(Route.ServerBackups)
        UiEvent.OpenHost -> state.push(Route.ServerHost)
        UiEvent.OpenPicker -> state.push(Route.Picker(current = Server.Local)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    // 空态没有消息，所以长按/选中/来源卡/站内浏览都进不来，只能发第一条。
    is Route.ChatWelcome -> when (event) {
        UiEvent.OpenDrawer -> state.push(Route.ChatDrawer(state.requireServer))
        UiEvent.HoldToTalk -> state.push(Route.ChatHold(state.requireServer))
        UiEvent.NewChat -> state.swap(Route.ChatWelcome(state.requireServer))
        UiEvent.MessageSent -> state.swap(Route.ChatMain(state.requireServer))
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.RequestFailed -> state.requestFailed()
        else -> state
    }

    is Route.ChatMain -> when (event) {
        UiEvent.OpenDrawer -> state.push(Route.ChatDrawer(state.requireServer))
        // 37 顶栏的「开启新对话」（稿子上的铅笔图标）：清空当前会话回空态。
        // 以前这条边只在 11 上，抽屉里的「新建对话」（表外控件）按了只清 store、不换屏。
        UiEvent.NewChat -> state.swap(Route.ChatWelcome(state.requireServer))
        UiEvent.HoldToTalk -> state.push(Route.ChatHold(state.requireServer))
        // 这四条边都带着「哪条消息」：菜单/选中/来源卡/站内浏览都是 37 上的一次点击，
        // 目标由事件带进来、由路由记住，界面层不再另存一份选择。
        is UiEvent.LongPressMessage ->
            state.push(Route.ChatMenu(state.requireServer, event.messageId))
        is UiEvent.SelectText ->
            state.push(Route.ChatSelect(state.requireServer, event.messageId))
        is UiEvent.OpenSourceCard ->
            state.push(Route.SourceCard(state.requireServer, event.messageId, event.sourceIndex))
        is UiEvent.OpenBrowse ->
            state.push(Route.ChatBrowse(state.requireServer, event.url, event.title))
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.RequestFailed -> state.requestFailed()
        else -> state
    }

    is Route.ChatDrawer -> when (event) {
        UiEvent.OpenSession -> state.swap(Route.ChatMain(state.requireServer))
        // 抽屉里删掉**当前会话**之后回空态（会话操作，12 行上的「⋯」）。复用 NewChat
        // 而不新增事件：结果与「新建对话」完全一样（清掉活动会话、落 11），多一个事件只会多一处要维护。
        UiEvent.NewChat -> state.swap(Route.ChatWelcome(state.requireServer))
        UiEvent.OpenSettings -> state.push(Route.Settings(state.requireServer))
        UiEvent.CloseDrawer, UiEvent.Back -> state.back()
        else -> state
    }

    is Route.Settings -> when (event) {
        // 13 的「服务器」行按当前站在哪台上分叉：远程永远是详情页（18 已连接 / 19 已断开），
        // 本机则看在不在跑（10 / 09）。以前靠 origin 是不是空来判断，现在看类型。
        UiEvent.OpenServerDetail -> when (val server = state.server) {
            is Server.Remote -> state.push(Route.RemoteDetail(server.origin))
            // 本机（或还没选，防御性分支）：在跑就连 10，否则连 09。
            Server.Local, null ->
                if (state.localRunning) state.push(Route.ServerLocal) else state.push(Route.ServerStopped)
        }
        UiEvent.OpenAccountManage -> state.push(Route.AccountManage(state.requireServer))
        UiEvent.OpenDataManage -> state.push(Route.DataManage(state.requireServer))
        UiEvent.OpenLanguage -> state.push(Route.LanguageDialog(state.requireServer))
        UiEvent.OpenAppearance -> state.push(Route.AppearanceDialog(state.requireServer))
        UiEvent.OpenFontSize -> state.push(Route.FontSize(state.requireServer))
        UiEvent.OpenLicense -> state.push(Route.License(state.requireServer))
        UiEvent.Logout -> state.push(Route.LogoutConfirm(state.requireServer))
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.Healthz -> when (event) {
        // 地址只在输入框和事件里，本屏不存它：探活成功的那台由 [UiEvent.ProbeOk] 带回来。
        is UiEvent.SubmitOrigin -> state.copy(busy = Busy.Probing, error = null, localRunning = false)
        is UiEvent.ProbeOk -> state.push(Route.HealthzOk(event.origin)).copy(busy = Busy.None)
        UiEvent.ProbeFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_probe_failed),
        )
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.HealthzOk -> when (event) {
        is UiEvent.SubmitLogin -> state.push(Route.RemoteLogin(route.origin))
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.RemoteLogin -> when (event) {
        is UiEvent.SubmitLogin -> state.copy(busy = Busy.LoggingIn, error = null)
        UiEvent.LoginOk -> state.toChat()
        UiEvent.LoginFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_login_incorrect),
        )
        is UiEvent.InputRejected -> state.copy(busy = Busy.None, error = event.message)
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed(route.origin))
        UiEvent.Back -> state.back()
        else -> state
    }

    // 本机走回环，请求失败基本是服务自己倒了：留在本屏贴字，让用户重试，别推去远程的失败页。
    Route.LocalLogin -> when (event) {
        is UiEvent.SubmitLogin -> state.copy(busy = Busy.LoggingIn, error = null)
        UiEvent.LoginOk -> state.toChat()
        UiEvent.LoginFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_login_incorrect),
        )
        is UiEvent.InputRejected -> state.copy(busy = Busy.None, error = event.message)
        UiEvent.RequestFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_local_service_unreachable),
        )
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.RemoteDetail -> when (event) {
        UiEvent.Disconnect -> state.swap(Route.RemoteOffline(route.origin))
        UiEvent.OpenPicker -> state.push(Route.Picker(current = state.server)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.RemoteOffline -> when (event) {
        // 19 上「连接」要知道连哪儿。地址是这一屏的构造参数，没有「丢了」这种情况。
        UiEvent.Connect -> state.copy(busy = Busy.Connecting, error = null)
        // 「连接」= 用档案里已存的凭据恢复会话（与 45 的「重连」同一套事实）：
        // 恢复成功落 18（地址/账户立刻有值），凭据没了去 16，网络失败留在 19 可再点。
        // 以前这里只探 `/healthz` 就直接换 18：屏上写着「已连接」，但 `_info`/store 都是空的
        //（用户名、头像、分组、偏好全丢），杀进程重启走冷启动才恢复正常。
        is UiEvent.BootedReady -> state.swap(Route.RemoteDetail(route.origin)).copy(busy = Busy.None)
        is UiEvent.BootedNeedLogin -> state.push(Route.RemoteLogin(route.origin)).copy(firstUse = false)
        is UiEvent.BootedAuthExpired -> state.push(Route.RemoteLogin(route.origin)).copy(
            firstUse = false,
            error = UiText.res(R.string.android_session_expired),
        )
        is UiEvent.BootedNetworkFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_remote_unreachable),
        )
        UiEvent.AuthExpired -> state.push(Route.RemoteLogin(route.origin))
        UiEvent.RequestFailed -> state.swap(Route.RemoteFailed(route.origin))
        UiEvent.OpenPicker -> state.push(Route.Picker(current = state.server)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.RemoteFailed -> when (event) {
        UiEvent.Reconnect -> state.copy(busy = Busy.Connecting, error = null)
        // 「重连」的结果复用冷启动的四种事实：恢复成功就直接进聊天，不再路过 18「已连接」。
        is UiEvent.BootedReady -> state.toChat()
        is UiEvent.BootedNeedLogin -> state.push(Route.RemoteLogin(route.origin)).copy(firstUse = false)
        is UiEvent.BootedAuthExpired -> state.push(Route.RemoteLogin(route.origin)).copy(
            firstUse = false,
            error = UiText.res(R.string.android_session_expired),
        )
        is UiEvent.BootedNetworkFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_remote_still_unreachable),
        )
        is UiEvent.ProbeOk -> state.swap(Route.RemoteDetail(event.origin)).copy(busy = Busy.None)
        // 探活失败也要落下忙碌态（同 19 的理由）：否则 45 上点「重连」会一直转圈。
        UiEvent.ProbeFailed -> state.copy(
            busy = Busy.None,
            error = UiText.res(R.string.android_remote_unreachable),
        )
        UiEvent.AuthExpired -> state.push(Route.RemoteLogin(route.origin))
        UiEvent.OpenPicker -> state.push(Route.Picker(current = state.server)).copy(firstUse = false)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerAccounts -> when (event) {
        UiEvent.AddAccount -> state.push(Route.ServerAccountsAdd)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerAccountsAdd -> when (event) {
        UiEvent.CreateLocalAccount -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.ServerBackups -> when (event) {
        is UiEvent.OpenBackup -> state.push(Route.BackupDetail).copy(backupId = event.id)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.BackupDetail -> when (event) {
        UiEvent.RestoreBackup -> state.push(Route.BackupRestoreConfirm)
        UiEvent.DeleteBackup -> state.push(Route.BackupDeleteConfirm)
        UiEvent.Back -> state.back()
        else -> state
    }

    Route.BackupRestoreConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        // 弹窗也能用返回键关掉：只有「取消」能关的弹窗，返回键按下去就是没反应。
        UiEvent.Back -> state.back()
        // 服务被重启，落回运行中。
        UiEvent.ConfirmDialog -> state.swap(Route.ServerLocal).copy(localRunning = true, backupId = null)
        // 恢复成功但磁盘上的 cookie 已经不认了：服务在跑，去 46 重新登录，别停在 10 假装能聊。
        UiEvent.ServeNeedLogin -> state.rooted(Route.ServerLocal)
            .copy(localRunning = true)
            .push(Route.LocalLogin)
        // 恢复失败分两种现场：服务还在（例如 IPC 报「服务运行中，恢复已暂停」）就留在 24 贴字；
        // 已经停了就落 09，让用户能看见「服务已停止」并手动启动。
        is UiEvent.BackupRestoreFailed ->
            if (event.serviceRunning) {
                state.copy(error = event.message)
            } else {
                state.swap(Route.ServerStopped).copy(localRunning = false, error = event.message)
            }
        else -> state
    }

    Route.BackupDeleteConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        UiEvent.Back -> state.back()
        UiEvent.ConfirmDialog -> state.swap(Route.ServerBackups).copy(backupId = null)
        else -> state
    }

    Route.ServerHost -> when (event) {
        UiEvent.SaveHost -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.AccountManage -> when (event) {
        // 这一组屏都会发 /api/v1：401 的统一后果是回登录页（产品文档 §8.1 的不变量）。
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.OpenUsername -> state.push(Route.AccountUsername(state.requireServer))
        UiEvent.OpenPassword -> state.push(Route.AccountPassword(state.requireServer))
        UiEvent.SwitchUser -> state.push(loginRoute(state.requireServer))
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.AccountUsername -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.SubmitUsername -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.AccountPassword -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.SubmitPassword -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.DataManage -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.OpenApiKey -> state.push(Route.DataApiKey(state.requireServer))
        UiEvent.OpenImport -> state.push(Route.DataImportConfirm(state.requireServer))
        UiEvent.OpenDeleteAll -> state.push(Route.DataDeleteConfirm(state.requireServer))
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.DataApiKey -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.SubmitApiKey -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.DataDeleteConfirm, is Route.DataImportConfirm -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.CancelDialog, UiEvent.ConfirmDialog -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.FontSize, is Route.License -> when (event) {
        // License 是纯文本，不会发请求；这里挂 401 只是让这一组的出口保持一致。
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.AppearanceDialog, is Route.LanguageDialog -> when (event) {
        UiEvent.AuthExpired -> state.push(loginRoute(state.requireServer))
        UiEvent.CancelDialog, UiEvent.ConfirmDialog -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.ChatMenu -> when (event) {
        // 菜单里的「选择文本」是进 39，不是回 37：用 swap 替换掉 38，这样 39 的返回
        // 直接落回 37（出口表里 38/39 的终点都是 37），栈里不会留一张已经过期的浮卡。
        is UiEvent.SelectText -> state.swap(Route.ChatSelect(route.server, route.messageId))
        UiEvent.CopyText, UiEvent.Regenerate, UiEvent.Speak -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.ChatSelect -> when (event) {
        UiEvent.CopyText, UiEvent.SelectAll -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.ChatHold -> when (event) {
        UiEvent.ReleaseSend -> state.pop()
        UiEvent.SlideToCancel -> state.swap(Route.ChatHoldCancel(state.requireServer))
        // 退到后台时取消录音没有「上滑」这个动作（见 ChatScreen 的 ON_STOP）；
        // 允许直接在录音中落回聊天，否则路由会卡在 40 的浮层上。
        UiEvent.ReleaseCancel -> state.pop()
        else -> state
    }

    is Route.ChatHoldCancel -> when (event) {
        UiEvent.SlideBack -> state.swap(Route.ChatHold(state.requireServer))
        UiEvent.ReleaseCancel -> state.pop()
        else -> state
    }

    is Route.SourceCard -> when (event) {
        // 点某一条来源就在 App 里打开它（42 → 43）；地址与标题由被点的那一条带上来。
        is UiEvent.OpenBrowse ->
            state.push(Route.ChatBrowse(route.server, event.url, event.title))
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.ChatBrowse -> when (event) {
        UiEvent.CloseBrowse -> state.pop()
        UiEvent.Back -> state.back()
        else -> state
    }

    is Route.LogoutConfirm -> when (event) {
        UiEvent.CancelDialog -> state.pop()
        // 完全退出：清掉凭据和服务器选择，回到 01。但**不是**第一次用——
        // 数据目录和档案都还在，firstUse 只表示「这台设备上还从没有过本机数据」。
        UiEvent.ConfirmLogout -> UiState(route = Route.Launch, firstUse = false)
        else -> state
    }
}

/**
 * 通用屏一定带着服务器，取不到只可能是移表把「还没选」的屏当成了聊天/设置屏。
 *
 * 这里**直接抛**而不是退回本机：悄悄按本机走正是串台的来源，宁可让测试立刻炸出来。
 */
private val UiState.requireServer: Server
    get() = route.server ?: error("${route.label()} 不属于任何服务器，转移表写错了")

/** 登录页：本机与远程的区别只有这一个事实，所以由服务器类型决定去哪一屏。 */
private fun loginRoute(server: Server): Route = when (server) {
    Server.Local -> Route.LocalLogin
    is Server.Remote -> Route.RemoteLogin(server.origin)
}

/** 冷启动落到登录页。 */
private fun UiState.toLogin(server: Server): UiState =
    rooted(loginRoute(server)).copy(localRunning = server == Server.Local && localRunning)

/**
 * 聊天里请求失败：远程落 45（那一屏专门讲「连不上」），本机留在原屏贴字。
 *
 * 本机失败还推 45 是错的：45 的「重连」要一个远程地址，本机根本没有。
 * 现在不需要判断「origin 是不是空」，看类型即可。
 */
private fun UiState.requestFailed(): UiState = when (val server = server) {
    is Server.Remote -> swap(Route.RemoteFailed(server.origin))
    Server.Local -> copy(
                busy = Busy.None,
                error = UiText.res(R.string.android_local_service_unreachable),
            )
    null -> this
}

/**
 * 登录成功回聊天：如果登录页下面是聊天（会话过期那种），退回去，别把正在看的会话冲掉；
 * 否则落到空态。
 */
private fun UiState.toChat(): UiState {
    val server = route.server ?: return this
    val index = stack.indexOfLast { it is Route.ChatMain || it is Route.ChatWelcome }
    return if (index >= 0) {
        copy(
            route = stack[index].withServer(server),
            stack = stack.subList(0, index).toList(),
            busy = Busy.None,
            error = null,
        )
    } else {
        copy(route = Route.ChatWelcome(server), stack = emptyList(), busy = Busy.None, error = null)
    }
}

/** 退回来的聊天屏必须换上当前服务器：登录之后服务器才是确定的。 */
private fun Route.withServer(server: Server): Route = when (this) {
    is Route.ChatMain -> Route.ChatMain(server)
    is Route.ChatWelcome -> Route.ChatWelcome(server)
    else -> this
}

/**
 * 任何非根屏幕的「返回」。
 *
 * 有来路就弹一层；**栈是空的**说明这一屏是冷启动直接落的（02/13 那种一定有来路），
 * 退无可退，或刚换过服务器（换服务器会清栈），回 01 让用户重新选——原地不动就是
 * 「点了没反应」。
 */
private fun UiState.back(): UiState =
    if (stack.isNotEmpty()) {
        pop()
    } else {
        UiState(route = Route.Launch, firstUse = false, localRunning = localRunning)
    }

private fun UiState.push(route: Route): UiState =
    copy(route = route, stack = stack + this.route, busy = Busy.None, error = null)

private fun UiState.swap(route: Route): UiState =
    copy(route = route, busy = Busy.None, error = null)

/** 冷启动落屏：和 [swap] 一样，但**不保留来路**——01 是根，旧栈属于上一次运行。 */
private fun UiState.rooted(route: Route): UiState =
    copy(route = route, stack = emptyList(), busy = Busy.None, error = null)

private fun UiState.pop(): UiState =
    if (stack.isEmpty()) this
    else copy(route = stack.last(), stack = stack.dropLast(1), busy = Busy.None, error = null)
