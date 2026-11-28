package com.elegantgx.deepseek.ipc

import java.io.Closeable
import java.io.File

/**
 * 进程级的 ipc 持有者：保证整个 App 只有**一个** ipc 子进程。
 *
 * 为什么必须单例：ipc 会独占数据目录里的会话文件，两个 ipc 会各自去起 serve，
 * 后起的那个撞上 SQLite 锁直接失败。Activity 重建、`am start` 再来一次都不能多开。
 *
 * 生命周期跟 App 进程走：App 一死，内核关掉 stdin 写端，ipc 读到 EOF 自行退出并回收 serve
 * （见 `docs/ipc.md` §4.9），所以这里不需要、也不应该主动保活。
 */
class LocalServer(private val dataDir: File, private val binary: File) : Closeable {

    /** ipc 的 stderr 与事件行；由界面决定怎么显示，这里不做缓冲。 */
    @Volatile
    var onNotice: ((String) -> Unit)? = null

    /** 每拉起一个 ipc 进程时回调一次。用于验证「一个 App 进程只该有一个 ipc」。 */
    @Volatile
    var onSpawn: (() -> Unit)? = null

    private var client: IpcClient? = null

    /** 取当前 ipc；没有就拉起一个。之后一直复用同一个进程。 */
    @Synchronized
    fun client(): IpcClient = client ?: connect().also { client = it }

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
        return IpcClient(binary, dataDir) { line -> onNotice?.invoke(line) }
    }
}
