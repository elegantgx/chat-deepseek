package com.elegantgx.deepseek.dev

import android.util.Log
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.ipc.IpcClient
import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * 一次性的架构自检：验证 Kotlin 壳能正确驱动内置 Go 后端。
 *
 * 只验证「连接」本身，不承载任何产品界面；验完即删。每步都打 logcat（tag [TAG]）
 * 与界面同一份文本，失败时停在原地并保留原始协议行，避免把错误猜成结论。
 */
internal object SelfCheck {

    private const val TAG = "DSCHECK"

    /** 仅用于本机验证的临时账户；数据目录随卸载一起消失。 */
    private const val USERNAME = "owner"
    private const val PASSWORD = "verify-pass-2026"

    /** 驻留模式留下的 ipc；再跑一次自检前先清掉，避免堆出多个 ipc 抢同一份会话文件。 */
    private var resident: IpcClient? = null

    /** 驻留模式用 intent 启动就够：`adb shell am start … --ez resident true`。 */
    const val EXTRA_RESIDENT = "resident"

    /** 端口交给内核挑（`:0`）：ipc 从 serve 的启动输出解析真实地址后回报。 */
    private const val EPHEMERAL_LISTEN = "127.0.0.1:0"

    /**
     * 自检分层：握手、登录与会话持久、服务启停、HTTP 数据面、收尾。
     *
     * [keepAlive] 为真时收尾不停服务、也不杀 ipc：用来验证「App 进程死亡后子进程会不会跟着死」。
     * 那个结论只能从外部（adb）观测，所以这里只负责把进程留在后台并把 pid 写进报告。
     */
    fun run(
        dataDir: File,
        binary: File,
        http: OkHttpClient,
        keepAlive: Boolean = false,
        sink: (String) -> Unit,
    ) {
        var client: IpcClient? = null
        fun log(line: String) {
            Log.i(TAG, line)
            sink(line)
        }

        try {
            resident?.let { runCatching { it.kill() } }
            resident = null
            log("数据目录 ${dataDir.absolutePath}")
            log("二进制  ${binary.absolutePath}（可执行=${binary.canExecute()}）")

            // L1：拉起进程并握手。能走到这里就说明 exec 与 SELinux 这两关过了。
            client = open(binary, dataDir, ::log)
            val caps = rpcResult(client.call("system.capabilities"))
            log("L1 握手 ipcVersion=${caps.optInt("ipcVersion", -1)} platform=${caps.optString("platform")}")
            log("L1 方法数 ${caps.optJSONArray("methods")?.length() ?: 0}")

            // L2：建 Owner 或登录，再确认登录态写进了固定文件。
            val before = rpcResult(client.call("auth.whoami"))
            log("L2 初见 authenticated=${before.optBoolean("authenticated")} initialized=${before.optBoolean("initialized")}")
            val credentials = JSONObject().put("username", USERNAME).put("password", PASSWORD)
            val authMethod = if (before.optBoolean("initialized")) "auth.login" else "auth.setup"
            rpcResult(client.call(authMethod, credentials))
            val after = rpcResult(client.call("auth.whoami"))
            log("L2 $authMethod 后 authenticated=${after.optBoolean("authenticated")} 用户=${after.optString("username")}")
            check(after.optBoolean("authenticated")) { "登录态没有建立" }

            val sessionFile = File(dataDir, "sessions/ipc.json")
            log("L2 会话文件 存在=${sessionFile.exists()} 字节=${sessionFile.length()}")

            // L2 的关键一步：按真机的方式「杀掉进程」，再看登录态还在不在。
            // 不能用 close()：那是优雅退出，Go 侧会主动吊销并删除会话文件，
            // 验出来的结论会是反的（见 IpcClient.kill 的注释）。
            log("L2 杀掉 ipc 进程（模拟 App 被杀），再拉一个新的")
            client.kill()
            client = open(binary, dataDir, ::log)
            val revived = rpcResult(client.call("auth.whoami"))
            log("L2 重启后 authenticated=${revived.optBoolean("authenticated")} 用户=${revived.optString("username")}")
            check(revived.optBoolean("authenticated")) { "重启后登录态丢失（会话文件没有跨进程复用）" }

            // L3：数据面。配置写 `127.0.0.1:0`，让内核挑端口；ipc 从 serve 的启动输出
            // 解析真实地址后回报。所以这里既验「HTTP 面能连上」，也验「动态端口回报正确」。
            rpcResult(client.call("config.set", JSONObject().put("listen", EPHEMERAL_LISTEN)))
            val started = rpcResult(client.call("service.start"))
            // service.* 的结果是扁平的 {state,pid,listen}（internal/ipc/service.go），不是嵌套对象。
            val listen = started.optString("listen").orEmpty()
            log("L3 service.start state=${started.optString("state")} pid=${started.optInt("pid")} listen=$listen")
            check(listen.startsWith("127.0.0.1:")) { "监听地址不是回环：$listen" }
            val port = listen.substringAfterLast(':').toIntOrNull() ?: 0
            check(port > 0) { "没有回报真实端口（拿到配置值 $listen，说明 ipc 没解析 serve 的启动输出）" }
            log("L3 动态端口 OK：$EPHEMERAL_LISTEN → 实际 $port")
            val healthy = awaitHealthy(http, "http://$listen/healthz", ::log)
            check(healthy) { "/healthz 没有在超时内返回 200" }
            log("L3 /healthz OK")

            // L4：数据面。只验 /healthz 说明不了鉴权，这里真登录一次再打业务接口。
            // Key 由构建参数注入（见 app/build.gradle.kts），没传就整段跳过。
            DataPlaneCheck.run("http://$listen", BuildConfig.VERIFY_API_KEY, http, ::log)

            if (keepAlive) {
                // 驻留模式：ipc 与 serve 都留着，等 App 被杀后从外部看它们还在不在。
                // 心跳既证明「子进程确实还活着」，也给强制停止的时刻留下时间参照点：
                // 报告最后一行心跳的序号就是 App 被杀死前存活了多久。
                log("L6 驻留 serve pid=${started.optInt("pid")} listen=$listen")
                log("L6 检查方式：adb shell ps -A | grep chatd（应看到 ipc 与 serve 两条）")
                resident = client
                repeat(12) { index ->
                    Thread.sleep(5_000)
                    val beat = runCatching {
                        val status = rpcResult(client.call("system.status"))
                        "state=${status.getJSONObject("service").optString("state")} " +
                            "listen=${status.getJSONObject("service").optString("listen")}"
                    }.getOrElse { "ipc 已不可用：${it.javaClass.simpleName}" }
                    log("L6 心跳 ${index + 1}/12 ${(index + 1) * 5}s $beat")
                }
                log("L6 驻留结束（60s 到）")
            } else {
                rpcResult(client.call("service.stop"))
                log("L5 服务已停止")
                log("全部通过：Kotlin 壳 ↔ Go 后端 可用")
            }
        } catch (e: Throwable) {
            log("✗ 失败：${e.javaClass.simpleName}: ${e.message}")
        } finally {
            // 收尾也用 kill：优雅退出会删掉会话文件，导致自检跑完后
            // `ls files/data/sessions` 看到空目录，和报告里的「存在=true」自相矛盾。
            // 驻留模式例外：杀掉子进程就没什么可观察的了。
            if (!keepAlive) {
                runCatching { client?.kill() }
            }
        }
    }

    /**
     * 整轮检查的最后一步：停掉 **D/E 段**起的那个 serve，再丢弃它用的 ipc。
     *
     * 为什么不放在各段自己收尾：清测试 Key 需要一个活着的服务，而「谁先停」这件事一旦
     * 分散在几段里，后排的检查就会拿着旧端口去连（本地实测踩过 `ConnectException`）。
     * 所以服务活到全部检查跑完，由调用方统一收。
     */
    fun shutdown(local: LocalServer, log: (String) -> Unit) {
        runCatching { rpcResult(local.client().call("service.stop")) }
            .onSuccess { log("L7 服务已停止 state=${it.optString("state")}") }
            .onFailure { log("L7 停服务失败：${it.javaClass.simpleName}: ${it.message}") }
        // 同样硬杀：优雅退出会删掉会话文件，报告里「会话文件 存在=true」就无从复现。
        runCatching { local.client().kill() }
    }

    private fun open(binary: File, dataDir: File, log: (String) -> Unit): IpcClient =
        IpcClient(binary, dataDir) { line -> log("ipc: $line") }

    /** serve 刚起来时端口未必立刻可连，按短间隔重试而不是一次性判定失败。 */
    private fun awaitHealthy(http: OkHttpClient, url: String, log: (String) -> Unit): Boolean {
        repeat(20) { attempt ->
            val code = runCatching { httpStatus(http, url) }.getOrElse { -1 }
            if (code == 200) {
                return true
            }
            if (attempt == 19) {
                log("L3 最后一次尝试 /healthz → $code")
            }
            Thread.sleep(250)
        }
        return false
    }

    /** 探活走 OkHttp：数据层将来用的就是它，别用一个库验通、再换另一个库上线。 */
    private fun httpStatus(http: OkHttpClient, url: String): Int {
        val client = http.newBuilder()
            .connectTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(2, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val response = client.newCall(Request.Builder().url(url).get().build()).execute()
        return try {
            response.code
        } finally {
            response.close()
        }
    }
}
