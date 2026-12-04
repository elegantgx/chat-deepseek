package com.elegantgx.deepseek.data.connection

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 逐行照 `docs/android-product.md` §8.1 的出口表断言。
 *
 * 两个方向都要：表里有的边必须走通（[出口表逐行成立]），表外的任何「状态 × 事件」
 * 必须原样返回（[表外的事件一律原样返回]）。后者才是防 if 地狱的那一半——漏写的行为
 * 会以「多了条边」的形式红出来。
 *
 * 服务器现在跟着屏走（[Route.server]），所以每行不再有「origin 该不该是空」这种断言，
 * 只剩「去哪一屏」和「这一屏带着哪台」。比较用 [Route.label]，载荷由各行的 `check` 单独断言。
 */
/** 输入被拒的本地文案（用例只关心「事件原样进 UiState.error」，不关心具体措辞）。 */
private val HOST_MISSING = UiText.res(R.string.android_origin_no_host, "url" to "https://x")
private val BACKUP_Failed = UiText.raw("归档损坏")

class ConnectionMachineTest {
    /** 「这一屏 × 这一类事件」在表里有没有被断言过。按**类**记，不按载荷：同屏不同服务器是同一条边。 */
    private val handled = mutableSetOf<Pair<Class<*>, Class<*>>>()

    private fun edge(from: UiState, event: UiEvent, to: Route? = null, check: (UiState) -> Unit = {}) {
        handled += from.route.javaClass to event.javaClass
        val next = transition(from, event)
        if (to != null) {
            assertEquals(
                to.label(),
                next.route.label(),
                "${from.route} + $event 应到 ${to.label()}，实际 ${next.route.label()}",
            )
        }
        check(next)
    }

    private fun allRows() {
        // ---------- 01 / 02 ----------
        var s = UiState(route = Route.Launch)
        edge(s, UiEvent.OpenPicker, Route.Picker(null)) {
            assertEquals(listOf<Route>(Route.Launch), it.stack)
        }

        // 冷启动：先用一个「正在恢复」的忙碌态挡住画面，再按查到的实情落屏。
        s = UiState(route = Route.Launch)
        edge(s, UiEvent.Boot) { assertEquals(Busy.Bootstrapping, it.busy) }
        edge(s, UiEvent.BootedNoProfile, Route.Launch) {
            assertEquals(Busy.None, it.busy)
            assertEquals(true, it.firstUse)
        }
        edge(s, UiEvent.BootedNoCredential, Route.Launch) { assertEquals(false, it.firstUse) }
        edge(s, UiEvent.BootedUninitialized, Route.ServerUninit) { assertEquals(true, it.firstUse) }
        edge(s, UiEvent.BootedNeedLogin(Server.Local), Route.LocalLogin) {
            assertEquals(Server.Local, it.server)
            // 本机凭据可能刚被登出清掉，但 serve 是 bootLocal 起来后才得出这个结论的。
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.BootedNeedLogin(Server.Remote(REMOTE)), Route.RemoteLogin(REMOTE)) {
            assertEquals(Server.Remote(REMOTE), it.server)
            assertEquals(false, it.firstUse)
        }
        edge(s, UiEvent.BootedAuthExpired(Server.Local), Route.LocalLogin) {
            assertNotNull(it.error)
            // 本机凭据过期是 bootLocal 起完 serve 之后的结论，服务确实在跑。
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.BootedReady(Server.Local), Route.ChatWelcome(Server.Local)) {
            assertEquals(Busy.None, it.busy)
            assertEquals(false, it.firstUse)
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.BootedReady(Server.Remote(REMOTE)), Route.ChatWelcome(Server.Remote(REMOTE))) {
            assertEquals(Server.Remote(REMOTE), it.server)
            assertEquals(false, it.localRunning)
        }
        edge(s, UiEvent.BootedServeFailed, Route.ServerStopped) { assertNotNull(it.error) }
        edge(s, UiEvent.BootedIpcFailed, Route.ServerFailed)
        edge(s, UiEvent.BootedNetworkFailed(Server.Local), Route.ServerFailed)
        edge(s, UiEvent.BootedNetworkFailed(Server.Remote(REMOTE)), Route.RemoteFailed(REMOTE)) {
            assertEquals(Server.Remote(REMOTE), it.server)
        }

        s = UiState(route = Route.Picker(current = null), stack = listOf(Route.Launch), firstUse = false)
        edge(s, UiEvent.PickLocal) {
            assertEquals(Busy.Probing, it.busy)
            // 换服务器是硬重置：来路整条清掉，只留 02 自己（本地那几屏按返回到这里）。
            assertEquals(listOf<Route>(Route.Picker(current = null)), it.stack)
        }
        edge(s, UiEvent.PickRemote, Route.Healthz) {
            assertEquals(listOf<Route>(Route.Picker(current = null)), it.stack)
        }
        // 本机在跑时选远程：这个事实必须被清掉，否则设置里会显示「服务运行中」。
        edge(s.copy(localRunning = true), UiEvent.PickRemote, Route.Healthz) {
            assertEquals(false, it.localRunning)
        }
        // 从远程切回本机：整条来路（远程专属屏 + 通用屏）一起清掉。
        s = UiState(
            route = Route.Picker(current = Server.Remote(REMOTE)),
            stack = listOf(Route.ChatWelcome(Server.Remote(REMOTE)), Route.RemoteDetail(REMOTE)),
        )
        edge(s, UiEvent.PickLocal, Route.Picker(current = Server.Remote(REMOTE))) {
            assertEquals(listOf<Route>(Route.Picker(current = Server.Remote(REMOTE))), it.stack)
            assertEquals(Busy.Probing, it.busy)
        }
        // 反过来：本机专属屏在选远程时也一起清掉。
        s = UiState(route = Route.Picker(current = Server.Local), stack = listOf(Route.ChatWelcome(Server.Local), Route.ServerStopped))
        edge(s, UiEvent.PickRemote, Route.Healthz) {
            assertEquals(listOf<Route>(Route.Picker(current = Server.Local)), it.stack)
        }
        // IpcReady 是「本机」的事实：先看服务，再看会话。
        s = UiState(route = Route.Picker(current = Server.Remote(REMOTE)), stack = listOf(Route.Launch))
        edge(s, UiEvent.IpcReady(initialized = true, sessionReady = false, serveRunning = false), Route.ServerStopped) {
            assertEquals(Server.Local, it.server)
            assertEquals(false, it.localRunning)
        }

        s = UiState(route = Route.Picker(current = null), stack = listOf(Route.Launch), firstUse = false)
        edge(s, UiEvent.IpcReady(initialized = false, sessionReady = false, serveRunning = false), Route.ServerUninit)
        // 服务停着：不论磁盘上有没有能用的会话，都先落 09 让用户决定启不启动。
        // 46 的稿子写着「已连接」，服务没起来时出现那一屏就是顺序反了。
        edge(s, UiEvent.IpcReady(initialized = true, sessionReady = false, serveRunning = false), Route.ServerStopped) {
            assertEquals(false, it.localRunning)
        }
        edge(s, UiEvent.IpcReady(initialized = true, sessionReady = true, serveRunning = false), Route.ServerStopped)
        // 服务在跑但会话不能用了：46 的「已连接」这才成立。
        edge(s, UiEvent.IpcReady(initialized = true, sessionReady = false, serveRunning = true), Route.LocalLogin) {
            assertEquals(true, it.localRunning)
        }
        // 服务在跑、磁盘上的会话还能用：直接进聊天（聊天是根，返回不落回 02）。
        edge(s, UiEvent.IpcReady(initialized = true, sessionReady = true, serveRunning = true), Route.ChatWelcome(Server.Local)) {
            assertEquals(true, it.localRunning)
            assertEquals(false, it.firstUse)
            assertTrue(it.stack.isEmpty())
        }
        edge(s, UiEvent.IpcFailed, Route.ServerFailed)
        edge(s, UiEvent.Back, Route.Launch)

        // ---------- 03 / 04 / 05 / 06 / 08 ----------
        s = UiState(route = Route.ServerUninit, stack = listOf(Route.Launch))
        edge(s, UiEvent.InitLocal, Route.ServerPreparing) { assertEquals(Busy.Initializing, it.busy) }
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Local)) { assertEquals(false, it.firstUse) }
        edge(s, UiEvent.IpcFailed, Route.ServerFailed)
        edge(s, UiEvent.Back, Route.Launch)

        s = UiState(route = Route.ServerPreparing, stack = listOf(Route.Launch))
        edge(s, UiEvent.InitFinished, Route.AccountCreate)
        edge(s, UiEvent.InitFailed, Route.ServerFailed)
        edge(s, UiEvent.Back, Route.Launch)

        s = UiState(route = Route.ServerFailed, stack = listOf(Route.Launch, Route.ServerUninit))
        edge(s, UiEvent.RetryInit, Route.ServerPreparing) { assertEquals(Busy.Initializing, it.busy) }
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Local))
        edge(s, UiEvent.Back, Route.ServerUninit)

        s = UiState(route = Route.AccountCreate, stack = listOf(Route.Launch))
        // 提交后留在 06 等结果：先跳 08 会把失败回报吞掉。
        edge(s, UiEvent.SubmitAccount("owner", "pw"), Route.AccountCreate) {
            assertEquals(Busy.CreatingAccount, it.busy)
        }
        edge(s, UiEvent.AccountCreated, Route.ServerReady)
        edge(s, UiEvent.AccountRejected) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.InputRejected(UiText.res(R.string.android_username_empty))) {
            assertEquals(Busy.None, it.busy)
            assertEquals(UiText.res(R.string.android_username_empty), it.error)
        }
        edge(s, UiEvent.Back, Route.Launch)

        s = UiState(route = Route.ServerReady, stack = listOf(Route.Launch))
        edge(s, UiEvent.AutoAdvance, Route.ServerStopped)
        edge(s, UiEvent.Back, Route.Launch)

        // ---------- 09 / 10 ----------
        s = UiState(route = Route.ServerStopped, stack = listOf(Route.ChatWelcome(Server.Local)))
        edge(s, UiEvent.StartService) { assertEquals(Busy.Starting, it.busy) }
        edge(s, UiEvent.ServeStarted, Route.ChatWelcome(Server.Local)) {
            assertEquals(true, it.localRunning)
            // 聊天是根：进来之后栈是空的，返回不会弹回选服务器。
            assertTrue(it.stack.isEmpty())
        }
        // 服务起来了但数据面没有登录态：去 46 补一次登录，不能假装连上了。
        // 底下的 09 必须换成 10：serve 已经在跑，从 46 返回不能落回「服务已停止」。
        edge(s, UiEvent.ServeNeedLogin, Route.LocalLogin) {
            assertEquals(true, it.localRunning)
            assertEquals(listOf<Route>(Route.ChatWelcome(Server.Local), Route.ServerLocal), it.stack)
        }
        edge(s, UiEvent.ServeFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.OpenServerAccounts, Route.ServerAccounts)
        edge(s, UiEvent.OpenBackups, Route.ServerBackups)
        edge(s, UiEvent.OpenHost, Route.ServerHost)
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Local))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Local))

        s = UiState(route = Route.ServerLocal, stack = listOf(Route.ChatWelcome(Server.Local)), localRunning = true)
        edge(s, UiEvent.RestartService) { assertEquals(Busy.Restarting, it.busy) }
        edge(s, UiEvent.StopService) { assertEquals(Busy.Stopping, it.busy) }
        edge(s.copy(busy = Busy.Restarting), UiEvent.ServeStarted, Route.ServerLocal) {
            assertEquals(Busy.None, it.busy)
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.ServeStopped, Route.ServerStopped) { assertEquals(false, it.localRunning) }
        edge(s, UiEvent.ServeNeedLogin, Route.LocalLogin) {
            assertEquals(true, it.localRunning)
            assertEquals(listOf<Route>(Route.ChatWelcome(Server.Local), Route.ServerLocal), it.stack)
        }
        edge(s, UiEvent.ServeFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.OpenServerAccounts, Route.ServerAccounts)
        edge(s, UiEvent.OpenBackups, Route.ServerBackups)
        edge(s, UiEvent.OpenHost, Route.ServerHost)
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Local))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Local))

        // ---------- 11 / 12 / 13 ----------
        s = UiState(route = Route.ChatWelcome(Server.Local), stack = emptyList())
        edge(s, UiEvent.OpenDrawer, Route.ChatDrawer(Server.Local))
        edge(s, UiEvent.HoldToTalk, Route.ChatHold(Server.Local))
        edge(s, UiEvent.NewChat, Route.ChatWelcome(Server.Local))
        edge(s, UiEvent.MessageSent, Route.ChatMain(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)
        val remoteChat = s.copy(route = Route.ChatWelcome(Server.Remote(REMOTE)))
        edge(remoteChat, UiEvent.AuthExpired, Route.RemoteLogin(REMOTE))
        edge(remoteChat, UiEvent.RequestFailed, Route.RemoteFailed(REMOTE))
        // 本机失败不推 45（那一屏的重连要远程地址），留在原屏贴字。
        edge(s, UiEvent.RequestFailed, Route.ChatWelcome(Server.Local)) { assertNotNull(it.error) }

        s = UiState(route = Route.ChatDrawer(Server.Local), stack = listOf(Route.ChatWelcome(Server.Local)))
        edge(s, UiEvent.OpenSession, Route.ChatMain(Server.Local))
        // 抽屉里删掉当前会话后回空态：路由必须一起换，否则会停在 37 却没有活动会话。
        edge(s, UiEvent.NewChat, Route.ChatWelcome(Server.Local))
        edge(s, UiEvent.OpenSettings, Route.Settings(Server.Local))
        edge(s, UiEvent.CloseDrawer, Route.ChatWelcome(Server.Local))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Local))

        s = UiState(route = Route.Settings(Server.Local), stack = listOf(Route.ChatWelcome(Server.Local)))
        edge(s, UiEvent.OpenServerDetail, Route.ServerStopped)
        edge(s.copy(localRunning = true), UiEvent.OpenServerDetail, Route.ServerLocal)
        // 在远程上打开「服务器」行：连的是那台的详情，不是本机。
        edge(
            s.copy(route = Route.Settings(Server.Remote(REMOTE))),
            UiEvent.OpenServerDetail,
            Route.RemoteDetail(REMOTE),
        )
        edge(s, UiEvent.OpenAccountManage, Route.AccountManage(Server.Local))
        edge(s, UiEvent.OpenDataManage, Route.DataManage(Server.Local))
        edge(s, UiEvent.OpenLanguage, Route.LanguageDialog(Server.Local))
        edge(s, UiEvent.OpenAppearance, Route.AppearanceDialog(Server.Local))
        edge(s, UiEvent.OpenFontSize, Route.FontSize(Server.Local))
        edge(s, UiEvent.OpenLicense, Route.License(Server.Local))
        edge(s, UiEvent.Logout, Route.LogoutConfirm(Server.Local))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Local))

        // ---------- 37–43 ----------
        s = UiState(route = Route.ChatMain(Server.Local), stack = emptyList())
        // 37 顶栏的「开启新对话」：回空态，和 11 上的同名动作一致。
        edge(s, UiEvent.NewChat, Route.ChatWelcome(Server.Local))
        edge(s, UiEvent.LongPressMessage(MSG), Route.ChatMenu(Server.Local, MSG)) {
            // 菜单认的是「哪条消息」：载荷跟着路由走，界面层不再另存一份选择。
            assertEquals(Route.ChatMenu(Server.Local, MSG), it.route)
        }
        edge(s, UiEvent.SelectText(MSG), Route.ChatSelect(Server.Local, MSG))
        edge(s, UiEvent.HoldToTalk, Route.ChatHold(Server.Local))
        edge(s, UiEvent.OpenSourceCard(MSG), Route.SourceCard(Server.Local, MSG)) {
            assertEquals(Route.SourceCard(Server.Local, MSG), it.route)
        }
        // 正文角标点进来时只显示被点的那一条：编号是路由的载荷，界面不另存选择。
        edge(s, UiEvent.OpenSourceCard(MSG, 3), Route.SourceCard(Server.Local, MSG, 3)) {
            assertEquals(Route.SourceCard(Server.Local, MSG, 3), it.route)
        }
        edge(s, UiEvent.OpenBrowse(PAGE_URL, PAGE_TITLE), Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE)) {
            assertEquals(Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE), it.route)
        }
        edge(s, UiEvent.OpenDrawer, Route.ChatDrawer(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)
        edge(
            s.copy(route = Route.ChatMain(Server.Remote(REMOTE))),
            UiEvent.RequestFailed,
            Route.RemoteFailed(REMOTE),
        )
        edge(s, UiEvent.RequestFailed, Route.ChatMain(Server.Local)) { assertNotNull(it.error) }

        s = UiState(route = Route.ChatMenu(Server.Local, MSG), stack = listOf(Route.ChatMain(Server.Local)))
        edge(s, UiEvent.CopyText, Route.ChatMain(Server.Local))
        // 38 的「选择文本」用 swap 把菜单换成 39：返回直接落回 37（出口表里两者终点都是 37），
        // 栈里不会留一张已经关掉的浮卡。
        edge(s, UiEvent.SelectText(MSG), Route.ChatSelect(Server.Local, MSG)) {
            assertEquals(listOf<Route>(Route.ChatMain(Server.Local)), it.stack)
        }
        edge(s, UiEvent.Regenerate, Route.ChatMain(Server.Local))
        edge(s, UiEvent.Speak, Route.ChatMain(Server.Local))
        edge(s, UiEvent.Back, Route.ChatMain(Server.Local))

        s = UiState(route = Route.ChatSelect(Server.Local, MSG), stack = listOf(Route.ChatMain(Server.Local)))
        edge(s, UiEvent.CopyText, Route.ChatMain(Server.Local))
        edge(s, UiEvent.SelectAll, Route.ChatMain(Server.Local))
        edge(s, UiEvent.Back, Route.ChatMain(Server.Local))

        s = UiState(route = Route.ChatHold(Server.Local), stack = listOf(Route.ChatMain(Server.Local)))
        edge(s, UiEvent.ReleaseSend, Route.ChatMain(Server.Local))
        edge(s, UiEvent.SlideToCancel, Route.ChatHoldCancel(Server.Local))
        // 录音中退到后台直接取消：没有上滑动作，必须也能落回聊天，不能卡在 40。
        edge(s, UiEvent.ReleaseCancel, Route.ChatMain(Server.Local))

        s = UiState(route = Route.ChatHoldCancel(Server.Local), stack = listOf(Route.ChatMain(Server.Local)))
        edge(s, UiEvent.SlideBack, Route.ChatHold(Server.Local))
        edge(s, UiEvent.ReleaseCancel, Route.ChatMain(Server.Local))

        s = UiState(route = Route.SourceCard(Server.Local, MSG), stack = listOf(Route.ChatMain(Server.Local)))
        // 42 → 43：地址与标题由被点的那一条带上来，不在 43 里再查一遍来源表。
        edge(s, UiEvent.OpenBrowse(PAGE_URL, PAGE_TITLE), Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE)) {
            assertEquals(Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE), it.route)
        }
        edge(s, UiEvent.Back, Route.ChatMain(Server.Local))

        s = UiState(
            route = Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE),
            stack = listOf(Route.ChatMain(Server.Local), Route.SourceCard(Server.Local, MSG)),
        )
        edge(s, UiEvent.CloseBrowse, Route.SourceCard(Server.Local, MSG))
        edge(s, UiEvent.Back, Route.SourceCard(Server.Local, MSG))

        // ---------- 14 / 44 / 16 / 46 / 18 / 19 / 45 ----------
        s = UiState(route = Route.Healthz, stack = listOf(Route.Picker(current = null)))
        edge(s, UiEvent.SubmitOrigin(REMOTE)) {
            // 地址不进状态：14 只在探测期间挂着忙碌，地址跟着命令和成功事件走。
            assertEquals(Busy.Probing, it.busy)
            assertNull(it.error)
            assertNull(it.server)
        }
        edge(s, UiEvent.ProbeOk(REMOTE), Route.HealthzOk(REMOTE))
        edge(s, UiEvent.ProbeFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.Back, Route.Picker(null))

        s = UiState(route = Route.HealthzOk(REMOTE), stack = listOf(Route.Picker(current = null), Route.Healthz))
        edge(s, UiEvent.SubmitLogin("u", "p"), Route.RemoteLogin(REMOTE))
        edge(s, UiEvent.Back, Route.Healthz)

        s = UiState(
            route = Route.RemoteLogin(REMOTE),
            stack = listOf(Route.ChatMain(Server.Remote(REMOTE))),
        )
        edge(s, UiEvent.SubmitLogin("u", "p")) {
            assertEquals(Busy.LoggingIn, it.busy)
            assertNull(it.error)
        }
        edge(s, UiEvent.InputRejected(HOST_MISSING)) {
            assertEquals(Busy.None, it.busy)
            assertEquals(HOST_MISSING, it.error)
        }
        // 登录页下面是聊天（会话过期那种）：退回去，别把正在看的会话冲掉。
        edge(s, UiEvent.LoginOk, Route.ChatMain(Server.Remote(REMOTE))) {
            assertEquals(emptyList<Route>(), it.stack)
        }
        edge(s, UiEvent.LoginFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed(REMOTE))
        edge(s, UiEvent.Back, Route.ChatMain(Server.Remote(REMOTE)))

        s = UiState(route = Route.LocalLogin, stack = listOf(Route.ChatWelcome(Server.Local)))
        edge(s, UiEvent.SubmitLogin("u", "p")) { assertEquals(Busy.LoggingIn, it.busy) }
        edge(s, UiEvent.InputRejected(UiText.res(R.string.android_username_empty))) {
            assertEquals(UiText.res(R.string.android_username_empty), it.error)
        }
        edge(s, UiEvent.RequestFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.LoginOk, Route.ChatWelcome(Server.Local))
        edge(s, UiEvent.LoginFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Local))

        s = UiState(route = Route.RemoteDetail(REMOTE), stack = listOf(Route.Settings(Server.Remote(REMOTE))))
        edge(s, UiEvent.Disconnect, Route.RemoteOffline(REMOTE))
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Remote(REMOTE)))
        edge(s, UiEvent.Back, Route.Settings(Server.Remote(REMOTE)))

        s = UiState(route = Route.RemoteOffline(REMOTE), stack = listOf(Route.ChatWelcome(Server.Remote(REMOTE))))
        edge(s, UiEvent.Connect) { assertEquals(Busy.Connecting, it.busy) }
        // 「连接」= 用已存凭据恢复会话（与 45 同一套事实），不是只探 /healthz：
        // 恢复成功回 18（地址/账户有值），凭据失效去 16，网络失败留 19 可再点。
        edge(s, UiEvent.BootedReady(Server.Remote(REMOTE)), Route.RemoteDetail(REMOTE)) {
            assertEquals(Busy.None, it.busy)
        }
        edge(s, UiEvent.BootedNeedLogin(Server.Remote(REMOTE)), Route.RemoteLogin(REMOTE)) {
            assertEquals(false, it.firstUse)
        }
        edge(s, UiEvent.BootedAuthExpired(Server.Remote(REMOTE)), Route.RemoteLogin(REMOTE)) {
            assertEquals(false, it.firstUse)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.BootedNetworkFailed(Server.Remote(REMOTE))) {
            // 失败必须把忙碌态落下来，不能留一个永不结束的转圈。
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.AuthExpired, Route.RemoteLogin(REMOTE))
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed(REMOTE))
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Remote(REMOTE)))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Remote(REMOTE)))

        s = UiState(route = Route.RemoteFailed(REMOTE), stack = listOf(Route.ChatWelcome(Server.Remote(REMOTE))))
        edge(s, UiEvent.Reconnect) { assertEquals(Busy.Connecting, it.busy) }
        // 「重连」用已存凭据恢复会话：成功直接进 11，凭据失效才回 16，网络仍失败留在本屏贴字。
        edge(s, UiEvent.BootedReady(Server.Remote(REMOTE)), Route.ChatWelcome(Server.Remote(REMOTE)))
        edge(s, UiEvent.BootedNeedLogin(Server.Remote(REMOTE)), Route.RemoteLogin(REMOTE))
        edge(s, UiEvent.BootedAuthExpired(Server.Remote(REMOTE)), Route.RemoteLogin(REMOTE)) {
            assertNotNull(it.error)
        }
        edge(s, UiEvent.BootedNetworkFailed(Server.Remote(REMOTE))) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.ProbeOk(REMOTE), Route.RemoteDetail(REMOTE))
        edge(s, UiEvent.ProbeFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.AuthExpired, Route.RemoteLogin(REMOTE))
        edge(s, UiEvent.OpenPicker, Route.Picker(Server.Remote(REMOTE)))
        edge(s, UiEvent.Back, Route.ChatWelcome(Server.Remote(REMOTE)))
        // 以前这里还有两行「origin 丢了就回 09」的兜底：现在 19/45 的地址是构造参数，
        // 「没有地址的连接页」根本不存在，那个没人解的忙碌态从类型上就被消掉了。

        // ---------- 20–36：服务器活着才进得去的子页 ----------
        s = UiState(route = Route.ServerAccounts, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.AddAccount, Route.ServerAccountsAdd)
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.ServerAccountsAdd, stack = listOf(Route.ServerLocal, Route.ServerAccounts))
        edge(s, UiEvent.CreateLocalAccount, Route.ServerAccounts)
        edge(s, UiEvent.Back, Route.ServerAccounts)

        s = UiState(route = Route.ServerBackups, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.OpenBackup("b1"), Route.BackupDetail) { assertEquals("b1", it.backupId) }
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.BackupDetail, stack = listOf(Route.ServerLocal, Route.ServerBackups), backupId = "b1")
        edge(s, UiEvent.RestoreBackup, Route.BackupRestoreConfirm)
        edge(s, UiEvent.DeleteBackup, Route.BackupDeleteConfirm)
        edge(s, UiEvent.Back, Route.ServerBackups)

        s = UiState(route = Route.BackupRestoreConfirm, stack = listOf(Route.ServerLocal, Route.BackupDetail), backupId = "b1", localRunning = true)
        edge(s, UiEvent.CancelDialog, Route.BackupDetail)
        edge(s, UiEvent.Back, Route.BackupDetail)
        edge(s, UiEvent.ConfirmDialog, Route.ServerLocal) {
            assertEquals(true, it.localRunning)
            assertNull(it.backupId)
        }
        // 恢复成功但会话被换掉：服务在跑，去 46 重新登录，而不是停在 10 假装能聊。
        // 恢复后旧来路（22/23/24）都是过期现场，栈收成 [10]，返回不会回到旧备份页。
        edge(s, UiEvent.ServeNeedLogin, Route.LocalLogin) {
            assertEquals(true, it.localRunning)
            assertEquals(listOf<Route>(Route.ServerLocal), it.stack)
        }
        // 恢复失败且服务还在：留在 24 贴 ipc 的原话，现场没丢。
        edge(s, UiEvent.BackupRestoreFailed(BACKUP_Failed, serviceRunning = true), Route.BackupRestoreConfirm) {
            assertEquals(BACKUP_Failed, it.error)
            assertEquals(true, it.localRunning)
        }
        // 恢复失败且服务已经停了：落 09，别让 24 显示「运行中」。
        edge(s, UiEvent.BackupRestoreFailed(BACKUP_Failed, serviceRunning = false), Route.ServerStopped) {
            assertEquals(BACKUP_Failed, it.error)
            assertEquals(false, it.localRunning)
        }

        s = UiState(route = Route.BackupDeleteConfirm, stack = listOf(Route.ServerLocal, Route.BackupDetail), backupId = "b1")
        edge(s, UiEvent.CancelDialog, Route.BackupDetail)
        edge(s, UiEvent.Back, Route.BackupDetail)
        edge(s, UiEvent.ConfirmDialog, Route.ServerBackups) { assertNull(it.backupId) }

        s = UiState(route = Route.ServerHost, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.SaveHost, Route.ServerLocal)
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.AccountManage(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.OpenUsername, Route.AccountUsername(Server.Local))
        edge(s, UiEvent.OpenPassword, Route.AccountPassword(Server.Local))
        edge(s, UiEvent.SwitchUser, Route.LocalLogin)
        edge(
            s.copy(route = Route.AccountManage(Server.Remote(REMOTE))),
            UiEvent.SwitchUser,
            Route.RemoteLogin(REMOTE),
        )
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        // 这一组屏会发 /api/v1：401 一律回登录页，停在本屏只会让用户对着红字反复重试。
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)
        edge(
            s.copy(route = Route.AccountManage(Server.Remote(REMOTE))),
            UiEvent.AuthExpired,
            Route.RemoteLogin(REMOTE),
        )

        s = UiState(route = Route.AccountUsername(Server.Local), stack = listOf(Route.Settings(Server.Local), Route.AccountManage(Server.Local)))
        edge(s, UiEvent.SubmitUsername, Route.AccountManage(Server.Local))
        edge(s, UiEvent.Back, Route.AccountManage(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.AccountPassword(Server.Local), stack = listOf(Route.Settings(Server.Local), Route.AccountManage(Server.Local)))
        edge(s, UiEvent.SubmitPassword, Route.AccountManage(Server.Local))
        edge(s, UiEvent.Back, Route.AccountManage(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.DataManage(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.OpenApiKey, Route.DataApiKey(Server.Local))
        edge(s, UiEvent.OpenImport, Route.DataImportConfirm(Server.Local))
        edge(s, UiEvent.OpenDeleteAll, Route.DataDeleteConfirm(Server.Local))
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.DataApiKey(Server.Local), stack = listOf(Route.Settings(Server.Local), Route.DataManage(Server.Local)))
        edge(s, UiEvent.SubmitApiKey, Route.DataManage(Server.Local))
        edge(s, UiEvent.Back, Route.DataManage(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.DataDeleteConfirm(Server.Local), stack = listOf(Route.Settings(Server.Local), Route.DataManage(Server.Local)))
        edge(s, UiEvent.CancelDialog, Route.DataManage(Server.Local))
        edge(s, UiEvent.ConfirmDialog, Route.DataManage(Server.Local))
        edge(s, UiEvent.Back, Route.DataManage(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.DataImportConfirm(Server.Local), stack = listOf(Route.Settings(Server.Local), Route.DataManage(Server.Local)))
        edge(s, UiEvent.CancelDialog, Route.DataManage(Server.Local))
        edge(s, UiEvent.ConfirmDialog, Route.DataManage(Server.Local))
        edge(s, UiEvent.Back, Route.DataManage(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.FontSize(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.License(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.AppearanceDialog(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.ConfirmDialog, Route.Settings(Server.Local))
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        s = UiState(route = Route.LanguageDialog(Server.Local), stack = listOf(Route.Settings(Server.Local)))
        edge(s, UiEvent.ConfirmDialog, Route.Settings(Server.Local))
        edge(s, UiEvent.Back, Route.Settings(Server.Local))
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)

        // ---------- 47 ----------
        s = UiState(route = Route.LogoutConfirm(Server.Remote(REMOTE)), stack = listOf(Route.Settings(Server.Remote(REMOTE))))
        edge(s, UiEvent.CancelDialog, Route.Settings(Server.Remote(REMOTE)))
        edge(s, UiEvent.ConfirmLogout, Route.Launch) {
            assertNull(it.server)
            // 登出不是「第一次用」：档案和本机数据都还在。
            assertEquals(false, it.firstUse)
            assertEquals(emptyList<Route>(), it.stack)
        }
    }

    @Test
    fun 出口表逐行成立() {
        allRows()
    }

    /**
     * 没有任何一屏只有入口没有出口。
     *
     * 这一条是「真机上点进去出不来」的直接翻译：凡是能画的屏，扫一遍全部事件，
     * 至少要有一个能让 [UiState.route] 变。01/11/37 是根，它们本身也有出口（选服务器、抽屉）。
     */
    @Test
    fun 每一屏都至少有一个出口() {
        val dead = allRoutes.filter { route ->
            allEvents.none { transition(UiState(route = route), it).route != route }
        }
        assertEquals(emptyList(), dead, "这些屏点了没反应：$dead")
    }

    /**
     * 挂上忙碌状态，就必须有命令把它解下来。
     *
     * 反面例子就是真机上那一屏：按钮按下去、转圈出来、然后永远转下去——因为
     * [effects] 对那一格返回了空表，没有任何事件会再回来。忙碌态不是一个装饰，
     * 它意味着「有一条命令在飞」，所以必须能在命令表里找到它。
     */
    @Test
    fun 挂上忙碌就必须有命令解下来() {
        for (route in allRoutes) {
            for (event in allEvents) {
                val before = UiState(route = route)
                val after = transition(before, event)
                if (after.busy == Busy.None) continue
                val work = effects(before, event)
                if (work.isEmpty() && autoAdvance(after) == null) {
                    throw AssertionError("$route + $event 挂上了 ${after.busy}，却没有任何命令")
                }
            }
        }
    }

    /**
     * **登录命令带走的是这一屏的服务器，不是某个可空字段。**
     *
     * 真机那一串（46 上输本机密码、请求打到远程、连撞三次 401）能发生，就是因为命令
     * 自己不带目标，执行时去读一个可能过期的共享字段。现在 46 与 16 是两个不同的屏，
     * 目标由屏的类型给出，这条断言把「命令里的目标」钉死。
     */
    @Test
    fun 登录命令带走当前屏的服务器() {
        val local = effects(UiState(route = Route.LocalLogin), UiEvent.SubmitLogin("u", "p"))
        assertEquals(listOf<Effect>(Effect.Login(Server.Local, "u", "p")), local)

        val remote = effects(UiState(route = Route.RemoteLogin(REMOTE)), UiEvent.SubmitLogin("u", "p"))
        assertEquals(listOf<Effect>(Effect.Login(Server.Remote(REMOTE), "u", "p")), remote)

        // 19/45 的地址来自它们自己的构造参数；两者的「连接/重连」都是恢复会话，
        // 不是只探 /healthz（只探活会把 `_info` 和 store 留空，界面假「已连接」）。
        assertEquals(
            listOf<Effect>(Effect.ReconnectRemote(REMOTE)),
            effects(UiState(route = Route.RemoteOffline(REMOTE)), UiEvent.Connect),
        )
        assertEquals(
            listOf<Effect>(Effect.ReconnectRemote(REMOTE)),
            effects(UiState(route = Route.RemoteFailed(REMOTE)), UiEvent.Reconnect),
        )
    }

    /**
     * 返回栈里不能混两台服务器，也不能和当前屏对不上。
     *
     * 服务器现在是每屏自带的（[Route.server]），「本机屏带着远程地址」这种状态写不出来，
     * 所以剩下唯一会漂的东西是**栈**：压进去的时候还对着上一台。换服务器时整条清空
     * 就是这条不变量的保证，这里穷举输入把它钉住。
     *
     * 穷举输入而不是可达状态：可达状态是无限的（抽屉 → 设置 → … 可以一直压栈不返回）。
     */
    @Test
    fun 栈里不会混两台服务器() {
        val frames = listOf(
            Route.Launch,
            Route.ChatMain(Server.Local),
            Route.ServerStopped,
            Route.RemoteDetail(REMOTE),
            Route.Picker(current = Server.Remote(REMOTE)),
        )
        val stacks = buildList {
            add(emptyList<Route>())
            for (a in frames) add(listOf(a))
            for (a in frames) for (b in frames) add(listOf(a, b))
        }
        for (route in allRoutes) {
            for (stack in stacks) {
                if (!selfConsistent(route, stack)) continue
                val before = UiState(route = route, stack = stack)
                for (event in allEvents) {
                    assertSelfConsistent(
                        transition(before, event),
                        "$route（栈 $stack）上的 $event 之后",
                    )
                }
            }
        }
    }

    /**
     * 真机上串台那一串，原样再走一遍：换服务器之后不能再返回到上一台的屏。
     *
     * 上面那条断言的是「单步输出自洽」；这条断言的是**跨步的后果**——
     * 换服务器是硬重置，旧屏必须从栈里消失，而不只是「暂时没人看」。
     */
    @Test
    fun 换服务器后返回不落回上一台() {
        // 18（远程详情）→ 02 → 选远程 → 03 → 返回 → 02 → 返回
        var s = UiState(
            route = Route.RemoteDetail(REMOTE),
            stack = listOf(Route.ChatMain(Server.Remote(REMOTE))),
        )
        s = transition(s, UiEvent.OpenPicker)
        s = transition(s, UiEvent.PickRemote)
        s = transition(s, UiEvent.Back)
        assertFalse(
            s.stack.any { it is Route.RemoteDetail || it is Route.RemoteOffline },
            "换服务器后 18/19 还留在栈里：${s.stack}",
        )
        s = transition(s, UiEvent.Back)
        assertFalse(s.route is Route.RemoteDetail, "一路返回落回了上一台的 18")

        // 反过来：02 选本机，之后不能再返回远程屏。
        var t = UiState(
            route = Route.Picker(current = Server.Remote(REMOTE)),
            stack = listOf(Route.ChatMain(Server.Remote(REMOTE))),
        )
        t = transition(t, UiEvent.PickLocal)
        // 服务停着落 09（不再直接把用户按到 46）：09 是启动/停止的入口。
        t = transition(t, UiEvent.IpcReady(initialized = true, sessionReady = true, serveRunning = false))
        assertEquals(Route.ServerStopped, t.route)
        assertEquals(Server.Local, t.server)
        assertTrue(t.stack.none { it.server is Server.Remote }, "选本机后栈里还有远程屏：${t.stack}")
        t = transition(t, UiEvent.Back)
        t = transition(t, UiEvent.Back)
        assertFalse(t.route is Route.RemoteDetail, "选本机后一路返回落回了远程 18")
    }

    /**
     * 起点要自洽：栈里最多一台服务器，且不能和当前屏打架。
     *
     * 不带上这条，穷举里会混进「02 声称从没选过、栈里却压着一台远程」「01 带着来路」
     * 这种**根本走不到**的输入，然后要求实现迁就它们——那是测试在制造 bug，不是抓 bug。
     */
    private fun selfConsistent(route: Route, stack: List<Route>): Boolean {
        val servers = stack.mapNotNull { it.server }.distinct()
        if (servers.size > 1) return false
        when (route) {
            // 02 知道自己从哪台切走，必须和栈里那台一致。
            is Route.Picker -> return route.current == servers.singleOrNull()
            // 14 只由 02「选远程」进来：来路就是那个 02，栈里不该有任何服务器。
            Route.Healthz -> return servers.isEmpty()
            // 01 是根：没有任何屏能把它压进栈。
            Route.Launch -> return stack.isEmpty()
            else -> Unit
        }
        val here = route.server
        return here == null || servers.isEmpty() || servers.single() == here
    }

    private fun assertSelfConsistent(state: UiState, where: String) {
        val servers = state.stack.mapNotNull { it.server }.distinct()
        assertTrue(servers.size <= 1, "$where：返回栈里混了两台服务器 $servers")
        val here = state.route.server
        if (here != null && servers.isNotEmpty()) {
            assertEquals(here, servers.single(), "$where：当前屏在 $here，栈里却是 ${servers.single()}")
        }
    }

    /** 冷启动直接落在非根屏（栈是空的）时，返回必须有个去处，不能原地不动。 */
    @Test
    fun 栈空时返回到01() {
        for (route in allRoutes) {
            if (route == Route.Launch) continue
            val next = transition(UiState(route = route), UiEvent.Back)
            if (next.route == route) continue // 这一屏的 Back 不归 back() 管（弹窗自己处理）
            assertEquals(Route.Launch, next.route, "$route 空栈返回应落 01")
        }
    }

    @Test
    fun 表外的事件一律原样返回() {
        allRows()
        for (route in allRoutes) {
            val state = UiState(route = route)
            for (event in allEvents) {
                if (handled.contains(route.javaClass to event.javaClass)) continue
                assertEquals(state, transition(state, event), "$route + $event 不在表里，却动了")
            }
        }
    }

    private companion object {
        const val REMOTE = "https://chat.example.com"

        /** 聊天子屏（38/39/42/43）的载荷：哪条消息、哪个网页。 */
        const val MSG = "msg-1"
        const val PAGE_URL = "https://a.example/x?y=1"
        const val PAGE_TITLE = "示例网页"

        val allRoutes: List<Route> = listOf(
            Route.Launch, Route.Picker(null), Route.ServerUninit, Route.ServerPreparing, Route.ServerFailed,
            Route.AccountCreate, Route.ServerReady, Route.ServerStopped, Route.ServerLocal,
            Route.ChatWelcome(Server.Local), Route.ChatDrawer(Server.Local), Route.Settings(Server.Local),
            Route.Healthz, Route.RemoteLogin(REMOTE), Route.RemoteDetail(REMOTE), Route.RemoteOffline(REMOTE),
            Route.ServerAccounts, Route.ServerAccountsAdd, Route.ServerBackups, Route.BackupDetail,
            Route.BackupRestoreConfirm, Route.BackupDeleteConfirm, Route.ServerHost,
            Route.AccountManage(Server.Local), Route.AccountUsername(Server.Local), Route.AccountPassword(Server.Local),
            Route.DataManage(Server.Local), Route.DataApiKey(Server.Local), Route.DataDeleteConfirm(Server.Local),
            Route.DataImportConfirm(Server.Local), Route.FontSize(Server.Local), Route.AppearanceDialog(Server.Local),
            Route.LanguageDialog(Server.Local), Route.ChatMain(Server.Local), Route.ChatMenu(Server.Local, MSG),
            Route.ChatSelect(Server.Local, MSG), Route.ChatHold(Server.Local), Route.ChatHoldCancel(Server.Local),
            Route.SourceCard(Server.Local, MSG), Route.ChatBrowse(Server.Local, PAGE_URL, PAGE_TITLE),
            Route.HealthzOk(REMOTE),
            Route.RemoteFailed(REMOTE), Route.LocalLogin, Route.LogoutConfirm(Server.Local), Route.License(Server.Local),
        )

        val allEvents: List<UiEvent> = listOf(
            UiEvent.Back, UiEvent.OpenPicker, UiEvent.PickLocal, UiEvent.PickRemote,
            UiEvent.Boot, UiEvent.BootedNoProfile, UiEvent.BootedNoCredential, UiEvent.BootedUninitialized,
            UiEvent.BootedNeedLogin(Server.Local), UiEvent.BootedAuthExpired(Server.Local),
            UiEvent.BootedReady(Server.Local), UiEvent.BootedServeFailed, UiEvent.BootedIpcFailed,
            UiEvent.BootedNetworkFailed(Server.Local), UiEvent.InitLocal, UiEvent.RetryInit,
            UiEvent.SubmitAccount("u", "p"), UiEvent.AccountCreated, UiEvent.AccountRejected,
            UiEvent.InputRejected(UiText.raw("x")), UiEvent.AutoAdvance, UiEvent.StartService, UiEvent.RestartService,
            UiEvent.StopService, UiEvent.OpenServerAccounts, UiEvent.OpenBackups, UiEvent.OpenHost,
            UiEvent.SaveHost, UiEvent.AddAccount, UiEvent.CreateLocalAccount, UiEvent.OpenBackup("x"),
            UiEvent.RestoreBackup, UiEvent.DeleteBackup, UiEvent.CancelDialog, UiEvent.ConfirmDialog,
            UiEvent.BackupRestoreFailed(UiText.raw("x"), serviceRunning = true),
            UiEvent.OpenDrawer, UiEvent.CloseDrawer, UiEvent.OpenSession, UiEvent.NewChat,
            UiEvent.OpenSettings, UiEvent.OpenServerDetail, UiEvent.OpenAccountManage,
            UiEvent.OpenDataManage, UiEvent.OpenLanguage, UiEvent.OpenAppearance, UiEvent.OpenFontSize,
            UiEvent.OpenLicense, UiEvent.OpenUsername, UiEvent.OpenPassword, UiEvent.SubmitUsername,
            UiEvent.SubmitPassword, UiEvent.SwitchUser, UiEvent.OpenApiKey, UiEvent.SubmitApiKey,
            UiEvent.ExportHistory, UiEvent.OpenImport, UiEvent.OpenDeleteAll, UiEvent.Logout,
            UiEvent.ConfirmLogout, UiEvent.SubmitOrigin(REMOTE), UiEvent.SubmitLogin("u", "p"),
            UiEvent.Connect, UiEvent.Disconnect, UiEvent.Reconnect, UiEvent.LongPressMessage(MSG),
            UiEvent.SelectText(MSG), UiEvent.CopyText, UiEvent.SelectAll, UiEvent.Regenerate, UiEvent.Speak,
            UiEvent.HoldToTalk, UiEvent.SlideToCancel, UiEvent.ReleaseSend, UiEvent.ReleaseCancel,
            UiEvent.SlideBack, UiEvent.OpenSourceCard(MSG), UiEvent.OpenBrowse(PAGE_URL, PAGE_TITLE),
            UiEvent.CloseBrowse,
            UiEvent.MessageSent, UiEvent.IpcReady(false, false, false), UiEvent.IpcFailed,
            UiEvent.InitFinished, UiEvent.InitFailed, UiEvent.ServeStarted, UiEvent.ServeFailed,
            UiEvent.ServeStopped, UiEvent.ServeNeedLogin, UiEvent.ProbeOk(REMOTE), UiEvent.ProbeFailed,
            UiEvent.LoginOk, UiEvent.LoginFailed, UiEvent.AuthExpired, UiEvent.RequestFailed,
        )
    }
}
