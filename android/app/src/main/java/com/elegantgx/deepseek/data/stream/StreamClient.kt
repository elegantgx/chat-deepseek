package com.elegantgx.deepseek.data.stream

import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * `POST /api/v1/stream` 的读取端，对应 web 的 `streamMessage`。
 *
 * 契约（真机实测过，见 `docs/android-render.md` §5.1）：
 * - 响应头 `Content-Type` 不是 `text/event-stream` 时，body 是普通 JSON 错误；
 * - 事件稀疏，`ping` 与未知类型必须忽略，不能当结束；
 * - **收到 `message_stop` 才算正常结束**，在此之前 EOF 一律算 `interrupted`；
 * - 流内 `error` 帧要抛出，而不是当普通事件吞掉。
 *
 * 取消的局限要写清楚：[flow] 里的读是阻塞的，收集方取消后要等下一行到达才会真正停下。
 * 聊天界面落地时若需要「点停止立刻断」，换成 `callbackFlow` + `call.cancel()`；现在不提前抽象。
 */
class StreamClient(
    private val http: OkHttpClient,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    fun stream(request: Request): Flow<StreamEvent> = flow {
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
        try {
            val contentType = response.header("Content-Type").orEmpty()
            if (response.code !in 200..299 || !contentType.contains("text/event-stream")) {
                throw failure(response, contentType)
            }
            val source = response.body?.source()
                ?: throw ApiException(status = 0, code = "protocol", message = "响应没有实体")

            val decoder = SseDecoder()
            val parser = StreamEventParser(json)
            while (true) {
                val line = source.readUtf8Line() ?: break
                for (raw in decoder.push(line)) {
                    val event = translate(raw, parser) ?: continue
                    emit(event)
                    if (event is StreamEvent.MessageStop) {
                        return@flow
                    }
                }
            }
            // 没见到 message_stop 就断了：不推测原因，只标记中断（与 web 一致）。
            throw ApiException(status = 0, code = "interrupted", message = "")
        } finally {
            response.close()
        }
    }.flowOn(Dispatchers.IO)

    private fun translate(raw: RawSseEvent, parser: StreamEventParser): StreamEvent? {
        val payload = runCatching { json.parseToJsonElement(raw.data).jsonObject }.getOrNull()
        if (payload != null) {
            // DeepSeek 透传的错误帧长成 {"error":{"message":...}}，出现在 data 里而不是 HTTP 状态里。
            val error = payload["error"] as? JsonObject
            val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull
            if (message != null) {
                throw ApiException(status = 0, code = "stream", message = message)
            }
        }
        if (raw.event == "error") {
            // 拿不到 JSON 的错误帧：原文抛出去，总比静默丢掉强。
            throw ApiException(status = 0, code = "stream", message = raw.data)
        }
        return payload?.let(parser::parse)
    }

    private fun failure(response: Response, contentType: String): ApiException {
        val text = runCatching { response.body?.string() }.getOrNull().orEmpty()
        val error = runCatching {
            (json.parseToJsonElement(text).jsonObject["error"] as? JsonObject)
        }.getOrNull()
        val code = (error?.get("code") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()

        if (response.code in 200..299) {
            // 200 但不是 SSE：服务端行为异常（比如被中间层改写），按协议错误报。
            return ApiException(status = 0, code = "protocol", message = "响应不是事件流（$contentType）")
        }
        return ApiException(
            status = response.code,
            code = code.ifEmpty { "http" },
            message = message.ifEmpty { "HTTP ${response.code}" },
        )
    }
}
