package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 本机服务的地址只能问 ipc：`serve` 监听 `127.0.0.1:0`，端口每次启动都由内核分配
 * （见 `docs/android-product.md` §6），所以 App 自己算不出来、也不该把上一次的端口存下来。
 *
 * 不缓存结果：每次要发请求前问一次，代价是一次 ipc 往返；缓存反而要处理
 * 「服务重启了但缓存还指着旧端口」这种没人愿意 debug 的状态。
 */
class LocalTargetResolver(private val local: LocalServer) {

    /** 服务没在跑 → null（调用方据此提示「先启动本机服务」，而不是发一个必然失败的请求）。 */
    suspend fun resolve(): ServerTarget? = withContext(Dispatchers.IO) {
        val status = rpcResult(local.client().call("system.status"))
        val service = status.getJSONObject("service")
        if (service.optString("state") != "running") {
            return@withContext null
        }
        when (val listen = service.optString("listen")) {
            "" -> null
            else -> ServerTarget.Local(listen)
        }
    }
}
