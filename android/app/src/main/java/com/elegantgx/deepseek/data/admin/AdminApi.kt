package com.elegantgx.deepseek.data.admin

import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

/**
 * 管理面 RPC 的唯一入口。
 *
 * 参数用 Kotlin 的 `Map`、结果用 JSON 字符串，而**不是** `JSONObject`：
 * Android 的 `org.json` 在 JVM 单测里是空壳（方法全部 "not mocked"），
 * 把 `JSONObject` 带进管理面，等于把「参数怎么拼、错误怎么归一」锁死在真机上。
 * 真正的 `JSONObject` 只出现在 [IpcAdminApi] 这一层适配器里。
 */
interface AdminApi {
    suspend fun call(method: String, params: Map<String, Any?> = emptyMap()): String
}

class IpcAdminApi @Inject constructor(
    private val local: LocalServer,
) : AdminApi {

    override suspend fun call(method: String, params: Map<String, Any?>): String =
        withContext(Dispatchers.IO) {
            // `IpcClient.call` 是阻塞读，必须离开主线程；超时由 ipc 客户端自己兜住。
            rpcResult(local.client().call(method, toJson(params))).toString()
        }

    private fun toJson(params: Map<String, Any?>): JSONObject {
        val payload = JSONObject()
        for ((key, value) in params) {
            payload.put(key, if (value is List<*>) JSONArray(value) else value)
        }
        return payload
    }
}
