package com.elegantgx.deepseek.data.connection

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 执行器与状态机的合体测试：**真的把命令跑一遍**，只把摸进程/摸网络的那层换成 [FakePort]。
 *
 * 这层以前是 0 测试——`ChatRuntime` 依赖 `File`、Keystore 和真 ipc 子进程，JVM 上跑不起来。
 * 拆出 `ConnectionPort` 之后，判断逻辑全在这里，判断逻辑全有测试；
 * 剩下的 `ChatRuntime` 只是把接口叫成对应的真实现，没有分支可测。
 *
 * 每个测试都同时断言两件事：落到哪一屏，以及**到底该不该碰副作用**（`calls`）。
 * 后者是「冷启动无档案时不该起 ipc」这类不变量的唯一机械保证。
 */
class ConnectionControllerTest {
    private companion object {
        const val REMOTE = "https://chat.example.com"
    }

    private fun controller(port: ConnectionPort): ConnectionController =
        ConnectionController(port)

    @Test
    fun 冷启动没有档案时停在启动屏且不碰_ipc() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.NoProfile)
        val controller = controller(port)

        controller.boot().join()

        assertEquals(Route.Launch, controller.state.value.route)
        assertEquals(true, controller.state.value.firstUse)
        assertEquals(listOf("boot"), port.calls)
    }

    @Test
    fun 冷启动有凭据直接进聊天() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.Ready(Server.Local))
        val controller = controller(port)

        controller.boot().join()

        assertEquals(Route.ChatWelcome(Server.Local), controller.state.value.route)
        assertEquals(false, controller.state.value.firstUse)
    }

    @Test
    fun 冷启动凭据过期去本机登录页并说明原因() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.AuthExpired(Server.Local))
        val controller = controller(port)

        controller.boot().join()

        assertEquals(Route.LocalLogin, controller.state.value.route)
        assertNotNull(controller.state.value.error)
        // runBlocking 会把最后一句的返回值当函数返回值，而 JUnit4 要求测试方法返回 void。
        Unit
    }

    @Test
    fun 冷启动服务起不来落_09_贴红字() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.ServeFailed)
        val controller = controller(port)

        controller.boot().join()

        assertEquals(Route.ServerStopped, controller.state.value.route)
        assertNotNull(controller.state.value.error)
        // runBlocking 会把最后一句的返回值当函数返回值，而 JUnit4 要求测试方法返回 void。
        Unit
    }

    @Test
    fun 重复冷启动只跑一次() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.NoProfile)
        val controller = controller(port)

        controller.boot().join()
        controller.boot().join()

        assertEquals(1, port.calls.count { it == "boot" })
    }

    @Test
    fun 选本机时先起_ipc_再按探测结果落屏() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.NoProfile,
            ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
        )
        val controller = controller(port)
        controller.boot().join()

        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()
        // 选本机只该起 ipc，不该顺手起服务：服务要不要跑由 09 那屏决定。
        assertTrue(port.calls.contains("startIpc"))
        assertTrue(port.calls.none { it == "startServe" })
        assertEquals(Route.ServerStopped, controller.state.value.route)
    }

    @Test
    fun 服务没初始化时落_03() = runBlocking {
        val port = FakePort(ipcFacts = IpcFacts(initialized = false, sessionReady = false, serveRunning = false))
        val controller = controller(port)
        controller.boot().join()

        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()

        assertEquals(Route.ServerUninit, controller.state.value.route)
    }

    @Test
    fun 在_09_启动服务成功后进聊天() = runBlocking {
        val port = FakePort(
            ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
            serveEntry = ServeEntry.Started,
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()

        controller.send(UiEvent.StartService).join()

        assertEquals(Route.ChatWelcome(Server.Local), controller.state.value.route)
        assertEquals(true, controller.state.value.localRunning)
        assertEquals(listOf("startServe"), port.calls.filter { it == "startServe" })
    }

    @Test
    fun 服务起来了但没有登录态时去_46() = runBlocking {
        val port = FakePort(
            ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
            serveEntry = ServeEntry.NeedLogin,
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()

        controller.send(UiEvent.StartService).join()

        assertEquals(Route.LocalLogin, controller.state.value.route)
    }

    @Test
    fun 停在_46_登录失败时留在本屏贴红字_不换屏() = runBlocking {
        val port = FakePort(
            ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
            serveEntry = ServeEntry.NeedLogin,
            loginOutcome = LoginOutcome.BadCredential,
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()
        controller.send(UiEvent.StartService).join()

        controller.send(UiEvent.SubmitLogin("owner", "wrong")).join()

        assertEquals(Route.LocalLogin, controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
        assertNotNull(controller.state.value.error)
        // runBlocking 会把最后一句的返回值当函数返回值，而 JUnit4 要求测试方法返回 void。
        Unit
    }

    @Test
    fun 选远程时先离开本机_再探活() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.NoProfile)
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()

        controller.send(UiEvent.PickRemote).join()

        assertEquals(Route.Healthz, controller.state.value.route)
        assertEquals(listOf("closeLocal"), port.calls.filter { it == "closeLocal" })

        controller.send(UiEvent.SubmitOrigin(REMOTE)).join()

        assertTrue(controller.state.value.route is Route.HealthzOk)
        assertEquals(Server.Remote(REMOTE), controller.state.value.server)
        // 顺序有意义：切走本机必须发生在探远程之前（serve 还占着数据库锁）。
        assertTrue(port.calls.indexOf("closeLocal") < port.calls.indexOf("probe:$REMOTE"))
    }

    @Test
    fun 远程登录成功后进聊天() = runBlocking {
        val port = FakePort(probeOutcome = ProbeOutcome.Ok, loginOutcome = LoginOutcome.Ok)
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickRemote).join()
        controller.send(UiEvent.SubmitOrigin(REMOTE)).join()
        controller.send(UiEvent.SubmitLogin("u", "p")).join()

        assertTrue(controller.state.value.route is Route.RemoteLogin)

        controller.send(UiEvent.SubmitLogin("u", "p")).join()

        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), controller.state.value.route)
        assertTrue(port.calls.contains("login:https://chat.example.com"))
    }

    @Test
    fun 远程连不上时落_45_而不是登录页() = runBlocking {
        val port = FakePort(probeOutcome = ProbeOutcome.Failed)
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickRemote).join()
        controller.send(UiEvent.SubmitOrigin(REMOTE)).join()

        assertEquals(Route.Healthz, controller.state.value.route)
        assertNotNull(controller.state.value.error)
        // runBlocking 会把最后一句的返回值当函数返回值，而 JUnit4 要求测试方法返回 void。
        Unit
    }

    @Test
    fun 冷启动远程网络失败落_45_而不是本机失败() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)))
        val controller = controller(port)

        controller.boot().join()

        // 远程的失败不能被画成 05「本机启动失败」：45 有地址、有「重连」，用户能就地恢复。
        assertEquals(Route.RemoteFailed(REMOTE), controller.state.value.route)
        Unit
    }

    @Test
    fun 重连_45_用已存凭据直接进聊天() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()
        assertEquals(Route.RemoteFailed(REMOTE), controller.state.value.route)

        controller.send(UiEvent.Reconnect).join()

        // 关键：不经过 16 登录页，也不需要重输地址/密码。
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
        assertEquals(listOf("reconnectRemote:$REMOTE"), port.calls.filter { it.startsWith("reconnectRemote") })
        assertTrue(port.calls.none { it.startsWith("login:") })
        Unit
    }

    @Test
    fun 重连_45_发现凭据失效才回远程登录() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.AuthExpired(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()

        controller.send(UiEvent.Reconnect).join()

        assertEquals(Route.RemoteLogin(REMOTE), controller.state.value.route)
        assertNotNull(controller.state.value.error)
        Unit
    }

    @Test
    fun 重连_45_仍失败留在_45_贴字且能再试() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()

        controller.send(UiEvent.Reconnect).join()

        assertEquals(Route.RemoteFailed(REMOTE), controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
        assertNotNull(controller.state.value.error)
        Unit
    }

    @Test
    fun 断开后_19_再连接_用已存凭据恢复会话落回_18() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()
        // 聊天 → 抽屉 → 设置 → 服务器详情 → 断开（19）。
        controller.send(UiEvent.OpenDrawer).join()
        controller.send(UiEvent.OpenSettings).join()
        controller.send(UiEvent.OpenServerDetail).join()
        controller.send(UiEvent.Disconnect).join()
        assertEquals(Route.RemoteOffline(REMOTE), controller.state.value.route)

        controller.send(UiEvent.Connect).join()

        // 关键：连接走的是「恢复会话」（与 45 重连同一命令），不是只探 /healthz。
        assertEquals(Route.RemoteDetail(REMOTE), controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
        assertEquals(listOf("reconnectRemote:$REMOTE"), port.calls.filter { it.startsWith("reconnectRemote") })
        assertTrue(port.calls.none { it.startsWith("probe:") })
        Unit
    }

    @Test
    fun 断开后_19_再连接_凭据失效去_16() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.AuthExpired(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenDrawer).join()
        controller.send(UiEvent.OpenSettings).join()
        controller.send(UiEvent.OpenServerDetail).join()
        controller.send(UiEvent.Disconnect).join()

        controller.send(UiEvent.Connect).join()

        assertEquals(Route.RemoteLogin(REMOTE), controller.state.value.route)
        assertNotNull(controller.state.value.error)
        Unit
    }

    @Test
    fun 断开后_19_再连接_网络失败留在_19_贴字且能再试() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
            reconnectOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenDrawer).join()
        controller.send(UiEvent.OpenSettings).join()
        controller.send(UiEvent.OpenServerDetail).join()
        controller.send(UiEvent.Disconnect).join()

        controller.send(UiEvent.Connect).join()

        assertEquals(Route.RemoteOffline(REMOTE), controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
        assertNotNull(controller.state.value.error)
        Unit
    }

    @Test
    fun 退出登录回到启动屏并清掉选择() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)))
        val controller = controller(port)
        controller.boot().join()
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), controller.state.value.route)

        // 从聊天进抽屉 → 设置 → 退出登录确认 → 确认。
        controller.send(UiEvent.OpenDrawer).join()
        controller.send(UiEvent.OpenSettings).join()
        controller.send(UiEvent.Logout).join()
        assertTrue(controller.state.value.route is Route.LogoutConfirm)

        controller.send(UiEvent.ConfirmLogout).join()

        assertEquals(Route.Launch, controller.state.value.route)
        assertEquals(false, controller.state.value.firstUse)
        // 登出之后不属于任何一台：不是「本机」，是「还没选」。
        assertEquals(null, controller.state.value.server)
        assertTrue(port.calls.contains("logout"))
    }

    @Test
    fun 首次使用一路走到_09_且_08_不停留() = runBlocking {
        val port = FakePort(ipcFacts = IpcFacts(initialized = false, sessionReady = false, serveRunning = false))
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()
        assertEquals(Route.ServerUninit, controller.state.value.route)

        controller.send(UiEvent.InitLocal).join()
        // 03 → 04 → 06：初始化跑完才知道要建账户。
        assertEquals(Route.AccountCreate, controller.state.value.route)

        controller.send(UiEvent.SubmitAccount("owner", "pw")).join()

        // 08 是过程屏，落上去就自己往前走；停在 09 等用户按「启动服务」。
        assertEquals(Route.ServerStopped, controller.state.value.route)
        assertTrue(port.calls.contains("createOwner"))
    }

    @Test
    fun 命令抛异常时也要有下文_不能把_busy_吊死() = runBlocking {
        val port = FakePort(throwOnIpc = true)
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()

        controller.send(UiEvent.PickLocal).join()

        // 探不出来就当 ipc 起不来：落 05，而不是停在「探测中」。
        assertEquals(Route.ServerFailed, controller.state.value.route)
        assertEquals(Busy.None, controller.state.value.busy)
    }

    /**
     * 真机日志里出现过的一串：远程已连接 → 设置 → 服务器 → 切换 → 本机 → 46 输本机密码，
     * 请求却打到远程、回 401，再输几次都是 401。
     *
     * 根因是 `origin` 没被清掉：46 上写的是「内置后端」，`Effect.Login` 读到的却是上一台远程。
     * 这里同时钉住顺序——先关远程会话，再起 ipc，不能两台一起活着。
     *
     * 2026-11-30 补：本机现在是**先服务、后登录**，所以切过来先落 09，启动服务没会话才去 46。
     */
    @Test
    fun 从远程切回本机时登录必须打到本机() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
            ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
            serveEntry = ServeEntry.NeedLogin,
        )
        val controller = controller(port)
        controller.boot().join()
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), controller.state.value.route)

        controller.send(UiEvent.OpenDrawer).join()
        controller.send(UiEvent.OpenSettings).join()
        controller.send(UiEvent.OpenServerDetail).join()
        assertTrue(controller.state.value.route is Route.RemoteDetail)

        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()

        val close = port.calls.indexOf("closeSession")
        val start = port.calls.indexOf("startIpc")
        assertTrue(close >= 0 && start > close, "应先 closeSession 再 startIpc：${port.calls}")
        assertEquals(Server.Local, controller.state.value.server)
        // 服务没跑：先落 09，不能直接把人按到 46 输密码。
        assertEquals(Route.ServerStopped, controller.state.value.route)

        controller.send(UiEvent.StartService).join()
        assertEquals(Route.LocalLogin, controller.state.value.route)

        controller.send(UiEvent.SubmitLogin("owner", "pw")).join()
        // 目标必须是本机；带着上一台远程的地址就会拿本机密码去撞远程。
        assertTrue(port.calls.contains("login:本机"), "本机登录应打到本机：${port.calls}")
        // 46 只做登录：服务已经在 09 起过了，登录不能顺手再拉一次。
        assertEquals(1, port.calls.count { it == "startServe" })
        Unit
    }

    @Test
    fun 服务在跑且会话能恢复时选本机直接进聊天() = runBlocking {
        val port = FakePort(
            bootOutcome = BootOutcome.NoProfile,
            ipcFacts = IpcFacts(initialized = true, sessionReady = true, serveRunning = true),
        )
        val controller = controller(port)
        controller.boot().join()
        controller.send(UiEvent.OpenPicker).join()
        controller.send(UiEvent.PickLocal).join()

        // 磁盘上的 cookie 还能用：不该再问一次密码。
        assertEquals(Route.ChatWelcome(Server.Local), controller.state.value.route)
        assertEquals(true, controller.state.value.localRunning)
        assertTrue(port.calls.none { it.startsWith("login:") }, "有会话还发登录：${port.calls}")
    }

    @Test
    fun 表外的动作既不换屏也不碰副作用() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.NoProfile)
        val controller = controller(port)
        controller.boot().join()
        val before = controller.state.value
        val callsBefore = port.calls.toList()

        // 在 01 上按「登录」：表里没有这条边，必须一动不动。
        controller.send(UiEvent.SubmitLogin("u", "p")).join()
        controller.send(UiEvent.StartService).join()

        assertEquals(before, controller.state.value)
        assertEquals(callsBefore, port.calls)
    }
}

/**
 * 只记账、只回话的执行器替身。默认值让每个测试只写它关心的那一个结果，
 * 其余保持「什么都没发生」。
 */
private class FakePort(
    private val bootOutcome: BootOutcome = BootOutcome.NoProfile,
    private val ipcFacts: IpcFacts? = null,
    private val serveEntry: ServeEntry = ServeEntry.Started,
    private val loginOutcome: LoginOutcome = LoginOutcome.Ok,
    private val probeOutcome: ProbeOutcome = ProbeOutcome.Ok,
    private val reconnectOutcome: BootOutcome = BootOutcome.NoProfile,
    private val throwOnIpc: Boolean = false,
) : ConnectionPort {

    val calls = mutableListOf<String>()

    override suspend fun boot(): BootOutcome {
        calls += "boot"
        return bootOutcome
    }

    override suspend fun startIpc(): IpcFacts? {
        calls += "startIpc"
        if (throwOnIpc) throw IllegalStateException("模拟 ipc 失联")
        return ipcFacts
    }

    override suspend fun closeLocal() {
        calls += "closeLocal"
    }

    override suspend fun initLocalData(): Boolean {
        calls += "initLocalData"
        return true
    }

    override suspend fun createOwner(username: String, password: String): LoginOutcome {
        calls += "createOwner"
        return LoginOutcome.Ok
    }

    override suspend fun startServe(): ServeEntry {
        calls += "startServe"
        return serveEntry
    }

    override suspend fun restartServe(): ServeEntry {
        calls += "restartServe"
        return serveEntry
    }

    override suspend fun stopServe(): Boolean {
        calls += "stopServe"
        return true
    }

    override suspend fun probe(origin: String): ProbeOutcome {
        calls += "probe:$origin"
        return probeOutcome
    }

    override suspend fun reconnectRemote(origin: String): BootOutcome {
        calls += "reconnectRemote:$origin"
        return reconnectOutcome
    }

    override suspend fun login(server: Server, username: String, password: String): LoginOutcome {
        calls += "login:" + when (server) {
            Server.Local -> "本机"
            is Server.Remote -> server.origin
        }
        return loginOutcome
    }

    override suspend fun closeSession() {
        calls += "closeSession"
    }

    override suspend fun logout() {
        calls += "logout"
    }
}
