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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.Versions
import com.elegantgx.deepseek.data.reply.canContinueReply
import com.elegantgx.deepseek.render.MarkdownBlock
import com.elegantgx.deepseek.render.MarkdownParser
import com.elegantgx.deepseek.render.MarkdownText
import com.elegantgx.deepseek.render.ReplyMarkdown
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 距底多少以内算「用户回到了（或接近）底部」。48dp 约两三行：比底部 padding（12dp）
 * 和条间距（20dp）宽裕，又远小于一屏，用户真上翻读历史时不会被误判成「到底」。
 */
private val FOLLOW_RESTORE_THRESHOLD_DP = 48.dp

/** 列表末尾锚点的高度；贴底位置与「距底多远」都用它。 */
private val BOTTOM_ANCHOR_HEIGHT = 1.dp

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
 * 滚动策略：贴着底时跟随新内容；用户主动往上翻之后就不抢滚动位置；回到底部（或接近）才恢复。
 * 「要不要跟随」在 [FollowPolicy] 里，是纯状态机、有 JVM 单测；这里只负责把 Compose 的
 * 手势/布局信号翻译成状态机输入，并用 `requestScrollToItem` 在测量前贴底（不再每拍硬跳）。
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
    // 末尾放一个 1dp 锚点：滚到它就等于滚到底，不用自己算内容高度。
    val anchorIndex = rows.size
    // 首条消息默认跟随；长会话打开时直接从最后一项量起，不会先画一帧顶部再跳到底。
    val listState = remember(sessionId) { LazyListState(firstVisibleItemIndex = anchorIndex) }
    val density = LocalDensity.current
    val anchorGapPx = with(density) { BOTTOM_ANCHOR_HEIGHT.roundToPx() }
    val restoreThresholdPx = with(density) { FOLLOW_RESTORE_THRESHOLD_DP.roundToPx() }
    val policy = remember(sessionId) { FollowPolicy(restoreThresholdPx) }
    // 内容每次变都会换指纹；它只决定「要不要试一次贴底」，不参与跟随状态迁移。
    val contentRevision = messageListRevision(rows)
    // 锚点下标随 rows 变；已经启动的协程要读最新值，不能闭包住第一次组合的 rows.size。
    val latestAnchorIndex by rememberUpdatedState(anchorIndex)
    // 键盘弹出/收起改的是列表高度，不在 rows 里；单独记一份，变化后按同一规则贴底。
    var viewportHeight by remember(sessionId) { mutableIntStateOf(0) }

    /**
     * 程序化贴底：`requestScrollToItem` 在下一帧测量前落位、不带滚动动画，也不产生
     * `isScrollInProgress`（旧实现的 `scrollToItem` 两者都会，正是跟随被自己关掉的根因）。
     *
     * 手势/惯性期间绝不请求：这个 API 会取消正在进行的滚动，请求了就等于和用户抢位置。
     */
    fun pinToBottom() {
        if (listState.isScrollInProgress) return
        if (!policy.requestProgrammaticFollow()) return
        listState.requestScrollToItem(latestAnchorIndex)
    }

    // 用户滚动的唯一判据是 isScrollInProgress：本文件贴底只用 requestScrollToItem，
    // 它不产生「滚动进行中」状态，所以这里为真只可能是用户拖动或松手后的惯性。
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.isScrollInProgress to
                (listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }.collect { (scrolling, _) ->
            when {
                // 手势结束（含惯性）：按距底距离决定是否恢复跟随，恢复了才贴一次底。
                !scrolling && policy.userScrolling ->
                    if (policy.onUserScrollEnd(listState.bottomDistancePx(anchorGapPx))) pinToBottom()
                scrolling && !policy.userScrolling -> {
                    policy.onUserScrollStart()
                    policy.onUserScrollPosition(listState.bottomDistancePx(anchorGapPx))
                }
                scrolling -> policy.onUserScrollPosition(listState.bottomDistancePx(anchorGapPx))
            }
        }
    }

    // 内容增长：文字增量、工具块/搜索块到达、停止与定稿换完整排版都会换指纹。
    // 用户上翻时这里自然不贴底，新内容不会抢走阅读位置。
    LaunchedEffect(sessionId, contentRevision) {
        pinToBottom()
    }

    // 数据没变但高度变了也会发生（定稿后公式/Mermaid/代码高亮出图、字号换排版、键盘压扁视口）：
    // 贴底状态下只要「下面又出现内容」就补一次。只补贴底，不反过来关跟随——那是手势的事。
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }.collect { forward ->
            if (forward) pinToBottom()
        }
    }

    // 视口高度变化（键盘、待发附件行、旋转）：按同一个跟随规则再贴一次。
    LaunchedEffect(sessionId, viewportHeight) {
        if (viewportHeight > 0) pinToBottom()
    }

    // 折叠状态按消息记：用户点过就覆盖默认值，换会话重置（状态只活在界面层，不进会话 JSON）。
    val expanded = remember(sessionId) { mutableStateMapOf<String, Boolean>() }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                // 只为了触发「视口高度变了」这次贴底尝试；写状态会安排在下一帧重组，
                // 不在布局阶段直接动 LazyListState。
                if (size.height != viewportHeight) viewportHeight = size.height
            },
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
        // 1dp 锚点：requestScrollToItem 只要把这一项放到测量结果的最底部，就等价于「贴底」，
        // 不必自己累加内容高度。高度也参与「距底多远」的计算，见 [distanceToBottomPx]。
        item(key = "__bottom__") { Spacer(Modifier.height(BOTTOM_ANCHOR_HEIGHT)) }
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
        AssistantBody(
            message = message,
            // 引用角标点击与来源条走同一个入口：都打开这条回复的 42 来源卡。
            onOpenSources = { onOpenSources(message.id) },
        )
        if (waitingForFirstToken(message)) {
            // 3a-1 只给一个可读状态，不做三个点的动画（动画属于视觉层）。
            Text(text = stringResource(R.string.android_replying))
        }
        // 失败与停止都只贴一行字，不改下面的操作行。
        if (message.isFailed) {
            Text(
                text = message.error?.message?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.android_reply_failed),
                color = MaterialTheme.colorScheme.error,
            )
        } else if (message.status == ReplyStatus.STOPPED) {
            Text(text = stringResource(R.string.android_generation_stopped))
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
    // 计数与 42 来源卡用同一份完整来源表（含 deep_search 读过的网页），
    // 否则「N 个网页」会和卡片条目数对不上。
    val count = remember(message.raw) { ReplyMarkdown.prepare(message).sources.size }
    if (count == 0) {
        return
    }
    TextButton(onClick = { onOpenSources(message.id) }) {
        // 单复数在英文里不同：1 条用 message_search_summary，其余带 count。
        val label = if (count == 1) {
            tr(R.string.message_search_summary)
        } else {
            tr(R.string.message_search_summaries, "count" to count)
        }
        Text(text = label)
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
            Text(text = title.text())
            TextButton(onClick = onToggle) {
                Text(text = if (expanded) tr(R.string.android_collapse) else tr(R.string.android_expand))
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
                            text = step.label.text(),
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
                Text(text = stringResource(R.string.copy))
            }
            TextButton(onClick = { onSpeak(message) }) {
                Text(text = if (speaking) tr(R.string.tts_stop) else tr(R.string.tts_play))
            }
        }
        TextButton(onClick = { onRegenerate(message.id) }, enabled = !busy) {
            Text(text = stringResource(R.string.regenerate))
        }
        if (canContinueReply(message) && !busy) {
            TextButton(onClick = { onContinue(message.id) }) {
                Text(text = stringResource(R.string.continue_generating))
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
                Text(text = stringResource(R.string.android_previous))
            }
            Text(text = label)
            TextButton(
                onClick = { versions.ids.getOrNull(versions.index + 1)?.let(onSelectVersion) },
                enabled = !busy && versions.index < versions.ids.size - 1,
            ) {
                Text(text = stringResource(R.string.android_next))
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
private fun AssistantBody(
    message: Message.Assistant,
    /** 打开这条回复的 42 来源卡；引用角标与来源条共用。 */
    onOpenSources: () -> Unit,
) {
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
                                    // A′：只给定稿正文注入可点角标；流式路径（MarkdownBlock）
                                    // 不传回调，保持原来的纯文本角标。
                                    onCitationClick = { onOpenSources() },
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

/**
 * 距列表末尾还有多少像素；输入取自 [LazyListState.layoutInfo]，语义见 [distanceToBottomPx]。
 *
 * `LazyListState` 没有现成的「距底距离」API，这里只做取值；判据与阈值都在纯函数里，
 * 便于单测覆盖「最后一条可见」「锚点可见」「后面还隔着整条消息」三种情况。
 */
private fun LazyListState.bottomDistancePx(anchorGapPx: Int): Int {
    val layout = layoutInfo
    val last = layout.visibleItemsInfo.lastOrNull() ?: return 0
    return distanceToBottomPx(
        canScrollForward = canScrollForward,
        totalItems = layout.totalItemsCount,
        lastVisibleIndex = last.index,
        lastVisibleEndOffset = last.offset + last.size,
        viewportEndOffset = layout.viewportEndOffset,
        // 锚点自己是最后一项；最后一条消息还可见时，中间还隔着条间距与锚点高度。
        trailingGapPx = layout.mainAxisItemSpacing + anchorGapPx,
    )
}
