package com.elegantgx.deepseek.data.connection

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConnectionControllerTest {
    private companion object {
        const val REMOTE = "https://chat.example.com"
    }

    private fun controller(port: ConnectionPort): ConnectionController = ConnectionController(port)

    @Test
    fun 冷启动按结果落屏且只跑一次() = runBlocking {
        suspend fun routeOf(outcome: BootOutcome): Route {
            val port = FakePort(bootOutcome = outcome)
            val controller = controller(port)
            controller.boot().join()
            assertEquals(listOf("boot"), port.calls)
            return controller.state.value.route
        }

        assertEquals(Route.Launch, routeOf(BootOutcome.NoProfile))
        assertEquals(Route.ChatWelcome(Server.Local), routeOf(BootOutcome.Ready(Server.Local)))
        assertEquals(Route.LocalLogin, routeOf(BootOutcome.AuthExpired(Server.Local)))
        assertEquals(Route.ServerStopped, routeOf(BootOutcome.ServeFailed))
        // 远程的失败不能被画成 05「本机启动失败」：45 有地址、有「重连」，用户能就地恢复。
        assertEquals(Route.RemoteFailed(REMOTE), routeOf(BootOutcome.NetworkFailed(Server.Remote(REMOTE))))

        val port = FakePort(bootOutcome = BootOutcome.NoProfile)
        val controller = controller(port)
        controller.boot().join()
        controller.boot().join()
        assertEquals(1, port.calls.count { it == "boot" })
    }

    @Test
    fun 选本机先起_ipc_再按探测结果落屏() = runBlocking {
        suspend fun pick(facts: IpcFacts): Pair<ConnectionController, FakePort> {
            val port = FakePort(ipcFacts = facts)
            val controller = controller(port)
            controller.boot().join()
            controller.send(UiEvent.OpenPicker).join()
            controller.send(UiEvent.PickLocal).join()
            return controller to port
        }

        // 服务没跑：先落 09，服务要不要跑由 09 那屏决定，不能顺手起。
        val (stopped, stoppedPort) = pick(IpcFacts(initialized = true, sessionReady = false, serveRunning = false))
        assertEquals(Route.ServerStopped, stopped.state.value.route)
        assertTrue(stoppedPort.calls.contains("startIpc"))
        assertTrue(stoppedPort.calls.none { it == "startServe" })

        val (uninit, _) = pick(IpcFacts(initialized = false, sessionReady = false, serveRunning = false))
        assertEquals(Route.ServerUninit, uninit.state.value.route)

        // 服务在跑且磁盘上的 cookie 还能用：不该再问一次密码。
        val (ready, readyPort) = pick(IpcFacts(initialized = true, sessionReady = true, serveRunning = true))
        assertEquals(Route.ChatWelcome(Server.Local), ready.state.value.route)
        assertEquals(true, ready.state.value.localRunning)
        assertTrue(readyPort.calls.none { it.startsWith("login:") })
    }

    @Test
    fun 在_09_启动服务成功进聊天_没登录态去_46() = runBlocking {
        suspend fun start(entry: ServeEntry): ConnectionController {
            val port = FakePort(
                ipcFacts = IpcFacts(initialized = true, sessionReady = false, serveRunning = false),
                serveEntry = entry,
            )
            val controller = controller(port)
            controller.boot().join()
            controller.send(UiEvent.OpenPicker).join()
            controller.send(UiEvent.PickLocal).join()
            controller.send(UiEvent.StartService).join()
            return controller
        }

        val success = start(ServeEntry.Started)
        assertEquals(Route.ChatWelcome(Server.Local), success.state.value.route)
        assertEquals(true, success.state.value.localRunning)

        assertEquals(Route.LocalLogin, start(ServeEntry.NeedLogin).state.value.route)
    }

    @Test
    fun 停在_46_登录失败时留在本屏贴红字() = runBlocking {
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
        Unit
    }

    @Test
    fun 选远程时先离开本机再探活() = runBlocking {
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
    fun 远程登录成功进聊天_连不上落_45() = runBlocking {
        suspend fun reach(probe: ProbeOutcome, login: LoginOutcome = LoginOutcome.Ok): Pair<ConnectionController, FakePort> {
            val port = FakePort(probeOutcome = probe, loginOutcome = login)
            val controller = controller(port)
            controller.boot().join()
            controller.send(UiEvent.OpenPicker).join()
            controller.send(UiEvent.PickRemote).join()
            controller.send(UiEvent.SubmitOrigin(REMOTE)).join()
            return controller to port
        }

        val (ok, okPort) = reach(ProbeOutcome.Ok)
        assertTrue(ok.state.value.route is Route.HealthzOk)
        // 44 的「登录」先落到 16，再提交一次才真的登录。
        ok.send(UiEvent.SubmitLogin("u", "p")).join()
        assertTrue(ok.state.value.route is Route.RemoteLogin)
        ok.send(UiEvent.SubmitLogin("u", "p")).join()
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), ok.state.value.route)
        assertTrue(okPort.calls.contains("login:$REMOTE"))

        val (failed, _) = reach(ProbeOutcome.Failed)
        assertEquals(Route.Healthz, failed.state.value.route)
        assertNotNull(failed.state.value.error)
        Unit
    }

    @Test
    fun 重连_45_三种结果() = runBlocking {
        suspend fun reconnect(outcome: BootOutcome): ConnectionController {
            val port = FakePort(
                bootOutcome = BootOutcome.NetworkFailed(Server.Remote(REMOTE)),
                reconnectOutcome = outcome,
            )
            val controller = controller(port)
            controller.boot().join()
            controller.send(UiEvent.Reconnect).join()
            return controller
        }

        // 关键：成功时直接回聊天，不经过 16 登录页、不重输地址/密码。
        val ok = reconnect(BootOutcome.Ready(Server.Remote(REMOTE)))
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), ok.state.value.route)
        assertEquals(Busy.None, ok.state.value.busy)

        val expired = reconnect(BootOutcome.AuthExpired(Server.Remote(REMOTE)))
        assertEquals(Route.RemoteLogin(REMOTE), expired.state.value.route)
        assertNotNull(expired.state.value.error)

        val failed = reconnect(BootOutcome.NetworkFailed(Server.Remote(REMOTE)))
        assertEquals(Route.RemoteFailed(REMOTE), failed.state.value.route)
        assertEquals(Busy.None, failed.state.value.busy)
        assertNotNull(failed.state.value.error)
        Unit
    }

    @Test
    fun 断开后_19_再连接三种结果() = runBlocking {
        suspend fun offlineThen(outcome: BootOutcome): Pair<ConnectionController, FakePort> {
            val port = FakePort(
                bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)),
                reconnectOutcome = outcome,
            )
            val controller = controller(port)
            controller.boot().join()
            controller.send(UiEvent.OpenDrawer).join()
            controller.send(UiEvent.OpenSettings).join()
            controller.send(UiEvent.OpenServerDetail).join()
            controller.send(UiEvent.Disconnect).join()
            assertEquals(Route.RemoteOffline(REMOTE), controller.state.value.route)
            controller.send(UiEvent.Connect).join()
            return controller to port
        }

        // 连接走「恢复会话」（与 45 重连同一命令），不是只探 /healthz。
        val (ok, okPort) = offlineThen(BootOutcome.Ready(Server.Remote(REMOTE)))
        assertEquals(Route.RemoteDetail(REMOTE), ok.state.value.route)
        assertEquals(listOf("reconnectRemote:$REMOTE"), okPort.calls.filter { it.startsWith("reconnectRemote") })
        assertTrue(okPort.calls.none { it.startsWith("probe:") })

        assertEquals(
            Route.RemoteLogin(REMOTE),
            offlineThen(BootOutcome.AuthExpired(Server.Remote(REMOTE))).first.state.value.route,
        )

        val (failed, _) = offlineThen(BootOutcome.NetworkFailed(Server.Remote(REMOTE)))
        assertEquals(Route.RemoteOffline(REMOTE), failed.state.value.route)
        assertEquals(Busy.None, failed.state.value.busy)
        assertNotNull(failed.state.value.error)
        Unit
    }

    @Test
    fun 退出登录回到启动屏并清掉选择() = runBlocking {
        val port = FakePort(bootOutcome = BootOutcome.Ready(Server.Remote(REMOTE)))
        val controller = controller(port)
        controller.boot().join()
        assertEquals(Route.ChatWelcome(Server.Remote(REMOTE)), controller.state.value.route)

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
    fun 命令抛异常与表外动作都不吊死也不换屏() = runBlocking {
        val failing = FakePort(throwOnIpc = true)
        val failed = controller(failing)
        failed.boot().join()
        failed.send(UiEvent.OpenPicker).join()
        failed.send(UiEvent.PickLocal).join()
        // 探不出来就当 ipc 起不来：落 05，而不是停在「探测中」。
        assertEquals(Route.ServerFailed, failed.state.value.route)
        assertEquals(Busy.None, failed.state.value.busy)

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
}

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

    override suspend fun closeLocal() { calls += "closeLocal" }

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

    override suspend fun closeSession() { calls += "closeSession" }

    override suspend fun logout() { calls += "logout" }
}
