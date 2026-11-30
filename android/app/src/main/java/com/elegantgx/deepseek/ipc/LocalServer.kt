package com.elegantgx.deepseek.ipc

import com.elegantgx.deepseek.di.DataDir
import com.elegantgx.deepseek.di.NativeBinary
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 进程级的 ipc 持有者：保证整个 App 只有**一个** ipc 子进程。
 *
 * 为什么必须单例：ipc 会独占数据目录里的会话文件，两个 ipc 会各自去起 serve，
 * 后起的那个撞上 SQLite 锁直接失败。Activity 重建、`am start` 再来一次都不能多开。
 * 所以它由 Hilt 在进程级提供（`@Singleton`），界面只注入、不构造。
 *
 * 生命周期跟 App 进程走：App 一死，内核关掉 stdin 写端，ipc 读到 EOF 自行退出并回收 serve
 * （见 `docs/ipc.md` §4.9），所以这里不需要、也不应该主动保活。
 */
@Singleton
class LocalServer @Inject constructor(
    @DataDir private val dataDir: File,
    @NativeBinary private val binary: File,
) : Closeable {

    /** ipc 的 stderr 与事件行；由界面决定怎么显示，这里不做缓冲。 */
    @Volatile
    var onNotice: ((String) -> Unit)? = null

    /** 每拉起一个 ipc 进程时回调一次。用于验证「一个 App 进程只该有一个 ipc」。 */
    @Volatile
    var onSpawn: (() -> Unit)? = null

    private var client: IpcClient? = null

    /**
     * 看当前有没有活着的 ipc，**不拉起新的**。
     *
     * 「离开本机」这类收尾动作要用它：手边没有 ipc 就说明本来也没什么可停的，
     * 为了关一个不存在的东西先把进程拉起来，既慢又会在诊断日志里留下假象。
     */
    @Synchronized
    fun peek(): IpcClient? = client

    /**
     * 取当前 ipc；没有就拉起一个。之后一直复用同一个进程。
     *
     * 失联过的客户端（RPC 超时）必须换掉：它可能还卡着一次永不返回的读，
     * 留着它等于让之后每一个请求都排在一个死掉的读后面。
     */
    @Synchronized
    fun client(): IpcClient {
        val cached = client
        if (cached != null && !cached.isBroken) return cached
        if (cached != null) {
            onNotice?.invoke("ipc 失联，换一个新的")
            runCatching { cached.close() }
        }
        return connect().also { client = it }
    }

    /**
     * 丢弃现有 ipc（SIGKILL，模拟进程被杀）并换一个新的。
     *
     * 只能用于诊断与验证：正常路径不该重启 ipc，硬杀会跳过会话文件的吊销与清理。
     */
    @Synchronized
    fun restart(): IpcClient {
        client?.let { runCatching { it.kill() } }
        return connect().also { client = it }
    }

    /** 优雅关闭（关 stdin）；ipc 退出时会一并回收托管的 serve。 */
    @Synchronized
    override fun close() {
        client?.let { runCatching { it.close() } }
        client = null
    }

    private fun connect(): IpcClient {
        onSpawn?.invoke()
        val fresh = IpcClient(binary, dataDir) { line -> onNotice?.invoke(line) }
        // 监听地址必须在 serve 启动之前钉成 `127.0.0.1:0`：固定 8090 会和「同时装着上一版」
        // 或者别的程序抢端口，只有内核分配才安全。真实端口从 `service.start` 的回报里取、
        // 不落盘（见 `docs/android-product.md` §6）。
        //
        // 放在这里而不是某个界面里，是因为它是「壳对后端」的职责：config.json 会被卸载重装、
        // 清理数据重建，默认值 8090 随时可能回来，所以每拉起一个 ipc 都重钉一次，代价是一次空转 RPC。
        pinEphemeralListen(fresh)
        return fresh
    }

    /**
     * 把 `config.listen` 重钉成 `127.0.0.1:0`。
     *
     * 恢复备份后要再调一次：备份里的 `config.json` 可能带着旧的固定端口（比如 8090），
     * 直接起 serve 会和别的程序抢端口，也破坏「本机只监听回环、端口由内核分配」这条约束。
     * 没有活着的 ipc 时什么都不做——下次 [connect] 会钉。
     */
    fun pinEphemeralListen(ipc: IpcClient? = peek()) {
        val target = ipc ?: return
        runCatching { rpcResult(target.call("config.set", JSONObject().put("listen", EPHEMERAL_LISTEN))) }
            .onSuccess { onNotice?.invoke("listen 钉为 $EPHEMERAL_LISTEN（端口由内核分配）") }
            .onFailure { error -> onNotice?.invoke("钉 listen 失败：${error.message}") }
    }

    private companion object {
        const val EPHEMERAL_LISTEN = "127.0.0.1:0"
    }
}
