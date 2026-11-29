package com.elegantgx.deepseek.data.reply

import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * 状态层眼里「发一个生成请求」的样子：给请求体，拿事件流。
 *
 * 抽成接口只为让状态层能对着假流测时序（迟到的标题、停止后的事件、错误帧），
 * 生产实现就是 `ApiClient::streamMessage`，鉴权、CSRF、SSE 分帧仍归 `data/net` 与 `data/stream`。
 */
fun interface ReplySource {

    fun stream(body: JsonObject): Flow<StreamEvent>
}

/**
 * 创建回复时要知道的两个开关与一个语言，对应 `src/services/settings.ts` 里 store 直接读的
 * `thinking`/`search`/`locale`。
 *
 * 值由设置层推进来（[kotlinx.coroutines.flow.StateFlow]），状态层不在发送路径上发网络请求：
 * Web 的 `createReply` 读的是内存里的开关，Android 也保持同步读取，避免「发一半才发现设置没加载」。
 */
data class GenerationSettings(
    val thinking: Boolean = false,
    val search: Boolean = false,
    val locale: String = "zh-CN",
)
