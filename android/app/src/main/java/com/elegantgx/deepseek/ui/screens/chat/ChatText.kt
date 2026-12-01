package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.FetchContent
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.SearchItem
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Versions
import com.elegantgx.deepseek.data.text.UiText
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
internal fun thinkingTitle(reply: Message.Assistant, now: Long): UiText? {
    if (thinkingBlocks(reply).isEmpty()) {
        return null
    }
    if (hasAnswerText(reply)) {
        val seconds = thinkingSeconds(reply, now) ?: return UiText.res(R.string.android_thinking_done)
        return UiText.res(R.string.android_thinking_seconds, "count" to seconds)
    }
    if (reply.isStreaming || reply.isPending) {
        return UiText.res(R.string.android_thinking_running)
    }
    return UiText.res(R.string.android_thinking_stopped)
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

/** 38 长按菜单里的动作。文案是资源，界面层用 [label] 取当前语言的那句。 */
internal enum class MessageAction {
    COPY,
    SELECT_TEXT,
    REGENERATE,
    SPEAK,
}

/** 菜单项文案：与 `src/i18n/zh.ts` 的 copy / select / regenerate / 朗读 对齐。 */
internal fun MessageAction.label(): UiText = when (this) {
    MessageAction.COPY -> UiText.res(R.string.copy)
    MessageAction.SELECT_TEXT -> UiText.res(R.string.android_select_text)
    MessageAction.REGENERATE -> UiText.res(R.string.regenerate)
    MessageAction.SPEAK -> UiText.res(R.string.tts_play)
}

/**
 * 这一条消息能做什么。判据与 37 的操作行同源，菜单里不摆按下去没反应的项：
 *
 * - 有可读正文才有复制/选择文本/朗读；
 * - 只有**定稿**的助手回复才能重新生成（流式中按下去会和正在跑的生成打架）；
 * - 用户消息没有重新生成/朗读，服务端也没有这个语义。
 */
internal fun messageActions(message: Message): List<MessageAction> = when (message) {
    is Message.User ->
        if (message.content.isNotBlank()) listOf(MessageAction.COPY, MessageAction.SELECT_TEXT) else emptyList()
    is Message.Assistant -> buildList {
        if (hasAnswerText(message)) {
            add(MessageAction.COPY)
            add(MessageAction.SELECT_TEXT)
            add(MessageAction.SPEAK)
        }
        if (!message.isStreaming && !message.isPending) {
            add(MessageAction.REGENERATE)
        }
    }
    is Message.Other -> emptyList()
}

/** 来源卡上的日期：RFC 3339 只取日期部分，别的格式（爬虫抓到的原始日期）原样显示。 */
internal fun sourceDateLabel(publishedAt: String?): String? {
    val value = publishedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (value.length >= 10 && value[4] == '-' && value[7] == '-') value.substring(0, 10) else value
}

/**
 * 思考区展开后的逐段内容：思考和工具调用**按原始块顺序**排。
 *
 * 以前只把思考正文拼成一整段，中间的搜索/打开步骤整段丢掉，读起来像思考断成了两截
 * （边想边搜时服务端会下发「思考 → 搜索 → 思考」）。这里只求「能看出这一步做了什么」，
 * 图标与连线属于 3a-2 的视觉——这些中间态还没有稿。
 */
internal sealed interface ReplyStep {
    /** 一段思考正文；相邻思考块合并成一段（照 Web 的 `mergedThinking`）。 */
    data class Thinking(val text: String) : ReplyStep

    /** 一次工具调用，[label] 是给用户看的一行文案。 */
    data class Tool(val label: UiText) : ReplyStep
}

/** 把回复拆成 [ReplyStep] 列表；没有思考也没有工具调用时返回空列表（整块折叠区都不画）。 */
internal fun replySteps(reply: Message.Assistant): List<ReplyStep> {
    // 结果块里只有 tool_use_id；打开的网页标题要靠它反查。
    val results = HashMap<String, Block>()
    for (block in reply.blocks) {
        when (block) {
            is Block.SearchResult -> results[block.toolUseId] = block
            is Block.FetchResult -> results[block.toolUseId] = block
            else -> Unit
        }
    }

    val steps = ArrayList<ReplyStep>()
    for (block in reply.blocks) {
        when (block) {
            is Block.Thinking -> {
                if (block.thinking.isEmpty()) continue
                val last = steps.lastOrNull()
                if (last is ReplyStep.Thinking) {
                    steps[steps.lastIndex] = ReplyStep.Thinking(last.text + block.thinking)
                } else {
                    steps += ReplyStep.Thinking(block.thinking)
                }
            }
            is Block.ServerToolUse -> toolLabel(block, results[block.id])?.let { steps += it }
            else -> Unit
        }
    }
    return steps
}

/** 工具调用的一行文案：动作 + 最有用的一条信息（查询词 / 网页标题）。 */
private fun toolLabel(use: Block.ServerToolUse, result: Block?): ReplyStep.Tool? {
    val fetched = (result as? Block.FetchResult)?.content as? FetchContent.Page
    return when (use.action) {
        "search" -> {
            val queries = use.queries.ifEmpty { listOfNotNull(use.query) }
            val head = if (queries.isEmpty()) {
                UiText.res(R.string.android_tool_search)
            } else {
                UiText.res(
                    R.string.android_tool_search_query,
                    "query" to queries.joinToString("、"),
                )
            }
            val found = (result as? Block.SearchResult)
                ?.items
                ?.count { it is SearchItem.Result }
                ?: 0
            ReplyStep.Tool(
                if (found > 0) {
                    UiText.res(
                        R.string.android_tool_search_with_results,
                        "head" to head,
                        "count" to found,
                    )
                } else {
                    head
                },
            )
        }
        "open_page" -> ReplyStep.Tool(
            UiText.res(R.string.android_tool_open, "label" to pageLabel(use, fetched)),
        )
        "read_link" -> ReplyStep.Tool(
            UiText.res(R.string.android_tool_read, "label" to pageLabel(use, fetched)),
        )
        "find" -> use.pattern?.takeIf { it.isNotBlank() }?.let {
            ReplyStep.Tool(UiText.res(R.string.android_tool_find, "pattern" to it))
        }
        // 认不出的动作：有 URL 就按「打开网页」说，什么都没给就不占一行。
        else -> {
            val label = pageLabel(use, fetched)
            if (use.useUrl == null && fetched == null) {
                null
            } else {
                ReplyStep.Tool(UiText.res(R.string.android_tool_open, "label" to label))
            }
        }
    }
}

private fun pageLabel(use: Block.ServerToolUse, page: FetchContent.Page?): UiText =
    page?.title?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: page?.url?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: use.useUrl?.let(UiText::raw)
        ?: UiText.res(R.string.android_web_page)

/**
 * 消息列表内容的「高度指纹」：只要会影响列表高度的数据变了，返回值就会变。
 *
 * 为什么不能只数 Text/Thinking 的字符：工具块/搜索块到达、失败文案出现、停止和定稿
 * （正文从流式省电档换成完整排版，公式/Mermaid/代码高亮都会改高度）都不改字符数，
 * 却会改高度。以前只数长度，上面这些帧不会触发贴底，跟随就「卡住」了。
 *
 * 为什么不深比较整条消息：流式每个增量都会生成新的 JSON 对象，整包比较和这里取哈希
 * 是同一量级的开销；而旧实现每次重组都先把 `blocks` 解析一遍再数字符，比哈希整包更贵。
 * 只算**最后一条**：流式只会让最后一条变长，前面的是历史，不会动。
 */
internal fun messageListRevision(rows: List<Message>): Int {
    var revision = rows.size
    val last = rows.lastOrNull() ?: return revision
    revision = revision * 31 + last.id.hashCode()
    revision = revision * 31 + last.raw.hashCode()
    return revision
}
