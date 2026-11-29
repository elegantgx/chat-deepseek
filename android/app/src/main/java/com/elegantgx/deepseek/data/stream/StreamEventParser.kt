package com.elegantgx.deepseek.data.stream

import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * `data:` 负载 → 类型化事件，对应 `src/services/api/parseEvent.ts` 的 `readMessageEvent`。
 *
 * 判据沿用 web 版的**严格**风格：认不出的 `type`、缺字段的帧、白名单外的 `stop_reason`
 * 一律丢弃。宁可少一个事件，也不要把半个事件传下去让界面自己判断。
 *
 * 唯一的放宽：`server_tool_use` / `web_search_tool_result` / `web_fetch_tool_result` / `tool_use`
 * 不在这里校验内部结构，原样装进 [ContentBlock.Opaque]。理由：这一阶段没有消费者，
 * 现在逐字段校验等于凭空猜测来源卡需要什么；数据留着，等做来源卡时再收窄。
 */
class StreamEventParser(
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    fun parse(data: String): StreamEvent? {
        val payload = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        return parse(payload)
    }

    fun parse(payload: JsonObject): StreamEvent? = when (payload.str("type")) {
        "message_start" -> {
            val message = payload.obj("message") ?: return null
            StreamEvent.MessageStart(usage(message.obj("usage")))
        }

        "content_block_start" -> {
            val index = payload.index() ?: return null
            val block = block(payload.obj("content_block")) ?: return null
            StreamEvent.BlockStart(index, block)
        }

        "content_block_delta" -> {
            val index = payload.index() ?: return null
            val delta = delta(payload.obj("delta")) ?: return null
            StreamEvent.BlockDelta(index, delta)
        }

        "content_block_stop" -> payload.index()?.let { StreamEvent.BlockStop(it) }

        "message_delta" -> {
            val delta = payload.obj("delta") ?: return null
            val stopReason = StopReason.from(delta.str("stop_reason")) ?: return null
            StreamEvent.MessageDelta(
                stopReason = stopReason,
                stopDetails = delta.obj("stop_details"),
                usage = usage(payload.obj("usage")),
                title = delta.str("title"),
            )
        }

        "message_stop" -> StreamEvent.MessageStop

        else -> null
    }

    private fun block(payload: JsonObject?): ContentBlock? {
        if (payload == null) {
            return null
        }
        val type = payload.str("type") ?: return null
        return when (type) {
            "text" -> payload.str("text")?.let { ContentBlock.Text(it, citations(payload)) }
            "thinking" -> payload.str("thinking")?.let { ContentBlock.Thinking(it, payload.str("signature")) }
            "server_tool_use", "web_search_tool_result", "web_fetch_tool_result", "tool_use" ->
                ContentBlock.Opaque(type, payload)

            else -> null
        }
    }

    private fun delta(payload: JsonObject?): Delta? {
        if (payload == null) {
            return null
        }
        return when (payload.str("type")) {
            "text_delta" -> payload.str("text")?.let { Delta.Text(it) }
            "thinking_delta" -> payload.str("thinking")?.let { Delta.Thinking(it) }
            "signature_delta" -> payload.str("signature")?.let { Delta.Signature(it) }
            "citations_delta" -> citation(payload.obj("citation"))?.let { Delta.CitationAppend(it) }
            else -> null
        }
    }

    private fun citations(payload: JsonObject): List<Citation> {
        // 字段不存在 → 没有引用；不是数组 → 当成空数组（与 web 一致）。
        val array = payload["citations"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { citation(it as? JsonObject) }
    }

    private fun citation(payload: JsonObject?): Citation? {
        if (payload == null || payload.str("type") != "web_search_result_location") {
            return null
        }
        val url = payload.str("url") ?: return null
        val title = when (val raw = payload["title"]) {
            null, is JsonNull -> null
            is JsonPrimitive -> raw.contentOrNull ?: return null
            else -> return null
        }
        return Citation(url = url, title = title, citedText = payload.str("cited_text").orEmpty())
    }

    private fun usage(payload: JsonObject?): Usage? {
        if (payload == null) {
            return null
        }
        // 四个计数缺一个就当没有：拿 0 冒充会让统计悄悄错。
        val serverToolUse = payload.obj("server_tool_use")
        return Usage(
            inputTokens = payload.int("input_tokens") ?: return null,
            cacheCreationInputTokens = payload.int("cache_creation_input_tokens") ?: return null,
            cacheReadInputTokens = payload.int("cache_read_input_tokens") ?: return null,
            outputTokens = payload.int("output_tokens") ?: return null,
            // 子字段各自缺省，缺哪个就不写哪个；整个对象缺失同上。
            webSearchRequests = serverToolUse?.int("web_search_requests"),
            toolSearch = serverToolUse?.int("tool_search"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.index(): Int? = int("index")?.takeIf { it >= 0 }
}
