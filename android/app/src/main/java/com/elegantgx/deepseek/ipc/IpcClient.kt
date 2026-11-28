package com.elegantgx.deepseek.ipc

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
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
    private val output = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))

    private var nextId = 1

    init {
        // stdout 只有协议行，诊断信息都在 stderr；不读会把子进程管道堵死。
        // 读取本身必须吞掉 IO 异常：子进程被 SIGKILL 时这里必然读到 EOF/错误，
        // 而 Android 上任何线程的未捕获异常都会直接杀掉整个进程。
        Thread {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).forEachLine { onNotice("stderr: $it") }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    /** 发一个请求并返回原始响应行；事件与其它响应转给 [onNotice]。 */
    @Synchronized
    fun call(method: String, params: JSONObject = JSONObject()): String {
        val id = nextId++
        val request = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", params)
        input.write(request.toString())
        input.newLine()
        input.flush()
        while (true) {
            val line = output.readLine()
                ?: throw IllegalStateException("ipc 已退出（exit=${exitDescription()}）")
            if (JSONObject(line).optInt("id", Int.MIN_VALUE) == id) {
                return line
            }
            onNotice(line)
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
        runCatching { output.close() }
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
        runCatching { output.close() }
    }

    private fun exitDescription(): String =
        if (process.isAlive) "运行中" else process.exitValue().toString()
}

/**
 * 取响应的 `result` 字段；错误信封直接抛出，避免把错误当成数据继续往下走。
 * 放在 ipc 包里，main 与 debug 源集共用一份，省得两处各写一个半对不的解析。
 */
internal fun rpcResult(line: String): JSONObject {
    val response = JSONObject(line)
    val error = response.optJSONObject("error")
    if (error != null) {
        throw IllegalStateException("ipc 返回错误 ${error.optInt("code")}: ${error.optString("message")}")
    }
    return response.getJSONObject("result")
}
