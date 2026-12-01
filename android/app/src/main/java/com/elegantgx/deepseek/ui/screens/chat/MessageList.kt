package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.Versions
import com.elegantgx.deepseek.data.reply.canContinueReply
import com.elegantgx.deepseek.render.MarkdownBlock
import com.elegantgx.deepseek.render.MarkdownParser
import com.elegantgx.deepseek.render.MarkdownText
import com.elegantgx.deepseek.render.ReplyMarkdown

/**
 * 37 的消息流，**Material3 原生默认 UI**（3a-1）：只用 `Text`/`TextButton`/`Surface` 这些
 * 组件自己的默认样式，不模仿设计稿的布局、颜色与图标。
 *
 * 这一层只做「能读、能点」：思考折叠、复制/朗读/重新生成/续写、分支翻页、附件行。
 * 气泡形状、品牌色、自绘图标、限行窗口都属于 3a-2 的视觉；先把功能钉住，视觉单独一轮换，
 * 否则功能一改视觉就要返工一次。
 *
 * 数据动作都通过回调交给 [ChatScreen]（它持有 `ChatStore`），所以这里没有一条假数据，
 * 也没有按下去不发生的按钮。
 *
 * 滚动策略：贴着底时跟随新内容；用户主动往上翻之后就不抢滚动位置。
 * 判据不能只看「现在能不能往下滚」——流式正文一长这个值就是 true，
 * 会把「本来贴着底」误判成「用户翻上去了」。
 */
@Composable
internal fun ChatMessageList(
    sessionId: String,
    rows: List<Message>,
    versions: Map<String, Versions>,
    /** 当前会话正在生成：分支翻页与重新生成都要停手。 */
    busy: Boolean,
    /** 正在朗读的回复 id；null 表示没在朗读。 */
    speakingId: String?,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    onContinue: (String) -> Unit,
    onSelectVersion: (String) -> Unit,
    /** 长按某条消息：打开 38 长按菜单。 */
    onLongPress: (String) -> Unit,
    /** 打开某条回复的 42 来源卡。 */
    onOpenSources: (String) -> Unit,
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

    // 折叠状态按消息记：用户点过就覆盖默认值，换会话重置（状态只活在界面层，不进会话 JSON）。
    val expanded = remember(sessionId) { mutableStateMapOf<String, Boolean>() }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        items(rows, key = { it.id }) { message ->
            when (message) {
                is Message.User -> UserMessageRow(
                    message = message,
                    onLongPress = onLongPress,
                )
                is Message.Assistant -> AssistantMessageRow(
                    message = message,
                    versions = versions[message.id],
                    busy = busy,
                    speaking = speakingId == message.id,
                    expanded = expanded[message.id] ?: thinkingExpandedByDefault(message),
                    onToggleThinking = {
                        expanded[message.id] =
                            !(expanded[message.id] ?: thinkingExpandedByDefault(message))
                    },
                    onLongPress = onLongPress,
                    onOpenSources = onOpenSources,
                    onCopy = onCopy,
                    onSpeak = onSpeak,
                    onRegenerate = onRegenerate,
                    onContinue = onContinue,
                    onSelectVersion = onSelectVersion,
                )
                is Message.Other -> Unit
            }
        }
        item(key = "__bottom__") { Spacer(Modifier.height(1.dp)) }
    }
}

/**
 * 用户消息：气泡和附件行都用默认样式。
 *
 * 气泡形状与颜色、附件缩略图/卡片都是 3a-2 的视觉，这里只保证「提问和附件都看得见」；
 * 附件缩略图还要下载与解码，属于功能之外的开销，视觉阶段再决定画不画。
 */
@Composable
private fun UserMessageRow(message: Message.User, onLongPress: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 长按打开 38 菜单：用 pointerInput 而不是给整行加 clickable，
            // 免得用户消息也长出点击涟漪——这里只有「长按」一个手势。
            .pointerInput(message.id) {
                detectTapGestures(onLongPress = { onLongPress(message.id) })
            },
        horizontalAlignment = Alignment.End,
    ) {
        if (message.content.isNotBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = message.content,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        // 附件只列文件名与大小；缩略图属于 3a-2，见 `AttachmentRows.kt`。
        UserAttachmentList(files = message.files)
    }
}

@Composable
private fun AssistantMessageRow(
    message: Message.Assistant,
    versions: Versions?,
    busy: Boolean,
    speaking: Boolean,
    expanded: Boolean,
    onToggleThinking: () -> Unit,
    onLongPress: (String) -> Unit,
    onOpenSources: (String) -> Unit,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    onContinue: (String) -> Unit,
    onSelectVersion: (String) -> Unit,
) {
    // 思考进行中时每秒刷新，才能显示「正在思考…」的实时用时（标题本身在帧内算）。
    var now by remember(message.id) { mutableLongStateOf(System.currentTimeMillis()) }
    if (message.isStreaming) {
        LaunchedEffect(message.id) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }

    // 思考中按 now 算用时；一旦有正文，用时已经由 endedAt 定下来，now 传什么都不影响。
    val time = if (isThinkingInProgress(message)) now else System.currentTimeMillis()
    val answerText = replyPlainText(message)
    val hasText = hasAnswerText(message)
    val streaming = message.isStreaming

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(message.id) {
                detectTapGestures(onLongPress = { onLongPress(message.id) })
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (thinkingBlocks(message).isNotEmpty()) {
            ThinkingArea(
                reply = message,
                expanded = expanded,
                now = time,
                onToggle = onToggleThinking,
            )
        }
        AssistantBody(message = message)
        if (waitingForFirstToken(message)) {
            // 3a-1 只给一个可读状态，不做三个点的动画（动画属于视觉层）。
            Text(text = "正在回复…")
        }
        // 失败与停止都只贴一行字，不改下面的操作行。
        if (message.isFailed) {
            Text(
                text = message.error?.message?.takeIf { it.isNotBlank() } ?: "回复失败",
                color = MaterialTheme.colorScheme.error,
            )
        } else if (message.status == ReplyStatus.STOPPED) {
            Text(text = "已停止生成")
        }
        if (!streaming && !message.isPending) {
            // 来源条在正文下面、操作行上面（稿子里就是这一层）：点开才是 42 来源卡。
            SourceBar(message = message, onOpenSources = onOpenSources)
            ReplyActions(
                message = message,
                text = answerText,
                hasText = hasText,
                busy = busy,
                speaking = speaking,
                onCopy = onCopy,
                onSpeak = onSpeak,
                onRegenerate = onRegenerate,
                onContinue = onContinue,
            )
            BranchSwitcher(versions = versions, busy = busy, onSelectVersion = onSelectVersion)
        }
    }
}

/**
 * 37 的来源条：`N 个网页`，点开 42 来源卡。
 *
 * 只在定稿后出现：流式中来源还在增加，数出来的「N 个网页」每一拍都会变；角标本身
 * 流式中也不插（尾巴是纯文本），所以这一行等到定稿再给，和角标同一时刻出现。
 */
@Composable
private fun SourceBar(message: Message.Assistant, onOpenSources: (String) -> Unit) {
    if (message.isStreaming || message.isPending) {
        return
    }
    val count = remember(message.raw) { ReplyMarkdown.prepare(message).searchResults.size }
    if (count == 0) {
        return
    }
    TextButton(onClick = { onOpenSources(message.id) }) {
        Text(text = "$count 个网页")
    }
}

/**
 * 思考区：一行标题 + 「展开/收起」，展开时全量显示思考正文。
 *
 * 3a-1 **不画 5 行限行窗口、顶边渐隐和竖向双箭头**：那些是 3a-2 的视觉。限行窗口还得自己
 * 维护一份滚动跟随，在「正文随时到达、折叠条随时收起」的流式过程中很容易和消息列表的跟随
 * 互相抢滚动位置；等视觉阶段连高度和行高一起定，才能一次画对。现在展开就看全文，
 * 功能上「能读到思考」已经满足。
 */
@Composable
private fun ThinkingArea(
    reply: Message.Assistant,
    expanded: Boolean,
    now: Long,
    onToggle: () -> Unit,
) {
    val title = thinkingTitle(reply, now) ?: return
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = title)
            TextButton(onClick = onToggle) {
                Text(text = if (expanded) "收起" else "展开")
            }
        }
        if (expanded) {
            // 按原始块顺序显示：思考 → 搜索 → 思考。只把思考正文拼起来的话，中间的搜索步骤
            // 整段消失，边想边搜看起来就像思考断成了两截（2026-12-01 真机发现的缺口）。
            val steps = remember(reply.raw) { replySteps(reply) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                steps.forEach { step ->
                    when (step) {
                        is ReplyStep.Thinking -> Text(text = step.text)
                        is ReplyStep.Tool -> Text(
                            text = step.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 定稿后的操作行：复制、朗读、重新生成、继续生成。
 *
 * 按钮只在功能可用时出现、忙碌时禁用，不画「按下去没反应」的占位：
 * 复制/朗读要真有正文，继续生成要 `canContinueReply`（续写语义由数据层判）。
 */
@Composable
private fun ReplyActions(
    message: Message.Assistant,
    text: String,
    hasText: Boolean,
    busy: Boolean,
    speaking: Boolean,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    onContinue: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (hasText) {
            TextButton(onClick = { onCopy(text) }) {
                Text(text = "复制")
            }
            TextButton(onClick = { onSpeak(message) }) {
                Text(text = if (speaking) "停止朗读" else "朗读")
            }
        }
        TextButton(onClick = { onRegenerate(message.id) }, enabled = !busy) {
            Text(text = "重新生成")
        }
        if (canContinueReply(message) && !busy) {
            TextButton(onClick = { onContinue(message.id) }) {
                Text(text = "继续生成")
            }
        }
    }
}

/** 分支翻页：只有多于一个版本时出现（判据见 [branchLabel]）；忙碌时两个按钮都停手。 */
@Composable
private fun BranchSwitcher(
    versions: Versions?,
    busy: Boolean,
    onSelectVersion: (String) -> Unit,
) {
    val label = branchLabel(versions)
    if (versions != null && label != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { versions.ids.getOrNull(versions.index - 1)?.let(onSelectVersion) },
                enabled = !busy && versions.index > 0,
            ) {
                Text(text = "上一个")
            }
            Text(text = label)
            TextButton(
                onClick = { versions.ids.getOrNull(versions.index + 1)?.let(onSelectVersion) },
                enabled = !busy && versions.index < versions.ids.size - 1,
            ) {
                Text(text = "下一个")
            }
        }
    }
}

/**
 * 一条助手回复的正文（Markdown / 流式尾巴）。
 *
 * 流式中同时读两条状态：
 * - [latest] 是刚到的文本，**每个增量都更新**，用来把新文字按纯文本接在上一拍后面；
 * - [display] 是上一拍（约 120ms，按长度放宽）的消息快照，用来**格式化前缀**。
 * 所以文字是连续的，只有「并入前缀、按 Markdown 排版」这件事是定帧的。
 */
@Composable
private fun AssistantBody(message: Message.Assistant) {
    val latest = rememberUpdatedState(message)
    val display = if (message.isStreaming) {
        rememberStreamingDisplay(message)
    } else {
        latest
    }
    val prefix = display.value
    val current = latest.value
    // 来源表按前缀算；流式中角标不插入正文（尾巴是纯文本，插在中间会来回跳），定稿再插。
    val rendered = remember(prefix.raw) { ReplyMarkdown.prepare(prefix) }
    // 正文列宽度只给公式做超宽判定。以前在 `MarkdownText` 里用 `BoxWithConstraints` 取，
    // 但它是子组合布局、更新晚一帧，流式每拍会先把上一拍的 layout 画出来（真机：正文从
    // 第一句重排闪一下）。宽度不是每次文本变化都要算的东西，在布局时量一次即可。
    var contentWidthPx by remember { mutableIntStateOf(0) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { size ->
                if (size.width != contentWidthPx) contentWidthPx = size.width
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (message.isStreaming) {
            // 流式：快照整段解析成块，**每块一个 RichText** 渲染；快照之后的增量作为一段
            // **独立的纯文本**紧贴在最后一块下面。不把尾巴并进模型：最后一块若是列表/表格，
            // 每个增量都会让整块重新排版，真机上表现为拍点闪烁（2026-12-01 回归）。
            // 尾巴和最后一块之间不加 8dp（由块本身的 padding 控制），避免「另起一段」的断缝。
            val streamText = current.blocks.filterIsInstance<Block.Text>().joinToString("") { it.text }
            val prefixText = prefix.blocks.filterIsInstance<Block.Text>().joinToString("") { it.text }
            val appended = streamText.startsWith(prefixText)
            val tail = if (appended) streamText.substring(prefixText.length) else ""
            val blocks = remember(prefixText, rendered.sources) {
                if (prefixText.isBlank()) {
                    emptyList()
                } else {
                    MarkdownParser.parse(prefixText, rendered.sources)
                }
            }
            if (
                !appended ||
                prefixText.isEmpty() ||
                !streamingMarkdownEnabled(streaming = true, textLength = streamText.length)
            ) {
                if (streamText.isNotEmpty()) {
                    Text(text = streamText, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                Column {
                    blocks.forEachIndexed { index, block ->
                        MarkdownBlock(
                            block = block,
                            modifier = if (index == blocks.lastIndex) {
                                Modifier
                            } else {
                                Modifier.padding(bottom = 8.dp)
                            },
                            streaming = true,
                            maxWidthPx = contentWidthPx,
                        )
                    }
                    if (tail.isNotEmpty()) {
                        Text(text = tail, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        } else {
            current.blocks.forEachIndexed { index, block ->
                when (block) {
                    is Block.Text -> if (block.text.isNotEmpty()) {
                        if (block.isTemplate) {
                            Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                        } else {
                            val markdown = rendered.textBlocks[index]
                            if (markdown == null) {
                                Text(text = block.text, style = MaterialTheme.typography.bodyLarge)
                            } else {
                                MarkdownText(
                                    markdown = markdown,
                                    sources = rendered.sources,
                                    maxWidthPx = contentWidthPx,
                                )
                            }
                        }
                    }
                    // 搜索/工具块属于来源卡（42/43），这一轮不画；思考块由 ThinkingArea 统一画。
                    else -> Unit
                }
            }
        }
    }
}

/**
 * 流式中的**格式化前缀**：按 [streamRenderIntervalMs] 的节拍取一次最新消息。
 *
 * 只在 `streaming` 期间调用；定稿后调用方切回 `rememberUpdatedState`，采样协程随之取消。
 */
@Composable
private fun rememberStreamingDisplay(message: Message.Assistant): State<Message.Assistant> {
    val latest = rememberUpdatedState(message)
    val throttled = remember(message.id) { mutableStateOf(message) }
    LaunchedEffect(message.id) {
        // 从「已停止」切回「生成中」时先落一份，别让上一轮的旧内容先显示一拍。
        throttled.value = latest.value
        while (true) {
            delay(streamRenderIntervalMs(latest.value.text.length))
            throttled.value = latest.value
        }
    }
    return throttled
}
