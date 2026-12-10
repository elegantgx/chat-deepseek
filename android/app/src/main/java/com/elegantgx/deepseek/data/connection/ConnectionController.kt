package com.elegantgx.deepseek.data.connection

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 状态机的执行器：**收事件 → 查表转移 → 发命令 → 把结果当事件再喂回去**。
 * 这一层没有任何「如果……就去……」，分支都在 [transition] 与 [effects] 两张纯函数表里。
 *
 * 一把 [gate] 把整条链路（含命令回报）锁成串行，避免两个事件基于已被推翻的状态做决定。
 * 进程级单例：Activity 重建不能重来一次冷启动。
 */
@Singleton
class ConnectionController @Inject constructor(
    private val port: ConnectionPort,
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
                dispatch(UiEvent.Boot)
            }
        }
    }

    /**
     * 界面发来的一个动作。立即返回，真正的推进在后台串行进行。
     *
     * 上一步还没走完时事件在门口排队；命令的回报也走同一把锁，状态永远一步一步推进。
     */
    fun send(event: UiEvent): Job {
        return scope.launch {
            gate.withLock { dispatch(event) }
        }
    }

    /**
     * 走一步：先转移，再执行命令，把结果当事件递归回灌。每条命令最多回报一个事件、
     * 回报的事件不再发命令，所以递归深度天然是 1。
     */
    private suspend fun dispatch(event: UiEvent) {
        val before = _state.value
        val after = transition(before, event)
        if (after != before) {
            _state.value = after
        }
        for (effect in effects(before, event)) {
            val report = run(effect)
            if (report != null) {
                dispatch(report)
            }
        }
        // 过程屏不等用户：落上去就自己往前走一步（08 → 09）。走之前先把这一屏该被看见的
        // 部分停够：08 的第三步对钩是在落屏之后才画上去的，立刻跳走等于没画（见 InitPacing）。
        autoAdvance(_state.value)?.let { event ->
            val dwell = InitPacing.autoAdvanceDwell(_state.value)
            if (dwell > 0) delay(dwell)
            dispatch(event)
        }
    }

    /**
     * 执行一条命令，返回它要回报的事件。**超时与异常都必须变成事件**：否则状态机会永远停在
     * busy 上（一直「正在启动…」，一个按钮都没有）。
     */
    private suspend fun run(effect: Effect): UiEvent? = try {
        withTimeout(EFFECT_TIMEOUT_MS) { execute(effect) }
    } catch (e: TimeoutCancellationException) {
        Log.w(TAG, "${effect.javaClass.simpleName} 超时（${EFFECT_TIMEOUT_MS}ms）")
        failureOf(effect)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "${effect.javaClass.simpleName} 抛异常", e)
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
            // 初始化本身通常不到一秒；04 的三步卡需要「一步步推进」的可读时间（稿子画的是
            // 过程中间态，不是一闪而过）。这里按最短展示时长兜一下，动画本身在
            // [com.elegantgx.deepseek.ui.screens.ServerPreparingScreen] 里按同一个步长走。
            Effect.InitLocalData -> {
                val startedAt = System.nanoTime()
                if (port.initLocalData()) {
                    val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                    val remaining = InitPacing.MIN_DISPLAY_MS - elapsedMs
                    if (remaining > 0) delay(remaining)
                    UiEvent.InitFinished
                } else {
                    UiEvent.InitFailed
                }
            }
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
        const val TAG = "ConnectionController"

        /**
         * 单条命令的上限。比 ipc 单次 RPC 的 30s 再宽一点：一条命令可能包含
         * 「起 ipc → 起 serve → 登录 → 拉列表」几步，但绝不接受「无限等」。
         */
        const val EFFECT_TIMEOUT_MS = 120_000L
    }
}
