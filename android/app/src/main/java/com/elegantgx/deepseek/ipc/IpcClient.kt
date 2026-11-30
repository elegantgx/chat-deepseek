package com.elegantgx.deepseek.ipc

import org.json.JSONObject
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 内置 Go 后端的 ipc 控制面客户端（stdio + NDJSON，见 docs/ipc.md）。
 *
 * ipc 会并发处理请求，也可能随时推送没有 id 的事件，所以不匹配的行不能丢弃，
 * 统一交给 [onNotice] 显示。请求本身串行发送：ipc 的写方法不保证先后顺序，
 * 客户端必须「等一个响应再发下一个」。
 */
class IpcClient(
    binary: File,
    dataDir: File,
    private val onNotice: (String) -> Unit,
) : Closeable {

    private val process = ProcessBuilder(
        binary.absolutePath,
        "ipc",
        "--data-dir",
        dataDir.absolutePath,
    ).redirectErrorStream(false).start()

    private val input = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))

    /**
     * stdout 由一条专用线程读进队列，[call] 只从队列里取。
     *
     * 为什么不能直接 `readLine()`：那是**无超时**的阻塞读，ipc 只要一次不回话，调用方就永久卡住；
     * 而 [call] 是 `@Synchronized` 的，卡一次等于把这个客户端上后续所有请求一起焊死
     * （真机上表现成「整屏没有按钮 / 点什么都没反应，服务也没停」）。
     * 读线程 + 带超时的取队，是唯一能既阻塞读又有上限的写法。
     */
    private val lines = LinkedBlockingQueue<Any>()

    private var nextId = 1

    /** 超时过一次就认定这个进程不可信：留着它只会继续吞请求，直接换一个新的。 */
    @Volatile
    var isBroken: Boolean = false
        private set

    init {
        // stdout 只有协议行，诊断信息都在 stderr；两条流都必须有人读，否则子进程管道会堵死。
        // 读取本身必须吞掉 IO 异常：子进程被 SIGKILL 时这里必然读到 EOF/错误，
        // 而 Android 上任何线程的未捕获异常都会直接杀掉整个进程。
        Thread {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { lines.put(it) }
            }.also { lines.offer(CLOSED) }
        }.apply {
            isDaemon = true
            start()
        }
        Thread {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { onNotice("stderr: $it") }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    /**
     * 发一个请求并返回原始响应行；事件与其它响应转给 [onNotice]。
     *
     * 超时上限是**必须**的（见 [lines] 的注释）。超时后标记 [isBroken]，
     * 让 [LocalServer] 下次取客户端时换掉这个进程——一个不回话的 ipc 留着只会继续吞请求。
     */
    @Synchronized
    fun call(
        method: String,
        params: JSONObject = JSONObject(),
        timeout: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        check(!isBroken) { "ipc 已失联，需要重新拉起" }
        val id = nextId++
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
        input.write(request.toString())
        input.newLine()
        input.flush()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)
        while (true) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) {
                isBroken = true
                throw IllegalStateException("ipc 无响应（$method 超过 ${timeout}ms）")
            }
            val line = lines.poll(remaining, TimeUnit.NANOSECONDS)
                ?: run {
                    isBroken = true
                    throw IllegalStateException("ipc 无响应（$method 超过 ${timeout}ms）")
                }
            if (line === CLOSED) {
                isBroken = true
                throw IllegalStateException("ipc 已退出（exit=${exitDescription()}）")
            }
            val text = line as String
            if (JSONObject(text).optInt("id", Int.MIN_VALUE) == id) {
                return text
            }
            onNotice(text)
        }
    }

    /** 关闭 stdin 是 ipc 的优雅退出信号，它退出时会一并回收托管的 serve 子进程。 */
    override fun close() {
        runCatching { input.close() }
        if (!process.waitFor(2, TimeUnit.SECONDS)) {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
            }
        }
    }

    /**
     * 模拟「App 进程被杀」：不发关闭信号，直接 SIGKILL。
     *
     * 优雅退出会吊销并删除会话文件（见 docs/ipc.md 的会话生命周期），而真机上
     * App 被系统杀掉时 ipc 收不到关闭信号，会话文件会留在数据目录里供下次启动复用。
     * 验证「登录态能否跨进程复用」必须走这条路径，用 [close] 验出来的结论是反的。
     */
    fun kill() {
        process.destroyForcibly()
        runCatching { process.waitFor(3, TimeUnit.SECONDS) }
        runCatching { input.close() }
    }

    private fun exitDescription(): String =
        if (process.isAlive) "运行中" else process.exitValue().toString()

    private companion object {
        /**
         * 单个 RPC 的上限。取值要盖住最慢的正常操作（`service.stop` 是 SIGTERM 等 5s + 强杀等 3s），
         * 又不能让界面等太久——宁可报错换进程，也不要让用户看着一屏没有按钮的界面。
         */
        const val DEFAULT_TIMEOUT_MS = 30_000L

        /** stdout 读到 EOF 时压进队列的哨兵；用对象而不是字符串，免得跟真实响应行撞上。 */
        val CLOSED = Any()
    }
}

/**
 * ipc 返回的错误信封。`code` 是**字符串**（见 `docs/ipc.md` 的错误码表），
 * 调用方按它分流：`unauthenticated` 是「密码不对」和「会话过期」共用的那个码。
 *
 * 继承 [IllegalStateException] 是为了不惊动既有的 catch；需要分流的调用方再按类型抓。
 */
class IpcError(
    val code: String,
    val detail: String,
) : IllegalStateException("ipc 返回错误 $code: $detail")

/**
 * 取响应的 `result` 字段；错误信封直接抛出，避免把错误当成数据继续往下走。
 * 放在 ipc 包里，main 与 debug 源集共用一份，省得两处各写一个半对不的解析。
 */
internal fun rpcResult(line: String): JSONObject {
    val response = JSONObject(line)
    val error = response.optJSONObject("error")
    if (error != null) {
        throw IpcError(error.optString("code"), error.optString("message"))
    }
    return response.getJSONObject("result")
}
