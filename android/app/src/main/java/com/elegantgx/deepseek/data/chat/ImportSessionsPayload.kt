package com.elegantgx.deepseek.data.chat

import java.io.OutputStream

/**
 * `POST /api/v1/import` 的请求体：`{"sessions":[<session>,…]}`，**流式写出**。
 *
 * 为什么不在调用方拼成一个字符串：官方导出会到几百 MiB，先把全部会话 `toString()` 再
 * `toRequestBody()` 至少要在内存里复制两份，229 MiB 的归档会直接撑爆 ART 堆。这里只暴露
 * 「最后会写多少字节」与「往哪个流写」，body 由 [ApiClient] 交给 OkHttp，逐会话从磁盘
 * 读出来喂给 socket。
 *
 * 放在 `data/chat` 而不是 `data/history`：这是 `ChatSessions` 的入参，放 history 会让
 * `data/chat` 反向依赖导入实现。
 */
interface ImportSessionsPayload {

    /** 请求体的精确字节数（UTF-8）；OkHttp 用它作 `Content-Length`，不许估算。 */
    val byteLength: Long

    /** 会话 id，顺序与请求体里的 `sessions` 数组一致；导入成功后按它重置本地版本。 */
    val sessionIds: List<String>

    /** 调用方负责 flush/close；实现方不关闭 [out]。 */
    fun writeTo(out: OutputStream)
}
