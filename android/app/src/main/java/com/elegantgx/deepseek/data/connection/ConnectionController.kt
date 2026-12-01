package com.elegantgx.deepseek.data.connection

import com.elegantgx.deepseek.data.text.logText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import com.elegantgx.deepseek.di.ClientLog
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 状态机的执行器：**收事件 → 查表转移 → 发命令 → 把结果当事件再喂回去**。
 *
 * 这一层里没有任何「如果……就去……」。所有分支要么在 [transition] 的表里，
 * 要么在 [effects] 的命令表里，两处都是纯函数、都有测试。这里只剩机械动作。
 *
 * **为什么所有事件串行**：现在命令会真的发网络/起进程，两个事件交错时后到的可能基于
 * 已经被推翻的状态做决定（旧代码里「登出请求在飞时用户又点了连接」就是这个坑）。
 * 一把 [gate] 把整条链路锁成串行，命令的回报也在这把锁里回灌，所以状态推进永远是一步一步的。
 *
 * 进程级单例：Activity 重建不能重来一次冷启动，[boot] 自己幂等。
 */
@Singleton
class ConnectionController @Inject constructor(
    private val port: ConnectionPort,
    /** 同一份 `client.log`；命令超时/抛异常必须留痕，否则真机上只看到「卡住」。 */
    @ClientLog private val logFile: File,
) {

    private val _state = MutableStateFlow(UiState())

    /** 界面只订阅这一条。 */
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 事件与命令的串行锁；命令的回报也在这把锁里回灌。 */
    private val gate = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 冷启动只做一次；Activity 重建（真机上实测 5 次 onCreate）不能重跑。 */
    private var booted = false

    /**
     * 冷启动。重复调用是 no-op。
     *
     * 返回 [kotlinx.coroutines.Job] 只是为了能在测试里 `join()` 等它走完；
     * 界面不需要也不该等——它只订阅 [state]。
     */
    fun boot(): Job {
        return scope.launch {
            gate.withLock {
                if (booted) return@withLock
                booted = true
                // 一次进程只有一段日志：太长就整段丢掉重来，绝不在中途清空——
                // 排查时最怕的正是「后半段没了」。
                runCatching { if (logFile.length() > LOG_LIMIT) logFile.writeText("") }
                log("──── 进程启动 ────")
                dispatch(UiEvent.Boot)
            }
        }
    }

    /**
     * 界面发来的一个动作。立即返回，真正的推进在后台串行进行。
     *
     * 上一步还没走完时这里要**留一行**：界面上的按钮已经按出涟漪了，但事件还在门口排队。
     * 不记的话，真机上就只剩「点了没反应」，看不出是排队还是被忽略。
     */
    fun send(event: UiEvent): Job {
        return scope.launch {
            if (gate.isLocked) log("排队 ${describe(event)}（上一步还没走完）")
            gate.withLock { dispatch(event) }
        }
    }

    /**
     * 走一步：先转移，再执行这一步要求的命令，把命令的结果当事件递归回灌。
     *
     * 递归而不是循环，是因为每条命令最多回报一个事件、回报的事件不会再发命令（表里没有
     * 「命令的结果直接产生命令」的边），所以深度天然是 1。真正的顺序写在 [effects] 里。
     */
    private suspend fun dispatch(event: UiEvent) {
        val before = _state.value
        val after = transition(before, event)
        if (after != before) {
            _state.value = after
            log("${before.route.label()} --${describe(event)}--> ${after.route.label()}")
        } else {
            // 表外的事件就是显式的「不管」：记下来，免得以后看日志时以为事件没送到。
            log("${before.route.label()} 忽略 ${describe(event)}")
        }
        for (effect in effects(before, event)) {
            log("命令 ${describe(effect)}（在 ${before.route.label()}）")
            val report = run(effect)
            if (report != null) {
                dispatch(report)
            }
        }
        // 过程屏不等用户：落上去就自己往前走一步（08 → 09）。
        autoAdvance(_state.value)?.let { dispatch(it) }
    }

    /**
     * 执行一条命令，返回它要回报的事件；没什么可报的返回 null。
     *
     * **超时与异常都必须变成事件**：命令卡住或抛异常时，如果没有回报事件，
     * 状态机会永远停在那个 busy 上（比如一直显示「正在启动…」，一个按钮都没有）。
     * 所以这里宁可报一个「失败」，也不能让「没有下文」成为可能。
     */
    private suspend fun run(effect: Effect): UiEvent? = try {
        withTimeout(EFFECT_TIMEOUT_MS) { execute(effect) }
    } catch (e: TimeoutCancellationException) {
        log("✗ ${describe(effect)} 超时（${EFFECT_TIMEOUT_MS}ms）")
        failureOf(effect)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        log("✗ ${describe(effect)} 抛异常：${e.javaClass.simpleName}: ${e.message}")
        failureOf(effect)
    }

    private suspend fun execute(effect: Effect): UiEvent? = when (effect) {
            Effect.Boot -> port.boot().toEvent()
            Effect.StartIpc -> port.startIpc()?.let {
                UiEvent.IpcReady(it.initialized, it.sessionReady, it.serveRunning)
            } ?: UiEvent.IpcFailed
            Effect.CloseLocal -> {
                port.closeLocal()
                null
            }
            Effect.InitLocalData -> if (port.initLocalData()) UiEvent.InitFinished else UiEvent.InitFailed
            is Effect.CreateOwner -> when (val outcome = port.createOwner(effect.username, effect.password)) {
                LoginOutcome.Ok -> UiEvent.AccountCreated
                is LoginOutcome.Rejected -> UiEvent.InputRejected(outcome.message)
                else -> UiEvent.AccountRejected
            }
            Effect.StartServe -> port.startServe().toEvent()
            Effect.RestartServe -> port.restartServe().toEvent()
            Effect.StopServe -> if (port.stopServe()) UiEvent.ServeStopped else UiEvent.ServeFailed
            is Effect.Probe -> when (port.probe(effect.origin)) {
                // 成功要带上「测通的是哪个地址」：14 自己不存地址，不带回去就说不清测了谁。
                ProbeOutcome.Ok -> UiEvent.ProbeOk(effect.origin)
                ProbeOutcome.Failed -> UiEvent.ProbeFailed
            }
            is Effect.ReconnectRemote -> port.reconnectRemote(effect.origin).toEvent()
            is Effect.Login -> port.login(effect.server, effect.username, effect.password).toEvent()
            Effect.CloseSession -> {
                port.closeSession()
                null
            }
            Effect.Logout -> {
                port.logout()
                null
            }
        }

    /** 命令没跑成时，用这条链上**本来就有的**失败事件收尾，不新造状态。 */
    private fun failureOf(effect: Effect): UiEvent? = when (effect) {
        Effect.Boot -> UiEvent.BootedIpcFailed
        Effect.StartIpc -> UiEvent.IpcFailed
        Effect.InitLocalData -> UiEvent.InitFailed
        is Effect.CreateOwner -> UiEvent.AccountRejected
        Effect.StartServe, Effect.RestartServe, Effect.StopServe -> UiEvent.ServeFailed
        is Effect.Probe -> UiEvent.ProbeFailed
        is Effect.ReconnectRemote -> UiEvent.BootedNetworkFailed(Server.Remote(effect.origin))
        is Effect.Login -> UiEvent.RequestFailed
        // 收尾类命令失败了也只是收尾：尽力而为，不该改变用户看到的屏。
        Effect.CloseLocal, Effect.CloseSession, Effect.Logout -> null
    }

    /**
     * 日志里的事件名。**密码永远不进来**：`SubmitAccount` / `SubmitLogin` 的 `toString()`
     * 会把明文密码写进文件，而这份文件是要被 `adb pull` 出去看的。
     */
    private fun describe(event: UiEvent): String = when (event) {
        is UiEvent.SubmitAccount -> "提交账户（user=${event.username}）"
        is UiEvent.SubmitLogin -> "提交登录（user=${event.username}）"
        is UiEvent.SubmitOrigin -> "提交地址（${event.origin}）"
        is UiEvent.InputRejected -> "输入被拒（${event.message.logText()}）"
        else -> event.toString().removePrefix("UiEvent.")
    }

    /**
     * 日志里的命令名。`Effect.CreateOwner` / `Effect.Login` 带着明文密码，
     * **绝不能**用 `toString()` 落盘——这份文件是要被 `adb pull` 出去贴给人看的。
     */
    private fun describe(effect: Effect): String = when (effect) {
        is Effect.CreateOwner -> "CreateOwner(user=${effect.username})"
        is Effect.Login -> "Login(server=${effect.server.log()}, user=${effect.username})"
        is Effect.Probe -> "Probe(${effect.origin})"
        is Effect.ReconnectRemote -> "ReconnectRemote(${effect.origin})"
        else -> effect.toString().removePrefix("Effect.")
    }

    private fun log(line: String) {
        runCatching { logFile.appendText("[controller] $line\n") }
    }

    private fun ServeEntry.toEvent(): UiEvent = when (this) {
        ServeEntry.Started -> UiEvent.ServeStarted
        ServeEntry.Failed -> UiEvent.ServeFailed
        ServeEntry.NeedLogin -> UiEvent.ServeNeedLogin
    }

    private fun BootOutcome.toEvent(): UiEvent = when (this) {
        BootOutcome.NoProfile -> UiEvent.BootedNoProfile
        BootOutcome.NoCredential -> UiEvent.BootedNoCredential
        BootOutcome.Uninitialized -> UiEvent.BootedUninitialized
        is BootOutcome.NeedLogin -> UiEvent.BootedNeedLogin(server)
        is BootOutcome.AuthExpired -> UiEvent.BootedAuthExpired(server)
        is BootOutcome.Ready -> UiEvent.BootedReady(server)
        BootOutcome.ServeFailed -> UiEvent.BootedServeFailed
        BootOutcome.IpcFailed -> UiEvent.BootedIpcFailed
        is BootOutcome.NetworkFailed -> UiEvent.BootedNetworkFailed(server)
    }

    private fun LoginOutcome.toEvent(): UiEvent = when (this) {
        LoginOutcome.Ok -> UiEvent.LoginOk
        LoginOutcome.BadCredential -> UiEvent.LoginFailed
        LoginOutcome.NetworkFailed -> UiEvent.RequestFailed
        is LoginOutcome.Rejected -> UiEvent.InputRejected(message)
    }

    private companion object {
        /**
         * 单条命令的上限。比 ipc 单次 RPC 的 30s 再宽一点：一条命令可能包含
         * 「起 ipc → 起 serve → 登录 → 拉列表」几步，但绝不接受「无限等」。
         */
        const val EFFECT_TIMEOUT_MS = 120_000L

        /** 单次进程的日志上限；只在新进程启动时判一次（见 [boot]）。 */
        const val LOG_LIMIT = 256 * 1024L
    }
}
