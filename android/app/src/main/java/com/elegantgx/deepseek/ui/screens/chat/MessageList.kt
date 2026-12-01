package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.render.MarkdownText
import com.elegantgx.deepseek.render.ReplyMarkdown

/**
 * 消息区的默认 UI：按 `visibleMessages` 画当前选中的那条分支，用户右、助手左。
 *
 * 只画正文与思考的**纯文本**：Markdown、公式、代码高亮、来源卡分别是后续步骤
 * （`docs/android-render.md` §11 第 2–5 步、38–43 屏）。这里不预埋它们的占位，
 * 免得出现「点了没反应」的假控件。
 *
 * 滚动策略：贴着底时跟随新内容；用户主动往上翻之后就不抢滚动位置。
 * 判据不能只看「现在能不能往下滚」——流式正文一长这个值就是 true，
 * 会把「本来贴着底」误判成「用户翻上去了」。
 */
@Composable
internal fun ChatMessageList(
    sessionId: String,
    rows: List<Message>,
    modifier: Modifier = Modifier,
) {
    val listState = remember(sessionId) { LazyListState() }
    // 末尾放一个 1dp 锚点：滚到它就等于滚到底，不用自己算内容高度。
    val anchorIndex = rows.size
    val lastId = rows.lastOrNull()?.id.orEmpty()
    val lastLength = (rows.lastOrNull() as? Message.Assistant)?.let(::contentLength) ?: 0

    var follow by remember(sessionId) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, forward) ->
                // 只有「用户正在滚 + 还能往下」才解除跟随；程序化滚动到一半不算。
                if (scrolling && forward) follow = false
                if (!forward) follow = true
            }
    }
    LaunchedEffect(sessionId, rows.size, lastId, lastLength) {
        if (follow) listState.scrollToItem(anchorIndex)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        items(rows, key = { it.id }) { message -> ChatMessageRow(message) }
        item(key = "__bottom__") { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun ChatMessageRow(message: Message) {
    when (message) {
        is Message.User -> UserMessage(message)
        is Message.Assistant -> AssistantMessage(message)
        is Message.Other -> Unit
    }
}

@Composable
private fun UserMessage(message: Message.User) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (message.content.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.large,
            ) {
                Text(
                    text = message.content,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        attachmentLabel(message.files)?.let { label ->
            Text(
                text = label,
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AssistantMessage(message: Message.Assistant) {
    // 文本按流连续出现（`latest`），格式化只在拍点发生（`display`）。
    // 两者都传 `State`：父组件因增量重组时，正文子组件只读它关心的那一条。
    val latest = rememberUpdatedState(message)
    val display = if (message.isStreaming) rememberStreamingDisplay(message) else latest
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AssistantBody(display = display, latest = latest, streaming = message.isStreaming)
        replyStateLabel(message)?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (message.isFailed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/**
 * 流式**格式化**的节流间隔；文字本身每个增量都会追加，不受它限制。
 *
 * 用时间而不是帧数：60Hz 与 120Hz 设备上「每 N 帧」频率会差一倍，掉帧时还会漂移。
 * Compose 本身会把一帧内的状态变化合并，这里只需要控制「多久允许重排一次」。
 */
private const val STREAM_RENDER_INTERVAL_MS = 250L

/**
 * 流式中的**格式化前缀**：每 [STREAM_RENDER_INTERVAL_MS] 取一次最新消息。
 *
 * 它只决定「哪一段文字已经按 Markdown 排版」；前缀之后新到的文字由 [AssistantBody]
 * 从最新消息里取出来，按纯文本接在最后一个块后面。所以文字是连续的，格式化是定帧的。
 *
 * 为什么取整条消息而不是只取正文：`ReplyMarkdown.prepare` 按块下标组织正文与来源，
 * 只换正文会让下标和工具块对不上；整条快照虽然持有旧对象，但字段与下标天然一致。
 *
 * 只在 `streaming` 期间调用；定稿后调用方切回 `rememberUpdatedState`，采样协程随之取消。
 */
@Composable
private fun rememberStreamingDisplay(message: Message.Assistant): State<Message.Assistant> {
    val latest = rememberUpdatedState(message)
    val throttled = remember(message.id) { mutableStateOf(message) }
    LaunchedEffect(message.id) {
        // 从「已停止」切回「生成中」时先落一份，别让上一轮的旧内容先显示 250ms。
        throttled.value = latest.value
        while (true) {
            delay(STREAM_RENDER_INTERVAL_MS)
            throttled.value = latest.value
        }
    }
    return throttled
}

/**
 * 一条助手回复的正文。
 *
 * 流式中同时读两条状态：
 * - [latest] 是刚到的文本，**每个增量都更新**，用来把新文字按纯文本接在上一拍后面；
 * - [display] 是上一拍（250ms）的消息快照，用来**格式化前缀**。
 *
 * 所以文字是连续的，只有「并入前缀、按 Markdown 排版」这件事是定帧的。
 * 流式档位下代码块不高亮、公式显示源码、Mermaid 按代码块；结构照常排。
 * 正文超过 [STREAMING_MARKDOWN_MAX_CHARS] 时退回纯文本；定稿后完整排版一次。
 */
@Composable
private fun AssistantBody(
    display: State<Message.Assistant>,
    latest: State<Message.Assistant>,
    streaming: Boolean,
) {
    val prefix = display.value
    val current = latest.value
    // 来源表按前缀算；流式中角标不插入正文（尾巴是纯文本，插在中间会来回跳），定稿再插。
    val rendered = remember(prefix.raw) { ReplyMarkdown.prepare(prefix) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        current.blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Text -> if (block.text.isNotEmpty()) {
                    // 模板块是服务端提示文案，按纯文本显示。
                    if (block.isTemplate) {
                        Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                    } else if (!streaming) {
                        // 定稿：整段排版，引用角标一次插好。
                        val markdown = rendered.textBlocks[index]
                        if (markdown == null) {
                            Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                        } else {
                            MarkdownText(markdown = markdown, sources = rendered.sources)
                        }
                    } else {
                        val prefixText = (prefix.blocks.getOrNull(index) as? Block.Text)?.text.orEmpty()
                        val appended = block.text.startsWith(prefixText)
                        val tail = if (appended) block.text.substring(prefixText.length) else ""
                        if (
                            !appended ||
                            prefixText.isEmpty() ||
                            !streamingMarkdownEnabled(streaming = true, textLength = block.text.length)
                        ) {
                            // 还没有可格式化的前缀（或文本被替换/过长）：先整段按纯文本显示。
                            Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                        } else {
                            MarkdownText(
                                markdown = prefixText,
                                sources = rendered.sources,
                                streaming = true,
                                plainTail = tail,
                            )
                        }
                    }
                }
                is Block.Thinking -> if (block.thinking.isNotEmpty() || block.startedAt != null) {
                    // 思考是纯文本，直接跟最新的走，不参与定帧排版。
                    ThinkingText(block)
                }
                // 搜索结果 / 工具调用属于来源卡与站内浏览（42/43），这一轮先不画。
                else -> Unit
            }
        }
    }
}

@Composable
private fun ThinkingText(block: Block.Thinking) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = thinkingLabel(block),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (block.thinking.isNotEmpty()) {
            Text(
                text = block.thinking,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
