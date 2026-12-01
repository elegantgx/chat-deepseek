package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Versions
import kotlin.math.roundToInt

/**
 * 聊天气泡的**纯函数判据**：模型 → 一行字 / 一个布尔值，不碰 Compose。
 *
 * 这些规则决定「折叠条显示什么、什么时候收起、能不能续写、底部几个点」，
 * 放在这里才能直接用 JVM 单测钉住；换渲染器、换屏都不该动它们。
 */

/**
 * 流式排版的正文字数上限：超过就退回纯文本。
 *
 * 流式档位是「文字连续追加 + 每 250ms 格式化前缀」；前缀特别长时，单次重排就可能
 * 超过一帧预算。这里退回纯文本只是**流式中**的保护，定稿后仍会完整排版。
 */
internal const val STREAMING_MARKDOWN_MAX_CHARS = 20_000

/** 流式时是否值得按 Markdown 排版；非流式一律完整排版。 */
internal fun streamingMarkdownEnabled(streaming: Boolean, textLength: Int): Boolean =
    !streaming || textLength <= STREAMING_MARKDOWN_MAX_CHARS

/**
 * 流式重排的节拍（ms）。
 *
 * 250ms 的台阶在真机上是看得出来的；压到 120ms 更跟手。但每一拍都要把前缀整段重解析，
 * 长答案再按长度放宽，避免单拍成本超过一帧。
 */
internal fun streamRenderIntervalMs(textLength: Int): Long = when {
    textLength > 12_000 -> 200L
    textLength > 6_000 -> 150L
    else -> 120L
}

internal fun thinkingBlocks(reply: Message.Assistant): List<Block.Thinking> =
    reply.blocks.filterIsInstance<Block.Thinking>()

/** 所有思考块的正文拼在一起；渲染把多段思考当一个区域画。 */
internal fun thinkingText(reply: Message.Assistant): String =
    thinkingBlocks(reply).joinToString("") { it.thinking }

/**
 * 思考总秒数，照 Web 的 `getTotalThinkingSeconds`：
 * 优先用历史数据里的 `elapsedSeconds`，否则用 `startedAt`/`endedAt`（还在思考时 `endedAt` 取 now）。
 * 有一个块连时间都没有就返回 null——宁可不显示「用时」，也不编一个数字。
 */
internal fun thinkingSeconds(reply: Message.Assistant, now: Long): Int? {
    var total = 0L
    for (block in thinkingBlocks(reply)) {
        val seconds = block.elapsedSeconds
        if (seconds != null) {
            total += (seconds * 1000).toLong()
            continue
        }
        val started = block.startedAt ?: return null
        total += (block.endedAt ?: now) - started
    }
    return maxOf(1, (total / 1000.0).roundToInt())
}

/** 正文是否已经有可读文字；模板块是服务端提示文案，不算正文。 */
internal fun hasAnswerText(reply: Message.Assistant): Boolean =
    reply.blocks.any { it is Block.Text && !it.isTemplate && it.text.isNotEmpty() }

/** 思考是否还没出正文：这决定折叠条默认展开、窗口限行、发送键换停止。 */
internal fun isThinkingInProgress(reply: Message.Assistant): Boolean =
    (reply.isStreaming || reply.isPending) && !hasAnswerText(reply)

/**
 * 思考折叠条的标题；没有思考块时返回 null（整条折叠条都不画）。
 *
 * - 有正文：`已思考（用时 N 秒）`；历史数据没有时间就只写「已思考」；
 * - 还在生成、还没有正文：`正在思考…`；
 * - 已结束/停止/失败、又没有正文：`已停止思考`（Web 的 `messageThinkStopped`）。
 */
internal fun thinkingTitle(reply: Message.Assistant, now: Long): String? {
    if (thinkingBlocks(reply).isEmpty()) {
        return null
    }
    if (hasAnswerText(reply)) {
        val seconds = thinkingSeconds(reply, now) ?: return "已思考"
        return "已思考（用时 $seconds 秒）"
    }
    if (reply.isStreaming || reply.isPending) {
        return "正在思考…"
    }
    return "已停止思考"
}

/**
 * 折叠条的默认展开状态：思考进行中展开（看得到实时思考），正文一到就收起。
 *
 * 用户点过折叠后由界面层的覆盖值说了算；这里只给默认值。
 */
internal fun thinkingExpandedByDefault(reply: Message.Assistant): Boolean =
    isThinkingInProgress(reply) && thinkingBlocks(reply).isNotEmpty()

/** 复制用正文：跳过模板块，块之间空一行（与 Web 的复制文本一致）。 */
internal fun replyPlainText(reply: Message.Assistant): String =
    reply.blocks.filterIsInstance<Block.Text>()
        .filter { !it.isTemplate && it.text.isNotEmpty() }
        .joinToString("\n\n") { it.text }

/** 首字之前的等待：流式中，且还没有任何块（已经有思考块就不算「等首字」）。 */
internal fun waitingForFirstToken(reply: Message.Assistant): Boolean =
    (reply.isStreaming || reply.isPending) && reply.blocks.isEmpty()

/** 分支计数 `n / m`；只有多于一个版本时才返回（照 Web 的 `BranchSwitcher`）。 */
internal fun branchLabel(versions: Versions?): String? {
    if (versions == null || versions.ids.size <= 1) {
        return null
    }
    return "${versions.index + 1} / ${versions.ids.size}"
}

/**
 * 一条回复里会变化的内容长度，供消息列表判断「要不要跟随滚动」。
 *
 * 不直接比较整条 JSON：流式时每个增量都会生成新对象，深比较整包反而比数长度贵。
 */
internal fun contentLength(reply: Message.Assistant): Int = reply.blocks.sumOf { block ->
    when (block) {
        is Block.Text -> block.text.length
        is Block.Thinking -> block.thinking.length
        else -> 0
    }
}
