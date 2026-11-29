package com.elegantgx.deepseek.data.reply

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyError
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.stream.ContentBlock
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import com.elegantgx.deepseek.data.model.Citation as ModelCitation
import com.elegantgx.deepseek.data.model.Usage as ModelUsage
import com.elegantgx.deepseek.data.stream.Citation as StreamCitation
import com.elegantgx.deepseek.data.stream.Usage as StreamUsage

/**
 * 流式事件 → 消息，以及回复收尾/续写资格，对应 `src/services/chat/reply.ts` 的
 * `applyEvent` / `settleReply` / `canContinueReply` / `getThinkingSeconds`。
 *
 * 语义必须与 Web 一致，因为两边写的是同一份会话：Web 打开 Android 正在写的回复、或者反过来，
 * 块顺序、思考块的起止时间、拒绝轮次的处理都不能有两套。
 *
 * 这里仍然是**纯函数**：不改传入的消息，也不碰存储；什么时候落盘由状态层决定。
 */

/**
 * 把一个流式事件合并进回复：只追加可识别的内容块，用本次请求的临时索引映射处理增量。
 * 跳过的块不占位；续写直接追加到已有内容之后，`message_delta` 更新结束原因与累计用量。
 *
 * [blockIndexes] 是「流里的块序号 → `blocks` 下标」的映射，调用方每次请求新建一个、全程复用；
 * 跳过（不保存）的块不会进去，所以服务端给的 index 出现空洞也不会错位。
 */
fun applyEvent(
    reply: Message.Assistant,
    event: StreamEvent,
    now: Long,
    blockIndexes: MutableMap<Int, Int>,
): Message.Assistant {
    var next = if (reply.status == ReplyStatus.STREAMING) reply else reply.withStatus(ReplyStatus.STREAMING)
    when (event) {
        is StreamEvent.MessageStart -> {
            val usage = event.usage ?: return next
            return next.withUsage(usage.toModel())
        }

        is StreamEvent.BlockStart -> {
            blockIndexes.remove(event.index)
            val block = event.block.toReplyBlock(now)
            if (block == null) {
                // 客户端工具内容不保存；未完成的工具往返也不能作为续写前缀。
                return if (event.block.isClientToolUse) next.withPrefix(false) else next
            }
            blockIndexes[event.index] = next.blocks.size
            return next.withBlocks(next.blocks + block)
        }

        is StreamEvent.BlockDelta -> {
            val index = blockIndexes[event.index] ?: return next
            return next.updateBlock(index) { it.applyDelta(event.delta) }
        }

        is StreamEvent.BlockStop -> {
            val index = blockIndexes[event.index] ?: return next
            blockIndexes.remove(event.index)
            return next.updateBlock(index) { block ->
                if (block is Block.Thinking && block.startedAt != null && block.endedAt == null) {
                    block.withEndedAt(now)
                } else {
                    block
                }
            }
        }

        is StreamEvent.MessageDelta -> {
            next = next.withStopReason(event.stopReason.wire).withStopDetails(event.stopDetails)
            val usage = event.usage ?: return next
            return next.withUsage(usage.toModel())
        }

        // message_stop 只表示流正常结束，收尾（状态改 done）由 settleReply 负责。
        StreamEvent.MessageStop -> return next
    }
}

/**
 * 回复结束：未结束的思考块以当前时间收尾。
 * 安全拒绝（`stop_reason: refusal`）时已下发的思考与正文不能撤回，按协议要求由客户端丢弃，
 * 只保留工具块。[status] 只接受 [ReplyStatus.DONE]、[ReplyStatus.STOPPED]、[ReplyStatus.ERROR]。
 */
fun settleReply(
    reply: Message.Assistant,
    status: String,
    now: Long,
    error: ReplyError? = null,
): Message.Assistant {
    val blocks = reply.blocks.flatMap { block ->
        when {
            reply.stopReason == StopReason.REFUSAL.wire && (block is Block.Text || block is Block.Thinking) ->
                emptyList()

            block is Block.Thinking && block.startedAt != null && block.endedAt == null ->
                listOf(block.withEndedAt(now))

            else -> listOf(block)
        }
    }
    return reply.withStatus(status).withError(error).withBlocks(blocks)
}

/**
 * 只有正常达到输出上限或被停止的回复可续写，报错回复不能续写。
 * 末条限制由调用方判断，拒绝和客户端工具调用不能续写。
 * 本轮含服务端工具调用或结果（含 READ_LINK 和孤立结果块）的回复不能续写。
 * 服务端模板提示不能作为续写前缀。
 */
fun canContinueReply(reply: Message.Assistant): Boolean {
    if (!reply.prefix) {
        return false
    }
    val stopReason = reply.stopReason
    if (stopReason == StopReason.REFUSAL.wire || stopReason == StopReason.TOOL_USE.wire) {
        return false
    }
    if (reply.blocks.any { it.blocksContinue() }) {
        return false
    }
    return reply.status == ReplyStatus.STOPPED ||
        (reply.status == ReplyStatus.DONE && stopReason == StopReason.MAX_TOKENS.wire)
}

/** 思考用时（秒），至少 1 秒。 */
fun getThinkingSeconds(startedAt: Long, endedAt: Long): Long =
    maxOf(1L, Math.round((endedAt - startedAt) / 1000.0))

private fun Block.blocksContinue(): Boolean =
    this is Block.ServerToolUse ||
        this is Block.SearchResult ||
        this is Block.FetchResult ||
        (this is Block.Text && isTemplate)

private fun ContentBlock.toReplyBlock(now: Long): Block? = when (this) {
    is ContentBlock.Text -> Block.text(text, citations.map { it.toModel() })
    is ContentBlock.Thinking -> Block.thinking(thinking, signature, now)
    // 服务端工具块已经完整下发，原样存；认不出的类型也由 Block.from 保留成 Raw。
    is ContentBlock.Opaque -> if (isClientToolUse) null else Block.from(payload)
}

/** `tool_use` 是客户端工具调用，客户端不执行也不展示。 */
private val ContentBlock.isClientToolUse: Boolean
    get() = this is ContentBlock.Opaque && type == "tool_use"

private fun StreamCitation.toModel(): ModelCitation =
    ModelCitation.of(url = url, title = title, citedText = citedText)

private fun StreamUsage.toModel(): ModelUsage = ModelUsage.of(
    inputTokens = inputTokens.toLong(),
    cacheCreationInputTokens = cacheCreationInputTokens.toLong(),
    cacheReadInputTokens = cacheReadInputTokens.toLong(),
    outputTokens = outputTokens.toLong(),
    webSearchRequests = webSearchRequests?.toLong(),
    toolSearch = toolSearch?.toLong(),
)

private fun Message.Assistant.updateBlock(index: Int, update: (Block) -> Block): Message.Assistant {
    val blocks = blocks
    if (index !in blocks.indices) {
        return this
    }
    val next = blocks.toMutableList()
    next[index] = update(next[index])
    return withBlocks(next)
}

private fun Block.applyDelta(delta: Delta): Block = when {
    this is Block.Text && delta is Delta.Text -> withText(text + delta.text)
    this is Block.Thinking && delta is Delta.Thinking -> withThinking(thinking + delta.thinking)
    this is Block.Thinking && delta is Delta.Signature -> withSignature(signature.orEmpty() + delta.signature)
    this is Block.Text && delta is Delta.CitationAppend -> withCitations(citations + delta.citation.toModel())
    else -> this
}
