package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlin.math.roundToInt

/**
 * 聊天正文的**纯文本投影**：模型 → 一行字，不碰 Compose。
 *
 * 3a-1 的判据只有一条：真状态层能不能被界面驱动。所以这里不做 Markdown、不做公式，
 * 只把「这条回复现在处于什么状态」「思考了多久」这类判据集中在一处：
 * 等 `docs/android-render.md` §11 第 2 步接入 commonmark 时，换掉的是渲染器，不是这些规则。
 *
 * 放在 `ui/` 而不是 `data/`：它们是展示用文案，不是存储语义；但因为没有 Android 依赖，
 * 仍可以直接用 JVM 单测覆盖（见 `ChatTextTest`）。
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

/** 思考块的标题：进行中 / 有耗时 / 历史数据没记时间，三种情况都不许留白。 */
internal fun thinkingLabel(block: Block.Thinking): String {
    // 历史导入的数据可能只有 `elapsedSeconds`，没有事件时间。
    val seconds = block.elapsedSeconds ?: block.startedAt?.let { started ->
        block.endedAt?.takeIf { it >= started }?.let { (it - started) / 1000.0 }
    }
    if (seconds != null) {
        return "已思考（用时 ${seconds.roundToInt().coerceAtLeast(1)} 秒）"
    }
    // 有开始没结束 = 还在思考。thinking 块是逐段追加的，这时不能显示「已思考」。
    val started = block.startedAt
    if (started != null && block.endedAt == null) {
        return "正在思考…"
    }
    return "已思考"
}

/**
 * 助手消息下方的状态行；返回 null 表示不需要额外一行（正常结束且有正文）。
 *
 * 与 `store.ts` 的状态白名单一致：判据来自 [Message.Assistant] 的 `status`，不自己发明新状态。
 */
internal fun replyStateLabel(reply: Message.Assistant): String? {
    if (reply.isFailed) {
        return reply.error?.message?.takeIf { it.isNotBlank() } ?: "回复失败"
    }
    if (reply.isPending) {
        return "等待回复…"
    }
    if (reply.isStreaming) {
        // 有正文就直接看正文；还没有正文时才提示「在干什么」。
        if (reply.blocks.any { it is Block.Text && it.text.isNotEmpty() }) {
            return null
        }
        return if (reply.thinking == true) "正在深度思考…" else "正在回复…"
    }
    if (reply.status == ReplyStatus.STOPPED) {
        return "已停止"
    }
    return null
}

/** 提问附件的纯文本提示；没有附件返回 null。附件卡片是后续步骤（38–43 之后）。 */
internal fun attachmentLabel(files: List<Attachment>): String? {
    if (files.isEmpty()) {
        return null
    }
    return "附件：" + files.joinToString("、") { it.name.ifBlank { "未命名文件" } }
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
