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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    // 流式中只画纯文本、定稿后整篇排一次 Markdown（docs/android-render.md §5 的协议）。
    // 角标编号与来源表在 [ReplyMarkdown] 里按回复算一次；流式中不解析，避免白算。
    val settled = message.isFinished || message.isFailed
    val rendered = remember(message.raw) {
        if (settled) ReplyMarkdown.prepare(message) else null
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        message.blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Text -> if (block.text.isNotEmpty()) {
                    // 模板块是服务端提示文案，按纯文本显示；其余按 Markdown 排版。
                    val markdown = rendered?.textBlocks?.get(index)
                    if (block.isTemplate || markdown == null) {
                        Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                    } else {
                        MarkdownText(markdown = markdown, sources = rendered.sources)
                    }
                }
                is Block.Thinking -> if (block.thinking.isNotEmpty() || block.startedAt != null) {
                    ThinkingText(block)
                }
                // 搜索结果 / 工具调用属于来源卡与站内浏览（42/43），这一轮先不画。
                else -> Unit
            }
        }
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
