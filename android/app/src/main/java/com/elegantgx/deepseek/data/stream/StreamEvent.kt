package com.elegantgx.deepseek.data.stream

import kotlinx.serialization.json.JsonObject

/**
 * 流式回复里客户端真正会消费的事件，对应 `src/services/api/types.ts` 的 `MessageStreamEvent`。
 *
 * 事件是**稀疏**的：`ping`、未知类型、字段不合法的帧都会被丢弃，不会变成「空事件」往下传。
 * 上层只处理它认识的类型即可，不必防御空壳。
 */
sealed interface StreamEvent {

    data class MessageStart(val usage: Usage?) : StreamEvent

    data class BlockStart(val index: Int, val block: ContentBlock) : StreamEvent

    data class BlockDelta(val index: Int, val delta: Delta) : StreamEvent

    data class BlockStop(val index: Int) : StreamEvent

    data class MessageDelta(val stopReason: StopReason, val usage: Usage?) : StreamEvent

    data object MessageStop : StreamEvent
}

enum class StopReason {
    END_TURN,
    MAX_TOKENS,
    TOOL_USE,
    REFUSAL,
    ;

    companion object {
        /** 白名单之外的 `stop_reason` 视为不合法帧（与 web 一致，宁可不认也不猜）。 */
        fun from(raw: String?): StopReason? = when (raw) {
            "end_turn" -> END_TURN
            "max_tokens" -> MAX_TOKENS
            "tool_use" -> TOOL_USE
            "refusal" -> REFUSAL
            else -> null
        }
    }
}

/** 四个计数字段必须齐全才是合法 usage；缺一个就当没有（不要拿 0 冒充）。 */
data class Usage(
    val inputTokens: Int,
    val cacheCreationInputTokens: Int,
    val cacheReadInputTokens: Int,
    val outputTokens: Int,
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
