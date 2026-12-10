package com.elegantgx.deepseek.data.stream

import kotlinx.serialization.json.JsonObject

/**
 * 流式回复里客户端真正会消费的事件，对应 `src/services/api/types.ts` 的 `MessageStreamEvent`。
 * 事件是**稀疏**的（`ping`/未知类型/字段不合法都会被丢弃），上层不必防御空壳。
 */
sealed interface StreamEvent {

    data class MessageStart(val usage: Usage?) : StreamEvent

    data class BlockStart(val index: Int, val block: ContentBlock) : StreamEvent

    data class BlockDelta(val index: Int, val delta: Delta) : StreamEvent

    data class BlockStop(val index: Int) : StreamEvent

    /**
     * [stopDetails] 客户端不解构但要原样存进消息；[title] 只在请求带 `title.enabled` 且正常结束时
     * 出现，是**会话**标题（状态层取走，`applyEvent` 不碰）。
     */
    data class MessageDelta(
        val stopReason: StopReason,
        val stopDetails: JsonObject?,
        val usage: Usage?,
        val title: String? = null,
    ) : StreamEvent

    data object MessageStop : StreamEvent
}

enum class StopReason(val wire: String) {
    END_TURN("end_turn"),
    MAX_TOKENS("max_tokens"),
    TOOL_USE("tool_use"),
    REFUSAL("refusal"),
    ;

    companion object {
        /** 白名单之外的 `stop_reason` 视为不合法帧（与 web 一致，宁可不认也不猜）。 */
        fun from(raw: String?): StopReason? = entries.firstOrNull { it.wire == raw }
    }
}

/**
 * 四个计数字段必须齐全才是合法 usage，缺一个就当没有（不拿 0 冒充）；`server_tool_use` 来的两个
 * 字段缺省时写回也不补 0（与 Web 存的 usage 对象一致）。
 */
data class Usage(
    val inputTokens: Int,
    val cacheCreationInputTokens: Int,
    val cacheReadInputTokens: Int,
    val outputTokens: Int,
    val webSearchRequests: Int? = null,
    val toolSearch: Int? = null,
)

/** 正文里的来源标注，服务端把模型的引用标记还原成这个结构。 */
data class Citation(
    val url: String,
    val title: String?,
    val citedText: String,
)

sealed interface ContentBlock {

    data class Text(val text: String, val citations: List<Citation>) : ContentBlock

    data class Thinking(val thinking: String, val signature: String?) : ContentBlock

    /**
     * 联网搜索/读链路的块。这一阶段不消费其内容，但**原样保留负载**：
     * 来源卡要做的时候数据就在手边，不用回来改解析器。
     */
    data class Opaque(val type: String, val payload: JsonObject) : ContentBlock
}

sealed interface Delta {

    data class Text(val text: String) : Delta

    data class Thinking(val thinking: String) : Delta

    data class Signature(val signature: String) : Delta

    data class CitationAppend(val citation: Citation) : Delta
}
