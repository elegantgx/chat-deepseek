package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsIconButton
import com.elegantgx.deepseek.ui.components.DsSmallOutlineButton
import com.elegantgx.deepseek.ui.components.DsSourceBar
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.components.DsWaitDots
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.delay
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Attachment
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

/** 新一轮开始后忽略发送按钮那一下的触摸信号；超过这个时间才算用户中途触摸。 */
private const val TOUCH_GRACE_MS = 600L

/** 气泡滚出视口后再多推一小段，避免边缘剩下几像素的“小尾巴”。 */
private val REVEAL_OVERSHOOT_DP = 24.dp

/**
 * 37 的消息流，视觉按 `docs/android-visual.md`，尺寸/颜色全部取 token。这一层只做「能读、能点」，
 * 数据动作全部回调给 [ChatScreen]。滚动策略对齐官方 App：发送后由 [SendReveal] 匀速滚一次把用户
 * 气泡送出视口，之后不再自动跟随；[FollowPolicy] 只管换消息/切分支时的贴底与用户接管。
 */
@Composable
internal fun ChatMessageList(
    sessionId: String,
    rows: List<Message>,
    versions: Map<String, Versions>,
    /** 当前会话正在生成：分支翻页与重新生成都要停手。 */
    busy: Boolean,
    /** 聊天页任意触摸的计数；新的一轮内会忽略发送按钮那一下。 */
    userTouchSignal: Int,
    /** 正在朗读的回复 id；null 表示没在朗读。 */
    speakingId: String?,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    /** 上传失败回复的「重试」：重新上传附件后接着生成。 */
    onRetryUpload: (String) -> Unit,
    onContinue: (String) -> Unit,
    onSelectVersion: (String) -> Unit,
    /** 点某条回复的费用图标：打开本轮消耗抽屉。 */
    onOpenCost: (String) -> Unit,
    /** 长按某条消息：打开 38 长按菜单；第二个参数是手指在窗口坐标里的位置（浮卡跟手）。 */
    onLongPress: (String, Offset) -> Unit,
    /**
     * 打开某条回复的 42 来源卡：[index] 为正文角标的来源编号（只显示这一条），
     * null 是来源条的完整总览。
     */
    onOpenSources: (String, Int?) -> Unit,
    /** 读图片附件原件（本地优先、没有就问服务端）；缩略图与全屏大图共用。 */
    loadImageBytes: suspend (Attachment) -> ByteArray?,
    /** 点图片缩略图：打开全屏大图。 */
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 末尾放一个 1dp 锚点：滚到它就等于滚到底，不用自己算内容高度。
    val anchorIndex = rows.size
    // 首条消息默认跟随；长会话打开时直接从最后一项量起，不会先画一帧顶部再跳到底。
    val listState = remember(sessionId) { LazyListState(firstVisibleItemIndex = anchorIndex) }
    val density = LocalDensity.current
    val anchorGapPx = with(density) { BOTTOM_ANCHOR_HEIGHT.roundToPx() }
    val restoreThresholdPx = with(density) { FOLLOW_RESTORE_THRESHOLD_DP.roundToPx() }
    val revealOvershootPx = with(density) { REVEAL_OVERSHOOT_DP.roundToPx() }
    val policy = remember(sessionId) { FollowPolicy(restoreThresholdPx) }
    // 锚点下标随 rows 变；已经启动的协程要读最新值，不能闭包住第一次组合的 rows.size。
    val latestAnchorIndex by rememberUpdatedState(anchorIndex)
    // 发送后的揭示：只在生成开始这一下跑一次；之后不追内容。
    val sendReveal = remember { SendReveal() }
    var revealing by remember(sessionId) { mutableStateOf(false) }
    var revealRound by remember(sessionId) { mutableIntStateOf(0) }
    var wasBusy by remember(sessionId) { mutableStateOf(false) }
    var observedUserId by remember(sessionId) { mutableStateOf<String?>(null) }
    // 用户一摸就只是停本轮；下一轮发送/继续时重置。
    var revealCancelled by remember(sessionId) { mutableStateOf(false) }
    // 发送按钮自己的按下也会计入 userTouchSignal；新一轮开始后的极短时间内忽略它。
    var roundStartedAt by remember(sessionId) { mutableLongStateOf(0L) }
    // 旧协程被取消时，finally 可能晚于新协程的 revealing = true；用运行号避免把新一轮关掉。
    val revealRun = remember(sessionId) { intArrayOf(0) }
    // 揭示可能在生成结束后还要继续滚完，不能直接闭包住启动时的 busy；用最新值判断。
    val busyNow = rememberUpdatedState(busy)
    // 用户消息变化（新发送/换会话加载）时重启揭示；纯文字增量不会改这个 id。
    val lastUserId = rows.lastOrNull { it is Message.User }?.id

    /**
     * 立即贴底：只用于「换消息 / 松手回到附近 / 点下箭头」这类离散动作，不带滚动动画。
     * 手势/惯性期间绝不请求：它会取消正在进行的滚动，等于和用户抢位置。
     */
    fun pinToBottom() {
        if (listState.isScrollInProgress) return
        if (!policy.requestProgrammaticFollow()) return
        listState.requestScrollToItem(latestAnchorIndex)
    }

    // 用户滚动的唯一判据是 isScrollInProgress：本文件的贴底与揭示分别用
    // `requestScrollToItem` 和 `dispatchRawDelta`，两者都不产生「滚动进行中」状态，
    // 所以这里为真只可能是用户拖动或松手后的惯性。
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.isScrollInProgress to
                (listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
        }.collect { (scrolling, _) ->
            when {
                // 手势结束（含惯性）：只按距底距离重新武装跟随，**这里绝不程序化贴底**。
                // 以前这里会 pinToBottom()：底部往上翻不到阈值（48dp）就松手时，列表被瞬间
                // 拉回底部，观感就是「跟手指对抗、一松手就回弹」，所以拿掉了。
                // 需要贴底的是离散动作（换消息/点下箭头/发送揭示），它们各自有入口。
                !scrolling && policy.userScrolling ->
                    policy.onUserScrollEnd(listState.bottomDistancePx(anchorGapPx))
                scrolling && !policy.userScrolling -> {
                    policy.onUserScrollStart()
                    policy.onUserScrollPosition(listState.bottomDistancePx(anchorGapPx))
                }
                scrolling -> policy.onUserScrollPosition(listState.bottomDistancePx(anchorGapPx))
            }
        }
    }

    // 只有「换了一条消息」才立即贴底：新消息、打开会话、切分支。
    // 同一个 id 的文字增量/工具块/定稿换排版都不再触发；流式内容不再自动跟随。
    val lastRowId = rows.lastOrNull()?.id
    LaunchedEffect(sessionId, rows.size, lastRowId) {
        pinToBottom()
    }

    // 整页触摸（含输入卡）：停止本轮；但发送按钮的 down 不能把自己的揭示停掉，
    // 用「新一轮开始后的 600ms 宽限」区分。
    LaunchedEffect(userTouchSignal) {
        if (userTouchSignal > 0 &&
            System.currentTimeMillis() - roundStartedAt > TOUCH_GRACE_MS
        ) {
            revealCancelled = true
        }
    }

    // 新一轮：开始生成（新发送/继续/重新生成）且用户消息已就绪。
    // 触摸只停本轮；这里在下一轮把取消标志清掉。
    LaunchedEffect(sessionId, busy, lastUserId) {
        val newRound = busy && (!wasBusy || lastUserId != observedUserId)
        if (newRound && lastUserId != null) {
            revealCancelled = false
            roundStartedAt = System.currentTimeMillis()
            revealRound++
        }
        wasBusy = busy
        observedUserId = lastUserId
    }

    // 揭示本身不 key busy：生成结束后如果还有内容可滚，要一直滚到用户气泡离开。
    // 新的一轮会通过 revealRound 取消上一轮的协程。
    LaunchedEffect(sessionId, revealRound) {
        if (revealRound == 0) return@LaunchedEffect
        val userIndex = rows.indexOfLast { it is Message.User }
        if (userIndex < 0) return@LaunchedEffect
        val run = ++revealRun[0]
        revealing = true
        try {
            listState.revealAfterSend(
                userMessageIndex = userIndex,
                anchorIndex = { latestAnchorIndex },
                reveal = sendReveal,
                overshootPx = revealOvershootPx,
                isCancelled = { revealCancelled },
                isGenerating = { busyNow.value },
            )
        } finally {
            if (revealRun[0] == run) revealing = false
        }
    }

    // 右下角「回到底部」：揭示期间不显示；不在底部时才出现。点击只跳一次，不恢复跟随。
    val showJumpToBottom by remember(sessionId) {
        derivedStateOf { !revealing && listState.canScrollForward }
    }

    // 列表滚动后顶边会切出半行字；官方 App 用淡出遮住，这里保持同一处理。
    val showTopFade by remember(sessionId) {
        derivedStateOf { listState.canScrollBackward }
    }

    // 折叠状态按消息记：用户点过就覆盖默认值，换会话重置（状态只活在界面层，不进会话 JSON）。
    val expanded = remember(sessionId) { mutableStateMapOf<String, Boolean>() }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 消息区按下就停本轮揭示；只观察按下，不消费子项的点击/长按/选择。
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    revealCancelled = true
                }
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = DsDimens.chatHorizontal,
                end = DsDimens.chatHorizontal,
                top = 12.dp,
                bottom = DsDimens.chatBottom,
            ),
            verticalArrangement = Arrangement.spacedBy(DsDimens.messageGap),
        ) {
            items(rows, key = { it.id }) { message ->
                when (message) {
                    is Message.User -> UserMessageRow(
                        message = message,
                        loadImageBytes = loadImageBytes,
                        onOpenImage = onOpenImage,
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
                        onRetryUpload = onRetryUpload,
                        onContinue = onContinue,
                        onSelectVersion = onSelectVersion,
                        onOpenCost = onOpenCost,
                    )
                    is Message.Other -> Unit
                }
            }
            // 1dp 锚点：requestScrollToItem 只要把这一项放到测量结果的最底部，就等价于「贴底」，
            // 不必自己累加内容高度。高度也参与「距底多远」的计算，见 [distanceToBottomPx]。
            item(key = "__bottom__") { Spacer(Modifier.height(BOTTOM_ANCHOR_HEIGHT)) }
        }
        if (showTopFade) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to dsColors.bg,
                            0.35f to dsColors.bg,
                            1f to dsColors.bg.copy(alpha = 0f),
                        ),
                    ),
            )
        }
        if (showJumpToBottom) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
                    .size(DsDimens.scrollBottom)
                    .shadow(4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(dsColors.bg)
                    .border(1.dp, dsColors.border, CircleShape)
                    .clickable {
                        // 这是一次手动跳转：只把跟随状态重新武装（下次换消息时贴底），
                        // 不恢复流式内容跟随；跳完如果回答继续长，按钮会再次出现。
                        policy.onUserScrollEnd(distanceToBottomPx = 0)
                        listState.requestScrollToItem(latestAnchorIndex)
                    },
                contentAlignment = Alignment.Center,
            ) {
                DsIcon(
                    icon = R.drawable.ds_chevron_down,
                    contentDescription = stringResource(R.string.android_scroll_to_bottom),
                    size = 16.dp,
                    tint = dsColors.text2,
                )
            }
        }
    }
}

/**
 * 用户消息：气泡与附件行都用默认样式；附件缩略图的解码属功能之外的开销，视觉阶段再定。
 */
@Composable
private fun UserMessageRow(
    message: Message.User,
    loadImageBytes: suspend (Attachment) -> ByteArray?,
    onOpenImage: (Attachment) -> Unit,
    onLongPress: (String, Offset) -> Unit,
) {
    // 附件（图片 + 文件卡）全部排在气泡上方一行（官方 App 是附件在前、文字在后），
    // 顺序保持消息里的原顺序；气泡在下面。见 `docs/android/mockups/screens/chat-main-files.html`。
    // 长按位置要交给 38 浮卡定位：pointerInput 给的是行内坐标，先把行在窗口里的位置记下来。
    // 用普通数组而不是 snapshot state：滚动时位置每帧都变，放进 state 会让整行跟着重组。
    val origin = remember(message.id) { floatArrayOf(0f, 0f) }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            // 稿子的用户气泡右缘比正文多探出 8dp，与输入卡的 16dp 内边线对齐。
            .offset(x = 8.dp)
            // 长按打开 38 菜单：用 pointerInput 而不是给整行加 clickable，
            // 免得用户消息也长出点击涟漪——这里只有「长按」一个手势。
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                origin[0] = position.x
                origin[1] = position.y
            }
            .pointerInput(message.id) {
                detectTapGestures(
                    onLongPress = { offset ->
                        onLongPress(message.id, Offset(origin[0] + offset.x, origin[1] + offset.y))
                    },
                )
            },
        contentAlignment = Alignment.TopEnd,
    ) {
        val bubbleMaxWidth = maxWidth - DsDimens.bubbleMaxInset
        Column(horizontalAlignment = Alignment.End) {
            if (message.files.isNotEmpty()) {
                UserAttachmentRow(
                    files = message.files,
                    loadBytes = loadImageBytes,
                    onOpenImage = onOpenImage,
                    // 附件行与气泡之间留 8dp（稿件 `.msg-user.is-stack` 的 gap）。
                    modifier = Modifier.padding(bottom = DsDimens.attachmentGap),
                )
            }
            if (message.content.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .widthIn(max = bubbleMaxWidth)
                        .clip(DsShapes.bubble)
                        .background(dsColors.bubble)
                        .padding(
                            horizontal = DsDimens.bubblePadH,
                            vertical = DsDimens.bubblePadV,
                        ),
                ) {
                    DsText(
                        text = message.content,
                        style = DsType.bubble,
                        color = dsColors.text,
                    )
                }
            }
        }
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
    onLongPress: (String, Offset) -> Unit,
    onOpenSources: (String, Int?) -> Unit,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    onRetryUpload: (String) -> Unit,
    onContinue: (String) -> Unit,
    onSelectVersion: (String) -> Unit,
    onOpenCost: (String) -> Unit,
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

    // 同 UserMessageRow：行窗口坐标只放在普通数组里，滚动时不触发重组。
    val origin = remember(message.id) { floatArrayOf(0f, 0f) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                origin[0] = position.x
                origin[1] = position.y
            }
            .pointerInput(message.id) {
                detectTapGestures(
                    onLongPress = { offset ->
                        onLongPress(message.id, Offset(origin[0] + offset.x, origin[1] + offset.y))
                    },
                )
            },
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
            // 角标带上来源编号（42 只显示被点的那一条）；来源条传 null 看总览。
            onOpenSources = { index -> onOpenSources(message.id, index) },
        )
        if (waitingForFirstToken(message)) {
            DsWaitDots(modifier = Modifier.padding(top = 8.dp))
        }
        // 失败与停止都只贴一行字，不改下面的操作行。
        if (message.isFailed) {
            ReplyNotice(
                text = message.error?.message?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.android_reply_failed),
                error = true,
            )
        } else if (message.status == ReplyStatus.STOPPED) {
            ReplyNotice(
                text = stringResource(R.string.android_generation_stopped),
                error = false,
            )
        }
        // 上传失败才有「重试」：重新上传原件后继续生成，不是重新生成整条回答。
        if (canRetryUpload(message) && !busy) {
            DsSmallOutlineButton(
                text = stringResource(R.string.retry),
                onClick = { onRetryUpload(message.id) },
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        if (!streaming && !message.isPending) {
            // 稿件 chat-main-stopped：已停止生成 → 继续生成 → 复制/朗读/重新生成 → 分支行。
            // 所以继续生成是操作行**上面**的独立按钮，不再塞在操作行下面。
            if (canContinueReply(message) && !busy) {
                DsSmallOutlineButton(
                    text = stringResource(R.string.continue_generating),
                    onClick = { onContinue(message.id) },
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            // 来源条在正文下面、操作行上面（稿子里就是这一层）：点开才是 42 来源卡。
            SourceBar(message = message, onOpenSources = { id -> onOpenSources(id, null) })
            ReplyActions(
                message = message,
                text = answerText,
                hasText = hasText,
                busy = busy,
                speaking = speaking,
                // 入口只看消息里是否存了可解析的 cost；旧消息没有该字段就永远不显示，展示时不补算。
                showCost = message.cost != null,
                onCopy = onCopy,
                onSpeak = onSpeak,
                onRegenerate = onRegenerate,
                onOpenCost = { onOpenCost(message.id) },
            )
            BranchSwitcher(versions = versions, busy = busy, onSelectVersion = onSelectVersion)
        }
    }
}

/** 回复末尾的一行提示：失败红色带警告图标，停止弱化灰。 */
@Composable
private fun ReplyNotice(text: String, error: Boolean) {
    Row(
        modifier = Modifier.padding(top = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (error) {
            DsIcon(
                icon = R.drawable.ds_warn,
                contentDescription = null,
                size = 14.dp,
                tint = dsColors.danger,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        DsText(
            text = text,
            style = DsType.thinking,
            color = if (error) dsColors.danger else dsColors.text3,
        )
    }
}

/**
 * 37 的来源条：`N 个网页`，点开 42 来源卡。只在定稿后出现——流式中来源还在变，
 * 计数与正文角标要同一时刻给。
 */
@Composable
private fun SourceBar(message: Message.Assistant, onOpenSources: (String) -> Unit) {
    if (message.isStreaming || message.isPending) {
        return
    }
    // 计数与 42 来源卡用同一份完整来源表（含 deep_search 读过的网页），
    // 否则「N 个网页」会和卡片条目数对不上。
    val sources = remember(message.raw) { ReplyMarkdown.prepare(message).sources }
    val count = sources.size
    if (count == 0) {
        return
    }
    // 单复数在英文里不同：1 条用 message_search_summary，其余带 count。
    val label = if (count == 1) {
        tr(R.string.message_search_summary)
    } else {
        tr(R.string.message_search_summaries, "count" to count)
    }
    DsSourceBar(
        label = label,
        iconUrls = sources.map { it.siteIcon },
        onClick = { onOpenSources(message.id) },
        modifier = Modifier.padding(top = 16.dp),
    )
}

/**
 * 思考区：标题 + 展开/收起；展开时小字浅色、限高 5 行并内部滚动。
 * 思考进行中默认展开并跟到最新一行；回答到达后默认收起（用户手动展开过的保留）。
 */
@Composable
private fun ThinkingArea(
    reply: Message.Assistant,
    expanded: Boolean,
    now: Long,
    onToggle: () -> Unit,
) {
    val title = thinkingTitle(reply, now) ?: return
    // 稿件给了两种箭头：思考进行中（5 行窗口）是竖向双箭头 i-expand（表示窗口内还能上下滚），
    // 思考结束后展开全文才是向下的单箭头；收起态用 chevron-right。之前两种都用右侧箭头转 90°，
    // 进行中的那一屏对不上。
    val thinking = isThinkingInProgress(reply)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(DsDimens.thinkingRow)
                // 思考标题是一行浅色文字，按下时不该冒出一条灰底状态层（116）；
                // 点击/展开照旧，只把 M3 的水波纹与按压层关掉。
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggle,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DsIcon(
                icon = R.drawable.ds_think,
                contentDescription = null,
                size = DsDimens.thinkingIcon,
                tint = dsColors.text3,
            )
            DsText(
                text = title.text(),
                modifier = Modifier.weight(1f, fill = false),
                style = DsType.thinking,
                color = dsColors.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DsIcon(
                icon = if (expanded && thinking) R.drawable.ds_expand else R.drawable.ds_chevron_right,
                contentDescription = null,
                size = 14.dp,
                tint = dsColors.text3,
                // 双箭头本身就是上下方向；单箭头展开后转 90° 变成向下的箭头。
                modifier = Modifier.rotate(if (expanded && !thinking) 90f else 0f),
            )
        }
        if (expanded) {
            // 按原始块顺序显示：思考 → 搜索 → 思考。只把思考正文拼起来的话，中间的搜索步骤
            // 整段消失，边想边搜看起来就像思考断成了两截（2026-12-01 真机发现的缺口）。
            val steps = remember(reply.raw) { replySteps(reply) }
            val contentColor = dsColors.text3
            if (thinking) {
                // 思考进行中：固定 5 行窗口，内容贴底、自动跟到最新；用户摸过就停。
                val scrollState = rememberScrollState()
                var autoScroll by remember(reply.id) { mutableStateOf(true) }
                LaunchedEffect(scrollState, autoScroll) {
                    if (!autoScroll) return@LaunchedEffect
                    snapshotFlow { scrollState.maxValue }.collect { max ->
                        if (max > 0) scrollState.scrollTo(max)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, bottom = 10.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DsDimens.thinkingWindow)
                            .verticalScroll(scrollState)
                            .pointerInput(reply.id) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    autoScroll = false
                                }
                            },
                    ) {
                        // 窗口内段间距为 0，5 行才是整行数（分隔线/半截字问题）。
                        steps.forEach { step ->
                            DsText(
                                text = when (step) {
                                    is ReplyStep.Thinking -> step.text
                                    is ReplyStep.Tool -> step.label.text()
                                },
                                style = DsType.thinking,
                                color = contentColor,
                            )
                        }
                    }
                    // 顶边 10dp 渐隐：上面还有内容，但不遮字。
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .height(DsDimens.thinkingFade)
                            .background(
                                Brush.verticalGradient(
                                    listOf(dsColors.bg, dsColors.bg.copy(alpha = 0f)),
                                ),
                            ),
                    )
                }
            } else {
                // 思考结束后默认收起；用户手动展开时给全文，不再回到限行窗口。
                Column(
                    modifier = Modifier.padding(start = 22.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    steps.forEach { step ->
                        DsText(
                            text = when (step) {
                                is ReplyStep.Thinking -> step.text
                                is ReplyStep.Tool -> step.label.text()
                            },
                            style = DsType.thinking,
                            color = contentColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyActions(
    message: Message.Assistant,
    text: String,
    hasText: Boolean,
    busy: Boolean,
    speaking: Boolean,
    showCost: Boolean,
    onCopy: (String) -> Unit,
    onSpeak: (Message.Assistant) -> Unit,
    onRegenerate: (String) -> Unit,
    onOpenCost: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasText) {
                DsIconButton(
                    onClick = { onCopy(text) },
                    icon = R.drawable.ds_copy,
                    contentDescription = stringResource(R.string.copy),
                    buttonSize = DsDimens.actionButton,
                    iconSize = DsDimens.actionIcon,
                    tint = dsColors.text3,
                )
                Spacer(Modifier.width(DsDimens.actionGap))
                DsIconButton(
                    onClick = { onSpeak(message) },
                    icon = R.drawable.ds_speak,
                    contentDescription = stringResource(
                        if (speaking) R.string.tts_stop else R.string.tts_play,
                    ),
                    buttonSize = DsDimens.actionButton,
                    iconSize = DsDimens.actionIcon,
                    tint = if (speaking) dsColors.brand else dsColors.text3,
                )
            }
            // 费用入口紧跟朗读放在左侧组：重新生成单独靠右，若把费用放到它后面，
            // 图标会被挤到行尾，与「朗读右侧」的既定位置不符。
            // 只有「消息 JSON 里存了可解析的 cost」才出现；入口由调用方判定，这里不再看价目。
            if (showCost) {
                if (hasText) Spacer(Modifier.width(DsDimens.actionGap))
                DsIconButton(
                    onClick = onOpenCost,
                    icon = R.drawable.ds_data,
                    contentDescription = stringResource(R.string.usage_cost_open),
                    buttonSize = DsDimens.actionButton,
                    iconSize = DsDimens.actionIcon,
                    tint = dsColors.text3,
                )
            }
            Spacer(Modifier.weight(1f))
            DsIconButton(
                onClick = { onRegenerate(message.id) },
                icon = R.drawable.ds_refresh,
                contentDescription = stringResource(R.string.regenerate),
                enabled = !busy,
                buttonSize = DsDimens.actionButton,
                iconSize = DsDimens.actionIcon,
                tint = dsColors.text3,
            )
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
        Row(
            modifier = Modifier.padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            DsIconButton(
                onClick = { versions.ids.getOrNull(versions.index - 1)?.let(onSelectVersion) },
                icon = R.drawable.ds_chevron_right,
                contentDescription = stringResource(R.string.android_previous),
                enabled = !busy && versions.index > 0,
                modifier = Modifier.rotate(180f),
                buttonSize = DsDimens.branchButtonW,
                iconSize = DsDimens.branchIcon,
                tint = dsColors.text3,
            )
            DsText(
                text = label,
                style = DsType.thinking.copy(fontWeight = FontWeight.Medium),
                color = dsColors.text3,
                maxLines = 1,
            )
            DsIconButton(
                onClick = { versions.ids.getOrNull(versions.index + 1)?.let(onSelectVersion) },
                icon = R.drawable.ds_chevron_right,
                contentDescription = stringResource(R.string.android_next),
                enabled = !busy && versions.index < versions.ids.size - 1,
                buttonSize = DsDimens.branchButtonW,
                iconSize = DsDimens.branchIcon,
                tint = dsColors.text3,
            )
        }
    }
}

/**
 * 一条助手回复的正文：流式中 [latest] 每增量都更新，用来把新文字续在上一拍后面；
 * [display] 是约 120ms 一拍的快照，用来格式化前缀——文字连续，只有排版是定帧的。
 */
@Composable
private fun AssistantBody(
    message: Message.Assistant,
    /** 打开这条回复的 42 来源卡；参数是角标编号（null 由上层来源条给，这里始终有编号）。 */
    onOpenSources: (Int) -> Unit,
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
    // 定稿正文按文本组渲染：服务端会在带引用的块后另起一块（句号可能落在后一块），
    // 这里把同组后续块映射回组，界面只在组的第一块渲染一次。
    val textGroupByBlock = remember(rendered) {
        buildMap {
            rendered.textGroups.forEach { group ->
                group.indexes.forEach { put(it, group) }
            }
        }
    }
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
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                    DsText(text = streamText, style = DsType.body)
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
                        DsText(text = tail, style = DsType.body)
                    }
                }
            }
        } else {
            current.blocks.forEachIndexed { index, block ->
                when (block) {
                    is Block.Text -> {
                        val group = textGroupByBlock[index]
                        if (group != null) {
                            // 组内只在第一块渲染；后续块是服务端为引用另起的文本块（例如句号）。
                            // 组 markdown 可能由多块拼成，空的首块也不能直接跳过。
                            if (index == group.firstIndex && group.markdown.isNotBlank()) {
                                MarkdownText(
                                    markdown = group.markdown,
                                    sources = rendered.sources,
                                    maxWidthPx = contentWidthPx,
                                    // A′：只给定稿正文注入可点角标；流式路径（MarkdownBlock）
                                    // 不传回调，保持原来的纯文本角标。
                                    onCitationClick = { number -> onOpenSources(number) },
                                )
                            }
                        } else if (block.text.isNotEmpty()) {
                            // 模板块没有进文本组；和以前一样按纯文本画。
                            DsText(text = block.text, style = DsType.body)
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
 * 距列表末尾的像素数：`LazyListState` 没有现成 API，这里只取值；
 * 判据与阈值都在纯函数 [distanceToBottomPx] 里，便于单测。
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

/**
 * 发送后的匀速揭示：用户气泡在视口内就按 [SendReveal] 固定速度滚到它移出上沿，触摸即停；
 * 不在视口内先瞬移贴底再看一眼。程序化滚动用 `dispatchRawDelta`，不置 `isScrollInProgress`。
 */
private suspend fun LazyListState.revealAfterSend(
    userMessageIndex: Int,
    anchorIndex: () -> Int,
    reveal: SendReveal,
    overshootPx: Int,
    isCancelled: () -> Boolean,
    isGenerating: () -> Boolean,
) {
    // 等一帧，让「新消息贴底」的 requestScrollToItem 先在这个测量周期落位。
    withFrameNanos { }
    if (isCancelled()) return
    if (isScrollInProgress) return

    fun visibleUserItem() = layoutInfo.visibleItemsInfo.firstOrNull {
        it.index == userMessageIndex && !isFullyAboveViewport(it.offset, it.size)
    }

    // 不在视口内：瞬移到最底部，再看一眼。仍在屏幕外就停（例如继续生成时用户气泡在很上面）。
    if (visibleUserItem() == null) {
        requestScrollToItem(anchorIndex())
        // 两次帧：requestScrollToItem 在下一帧测量时落位，再等一帧才读到新布局。
        withFrameNanos { }
        withFrameNanos { }
        if (isCancelled()) return
        if (isScrollInProgress) return
    }

    val start = withFrameNanos { it }
    val startLayout = layoutInfo
    if (visibleUserItem() == null) return
    val viewportHeight = (startLayout.viewportEndOffset - startLayout.viewportStartOffset).toFloat()
    val speed = reveal.speedPxPerSecond(viewportHeight)
    var previous = start

    while (true) {
        val now = withFrameNanos { it }
        val elapsed = (now - previous) / 1_000_000_000f
        previous = now
        if (isCancelled()) return
        if (isScrollInProgress) return

        val current = layoutInfo.visibleItemsInfo.firstOrNull { it.index == userMessageIndex }
        if (current == null) {
            // 可见项里已经没有它了：再多推一小段，把边缘可能剩下的几像素彻底送出去。
            if (overshootPx > 0) dispatchRawDelta(overshootPx.toFloat())
            return
        }
        if (current.offset + current.size <= -overshootPx) return

        val step = reveal.stepPx(speed, elapsed)
        if (step <= 0f) return
        val consumed = dispatchRawDelta(step)
        // 内容还不够长，滚不动：生成中下一帧再试；生成结束就停（已经没有东西可滚）。
        if (consumed <= 0f && !isGenerating()) return
    }
}
