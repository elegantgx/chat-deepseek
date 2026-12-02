package com.elegantgx.deepseek.ui.screens.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.speech.AndroidAudioFocus
import com.elegantgx.deepseek.data.speech.ReadAloudPlayer
import com.elegantgx.deepseek.data.speech.VoiceRecorder
import com.elegantgx.deepseek.data.speech.pcm16WavOrNull
import com.elegantgx.deepseek.data.state.Draft
import com.elegantgx.deepseek.render.CitationSource
import com.elegantgx.deepseek.render.ReplyMarkdown
import com.elegantgx.deepseek.render.sourcesFor
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.screens.isSessionExpired

/**
 * 11（新对话）与 37（有消息）的聊天正文，外加盖在它上面的 38 长按菜单、39 选中态、42 来源卡。
 *
 * 这三屏在稿子里都是「37 上的一层」：38 是浮卡、39 是选中态、42 是底部抽屉。
 * 3a-1 用 Material3 的默认浮层表达（`ModalBottomSheet` / `AlertDialog`），不画稿子的外形；
 * 但层里的每一项都接到真动作或真数据，关掉就回 37，不新增只用于调试的控件。
 *
 * 40/41 按住说话也画在这一屏上：录音状态（松开取消 / 上滑取消）用整屏浮层表达，
 * 但手势监听必须留在输入卡里——屏一换，正在进行的按下手势就会被组合销毁，
 * 松手就再也收不到了。所以 40/41 的路由由本 Composable 一并处理，跟 38/39/42 同一处。
 * 43 是独立的整页（`BrowseScreen`）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    runtime: ChatRuntime,
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
) {
    val store by runtime.store.collectAsStateWithLifecycle()
    val chat by runtime.chatState.collectAsStateWithLifecycle()
    val info by runtime.info.collectAsStateWithLifecycle()
    val activeId = chat.activeId
    val session = activeId?.let { chat.sessionCache[it] }
    val draft = chat.drafts[activeId] ?: Draft()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    // 朗读器要用 AudioManager，所以 Context 必须先于它声明（录音器那段也复用它）。
    val context = LocalContext.current

    // 顶栏「静音」= 全局自动朗诵开关。开关落设备本地 SharedPreferences（见 AutoReadPrefs），
    // 换服务器/账号、Activity 重建都不复位；默认关，升级上来不会被突然念出声。
    val autoReadPrefs = remember(context) { AutoReadPrefs(context) }
    var autoRead by remember { mutableStateOf(autoReadPrefs.enabled) }

    // 朗读器跟页面同生共死：离开聊天页就停声、放掉 AudioTrack、归还音频焦点。
    // 焦点实现只在真机上用，JVM 测试里 ReadAloudPlayer 直接注入 fake。
    val readAloud = remember { ReadAloudPlayer(scope, audioFocus = AndroidAudioFocus(context)) }
    val speakingId by readAloud.playingMessageId.collectAsStateWithLifecycle()
    DisposableEffect(readAloud) {
        onDispose { readAloud.release() }
    }
    LaunchedEffect(readAloud) {
        readAloud.errors.collect { snackbar.showSnackbar(it.resolve(context)) }
    }
    // 消息里的图片：点缩略图看大图。和 40/41 一样是「37 上的一层」，属于界面状态，不进路由。
    var imagePreview by remember { mutableStateOf<Attachment?>(null) }
    // 原件读取器只依赖 runtime；remember 住，避免每次重组都把新 lambda 传进消息列表。
    val loadImageBytes: suspend (Attachment) -> ByteArray? = remember(runtime) {
        { attachment -> runtime.attachmentBytes(attachment) }
    }
    // 切会话/换服务器后，上一条的朗读继续念是不对的；挂着的大图也一并关掉。
    LaunchedEffect(activeId) {
        readAloud.stop()
        imagePreview = null
    }

    val picker = rememberAttachmentPicker(
        onPicked = { files ->
            val error = store?.addDraftFiles(activeId, files)
            if (error != null) {
                scope.launch { snackbar.showSnackbar(error.message.resolve(context)) }
            }
        },
        onError = { message -> scope.launch { snackbar.showSnackbar(message) } },
    )
    // 来源展开时输入卡的「+」要变成「×」，所以这个状态要在组合里读。
    val attachmentsOpen by picker.isOpen

    val title = activeId
        ?.let { id -> chat.sessions.firstOrNull { it.id == id }?.title }
        ?.takeIf { it.isNotBlank() }
        ?: session?.title?.takeIf { it.isNotBlank() }
        ?: tr(R.string.untitled_chat)

    // 缓存被淘汰或进程重建后只剩 activeId 时，把会话详情补读回来；读失败不自动重试。
    LaunchedEffect(activeId, store) {
        val id = activeId ?: return@LaunchedEffect
        if (session == null && id !in chat.sessionLoadErrors) {
            store?.ensureSessionLoaded(id)
        }
    }

    val streaming = activeId != null && chat.streaming.contains(activeId)
    val canSend = store != null &&
        !chat.importingHistory &&
        !streaming &&
        (activeId == null || session != null) &&
        draft.prepare() != null

    fun copy(text: String) {
        clipboard.setText(AnnotatedString(text))
        scope.launch { snackbar.showSnackbar(context.getString(R.string.copied)) }
    }

    fun speak(message: Message.Assistant) {
        val text = replyPlainText(message)
        if (text.isNotEmpty()) {
            readAloud.toggle(message.id) { runtime.synthesizeSpeech(text) }
        }
    }

    // 自动朗诵：只看当前可见分支；刚打开会话时的历史回答不重播（判定在 AutoReadTracker 里）。
    // 开关关着也照常登记「已经见过」，这样打开开关后不会补念上一轮旧回答。
    val autoReadTracker = remember(activeId) { AutoReadTracker() }
    LaunchedEffect(activeId, session, autoRead) {
        val messages = session?.visibleMessages ?: return@LaunchedEffect
        val candidate = autoReadTracker.next(messages) ?: return@LaunchedEffect
        if (autoRead) {
            speak(candidate)
        }
    }

    // ---------- 40/41 按住说话 ----------
    // 录音器跟页面同生共死：离开聊天页就放弃本次录音、放掉麦克风。
    val recorder = remember { VoiceRecorder(scope) }
    LaunchedEffect(recorder) {
        recorder.errors.collect { snackbar.showSnackbar(it.resolve(context)) }
    }
    DisposableEffect(recorder) {
        onDispose { recorder.release() }
    }
    // 录音状态是界面层的：40/41 只是它的两种画法，退出这两屏不该把录音丢掉。
    var voicePhase by remember { mutableStateOf(VoicePhase.IDLE) }
    var voiceSeconds by remember { mutableIntStateOf(0) }
    // 任意触摸都停掉发送后的自动滚动；只递增计数，不消费事件。
    var userTouchSignal by remember { mutableIntStateOf(0) }

    val voicePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        scope.launch {
            snackbar.showSnackbar(
                if (granted) {
                    context.getString(R.string.android_mic_granted)
                } else {
                    context.getString(R.string.android_mic_permission_needed)
                },
            )
        }
    }

    fun hasRecordPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 结束一次按住说话。[cancelled] 指「在取消区松手」，不是调用方被取消。
     *
     * 松手和「到 120 秒上限」两条路径共用这一个出口：先把路由退回 37，再等 ASR 返回；
     * 识别结果追加到草稿末尾（Web 端插到光标处，Android 输入框还没暴露光标位置）。
     */
    fun finishVoice(cancelled: Boolean) {
        if (voicePhase != VoicePhase.RECORDING) {
            return
        }
        voicePhase = VoicePhase.IDLE
        if (cancelled) {
            recorder.cancel()
            onEvent(UiEvent.ReleaseCancel)
            return
        }
        onEvent(UiEvent.ReleaseSend)
        val targetSession = activeId
        scope.launch {
            val wav = recorder.stop()?.let { pcm16WavOrNull(it) }
            if (wav == null) {
                snackbar.showSnackbar(context.getString(R.string.android_voice_empty))
                return@launch
            }
            voicePhase = VoicePhase.TRANSCRIBING
            try {
                val text = runtime.transcribe(wav)
                if (text.isBlank()) {
                    snackbar.showSnackbar(context.getString(R.string.android_voice_unclear))
                } else {
                    val current = runtime.store.value
                    val existing = current?.getDraft(targetSession)?.text.orEmpty()
                    current?.setDraftText(targetSession, existing + text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    snackbar.showSnackbar(context.getString(R.string.android_voice_failed))
                }
            } finally {
                voicePhase = VoicePhase.IDLE
            }
        }
    }

    fun startVoice() {
        if (store == null || chat.importingHistory || voicePhase != VoicePhase.IDLE) {
            return
        }
        if (!hasRecordPermission()) {
            // 授权后要用户再按住一次：权限弹窗会打断当前手势，继续录音只会录到静音。
            voicePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        readAloud.stop()
        val started = recorder.start(onLimit = { scope.launch { finishVoice(cancelled = false) } })
        if (!started) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.android_mic_start_failed)) }
            return
        }
        voicePhase = VoicePhase.RECORDING
        onEvent(UiEvent.HoldToTalk)
    }

    // 退到后台（按 Home / 切 App）就放弃这次录音：不做前台服务，也没有理由在后台占麦克风。
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (voicePhase == VoicePhase.RECORDING) {
            finishVoice(cancelled = true)
        }
    }

    // 录音秒数：只用于 40/41 浮层上的读秒；拍照/读数都在界面层，录音器不掺和界面。
    LaunchedEffect(voicePhase) {
        if (voicePhase != VoicePhase.RECORDING) {
            voiceSeconds = 0
            return@LaunchedEffect
        }
        val startedAt = System.currentTimeMillis()
        while (true) {
            voiceSeconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            delay(500)
        }
    }

    // 浮层的目标消息：会话缓存里可能刚好没有（被淘汰/还没读回来），这时候浮层给一句话而不是空着。
    val overlayMessage = when (val route = ui.route) {
        is Route.ChatMenu -> route.messageId
        is Route.ChatSelect -> route.messageId
        is Route.SourceCard -> route.messageId
        else -> null
    }?.let { id ->
        session?.visibleMessages?.firstOrNull { it.id == id }
    }

    // 右滑打开会话抽屉（12）：横向拖动累计超过 72dp 就换屏。
    // 3a-1 不做跟手动画，也不从屏幕左缘判定——左缘要留给系统返回手势。
    val drawerSwipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    Scaffold(
        modifier = Modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    userTouchSignal++
                }
            },
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onEvent(UiEvent.OpenDrawer) }) {
                        Text(stringResource(R.string.android_menu))
                    }
                },
                actions = {
                    // 静音/自动朗诵：切开关本身不改当前这条；从「开」切到「静音」时立即停声。
                    IconButton(
                        onClick = {
                            val next = !autoRead
                            autoRead = next
                            autoReadPrefs.enabled = next
                            if (!next) {
                                readAloud.stop()
                            }
                        },
                    ) {
                        Icon(
                            painter = painterResource(
                                if (autoRead) R.drawable.ic_volume_up else R.drawable.ic_volume_off,
                            ),
                            contentDescription = stringResource(
                                if (autoRead) R.string.android_mute else R.string.android_auto_read,
                            ),
                        )
                    }
                    TextButton(
                        onClick = {
                            readAloud.stop()
                            store?.newChat()
                            onEvent(UiEvent.NewChat)
                        },
                    ) { Text(stringResource(R.string.untitled_chat)) }
                },
            )
        },
        bottomBar = {
            ChatInputBar(
                text = draft.text,
                draft = draft,
                enabled = store != null && !chat.importingHistory,
                canSend = canSend,
                streaming = streaming,
                thinking = info.preferences.thinking,
                search = info.preferences.search,
                onTextChange = { store?.setDraftText(activeId, it) },
                onSend = {
                    readAloud.stop()
                    if (store?.sendMessage(activeId) == true) {
                        onEvent(UiEvent.MessageSent)
                    }
                },
                onStop = {
                    readAloud.stop()
                    activeId?.let { store?.stopReply(it) }
                },
                attachOpen = attachmentsOpen,
                onToggleAttach = picker.toggle,
                onPickSource = picker.pick,
                onRetryAttachment = { id -> store?.retryDraftAttachment(activeId, id) },
                onRemoveAttachment = { id -> store?.removeDraftAttachment(activeId, id) },
                voiceEnabled = store != null && !chat.importingHistory,
                onVoiceStart = ::startVoice,
                onVoiceSlideCancel = {
                    if (voicePhase == VoicePhase.RECORDING) onEvent(UiEvent.SlideToCancel)
                },
                onVoiceSlideBack = {
                    if (voicePhase == VoicePhase.RECORDING) onEvent(UiEvent.SlideBack)
                },
                onVoiceRelease = { cancelled -> finishVoice(cancelled) },
                onToggleThinking = {
                    scope.launch {
                        try {
                            runtime.updatePreferences { it.withThinking(!info.preferences.thinking) }
                        } catch (e: Exception) {
                            snackbar.showSnackbar(context.getString(R.string.android_toggle_save_failed))
                        }
                    }
                },
                onToggleSearch = {
                    scope.launch {
                        try {
                            runtime.updatePreferences { it.withSearch(!info.preferences.search) }
                        } catch (e: Exception) {
                            snackbar.showSnackbar(context.getString(R.string.android_toggle_save_failed))
                        }
                    }
                },
            )
        },
    ) { inset ->
        Column(modifier = Modifier.fillMaxSize().padding(inset)) {
            if (activeId != null && activeId in chat.sessionSaveErrors) {
                SaveErrorBanner(onRetry = { store?.retrySaveSessions() })
            }
            if (chat.importingHistory) {
                Text(
                    text = stringResource(R.string.android_importing_history_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    // 右滑打开会话抽屉：只挂在消息区，输入框的文本选择、顶栏点击都不受影响。
                    // 3a-1 不做跟手动画，也不从屏幕左缘判定——左缘要留给系统返回手势。
                    .pointerInput(drawerSwipeThresholdPx) {
                        var travelled = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { travelled = 0f },
                            onDragCancel = { travelled = 0f },
                            onDragEnd = {
                                if (travelled >= drawerSwipeThresholdPx) {
                                    onEvent(UiEvent.OpenDrawer)
                                }
                                travelled = 0f
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                travelled += dragAmount
                                // 消费掉横向位移，避免同一次拖动被下层再解释一遍。
                                change.consume()
                            },
                        )
                    },
            ) {
                when {
                    store == null -> CenteredHint(stringResource(R.string.android_connecting))
                    activeId == null -> EmptyChat()
                    session == null -> SessionPlaceholder(
                        loadError = activeId in chat.sessionLoadErrors,
                        onRetry = { activeId?.let { store?.ensureSessionLoaded(it) } },
                    )
                    else -> MessageListContent(
                        sessionId = activeId,
                        session = session,
                        streaming = streaming,
                        userTouchSignal = userTouchSignal,
                        speakingId = speakingId,
                        runtime = runtime,
                        clipboard = clipboard,
                        snackbar = snackbar,
                        scope = scope,
                        readAloud = readAloud,
                        onLongPress = { id -> onEvent(UiEvent.LongPressMessage(id)) },
                        onOpenSources = { id, index ->
                            onEvent(UiEvent.OpenSourceCard(id, index))
                        },
                        loadImageBytes = loadImageBytes,
                        onOpenImage = { attachment -> imagePreview = attachment },
                    )
                }
            }
        }
    }

    // ---------- 38 长按菜单 ----------
    if (ui.route is Route.ChatMenu) {
        MessageMenuSheet(
            message = overlayMessage,
            onAction = { action ->
                val target = overlayMessage
                val sessionId = activeId
                if (target == null || sessionId == null) {
                    onEvent(UiEvent.Back)
                } else {
                    when (action) {
                        MessageAction.SELECT_TEXT -> onEvent(UiEvent.SelectText(target.id))
                        MessageAction.COPY -> {
                            copy(menuCopyText(target))
                            onEvent(UiEvent.CopyText)
                        }
                        MessageAction.REGENERATE -> {
                            readAloud.stop()
                            runtime.store.value?.regenerateReply(sessionId, target.id)
                            onEvent(UiEvent.Regenerate)
                        }
                        MessageAction.SPEAK -> {
                            (target as? Message.Assistant)?.let(::speak)
                            onEvent(UiEvent.Speak)
                        }
                    }
                }
            },
            onDismiss = { onEvent(UiEvent.Back) },
        )
    }

    // ---------- 39 文本选中 ----------
    if (ui.route is Route.ChatSelect) {
        SelectTextSheet(
            text = overlayMessage?.let(::menuCopyText),
            onDismiss = { onEvent(UiEvent.Back) },
        )
    }

    // ---------- 图片大图 ----------
    // 37 上盖一层：黑底全屏、等比完整显示；没有手势缩放/翻页（3a-2）。
    imagePreview?.let { attachment ->
        AttachmentImageViewer(
            attachment = attachment,
            loadBytes = loadImageBytes,
            onDismiss = { imagePreview = null },
        )
    }

    // ---------- 42 来源卡 ----------
    if (ui.route is Route.SourceCard) {
        // 42 用完整来源表（RenderedReply.sources）：正文角标编号就是这张表的 index，
        // deep_search 读过的网页也在这里，卡片数因此与「N 个网页」计数一致。
        // 从角标点进来时只显示那一条（同一张卡、同一个 UI）；来源条入口显示总览。
        // 标题仍按设计稿叫「搜索结果」（见 SourceCardSheet）。
        val sourceIndex = (ui.route as Route.SourceCard).sourceIndex
        val sources = (overlayMessage as? Message.Assistant)
            ?.let { ReplyMarkdown.prepare(it).sourcesFor(sourceIndex) }
            .orEmpty()
        SourceCardSheet(
            sources = sources,
            onOpen = { source -> onEvent(UiEvent.OpenBrowse(source.url, source.title)) },
            onDismiss = { onEvent(UiEvent.Back) },
        )
    }

    // ---------- 40/41 按住说话 ----------
    // 40/41 是「录音中 / 已进入取消区」两种画法，都盖在聊天上；手势监听在输入卡里，
    // 所以换屏只换浮层，不会把正在进行的手势一起销毁。
    if (ui.route is Route.ChatHold || ui.route is Route.ChatHoldCancel) {
        VoiceHoldOverlay(
            cancelling = ui.route is Route.ChatHoldCancel,
            seconds = voiceSeconds,
        )
    }

    // 已经松手、正在等 ASR：路由已退回 37，用一个不可关闭的对话框说明「在处理」。
    if (voicePhase == VoicePhase.TRANSCRIBING) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.android_transcribing_title)) },
            text = { Text(stringResource(R.string.android_transcribing_body)) },
            confirmButton = {},
        )
    }
}

/** 按住说话的三个状态；40/41 只对应前两个的浮层，识别中是收尾阶段。 */
private enum class VoicePhase { IDLE, RECORDING, TRANSCRIBING }

/** 39/38 用的可复制正文：用户消息就是正文，助手回复跳过模板块。 */
private fun menuCopyText(message: Message): String = when (message) {
    is Message.User -> message.content
    is Message.Assistant -> replyPlainText(message)
    is Message.Other -> ""
}

/**
 * 38 长按菜单（浮卡）。3a-1 用底部抽屉表达，稿子里的浮卡外形属于 3a-2。
 *
 * 动作可用性照 `messageActions` 的判据：没有正文就只留「重新生成」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageMenuSheet(
    message: Message?,
    onAction: (MessageAction) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (message == null) {
                Text(stringResource(R.string.android_message_not_loaded))
            } else {
                val actions = messageActions(message)
                if (actions.isEmpty()) {
                    Text(stringResource(R.string.android_no_message_actions))
                }
                actions.forEach { action ->
                    TextButton(onClick = { onAction(action) }, modifier = Modifier.fillMaxWidth()) {
                        Text(action.label().text(), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.close), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * 39 文本选中：与稿件一致，从底部升起抽屉（占屏约 64%），标题居中 + 右上 ✕；
 * 抽屉里是这条回复的**纯文本**，可滚动、可整段选中复制（系统选区手柄 + 系统浮条）。
 *
 * 不再给「复制整条」按钮：复制走系统选区浮条，与稿件的交互一致。
 * 局部字符级选区不在 v1 范围内（见产品文档 §11）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectTextSheet(text: String?, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 稿件：占屏约 64%（比 42 来源卡高一点，给长回答留滚动空间）。
                .fillMaxHeight(0.64f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 8.dp, top = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.android_select_text),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.align(Alignment.Center),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.close),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (text.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.android_message_not_loaded),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            } else {
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Text(
                        text = text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * 42 来源卡（底部抽屉）：站点 / 日期 / 标题 / 摘要，序号与正文角标一致。
 *
 * 条目本身不设选中态（稿子明确要求）；点一条就在 App 内打开它（43）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceCardSheet(
    sources: List<CitationSource>,
    onOpen: (CitationSource) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.search_result), style = MaterialTheme.typography.titleMedium)
            if (sources.isEmpty()) {
                Text(stringResource(R.string.android_no_sources))
            }
            sources.forEach { source ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${source.index}", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = source.siteName.ifBlank { source.url },
                            style = MaterialTheme.typography.labelMedium,
                        )
                        sourceDateLabel(source.publishedAt)?.let { date ->
                            Text(text = date, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    TextButton(
                        onClick = { onOpen(source) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    ) {
                        Text(
                            text = source.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    source.snippet?.let { snippet ->
                        Text(
                            text = snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.close), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun MessageListContent(
    sessionId: String,
    session: ChatSession,
    streaming: Boolean,
    userTouchSignal: Int,
    speakingId: String?,
    runtime: ChatRuntime,
    clipboard: ClipboardManager,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
    readAloud: ReadAloudPlayer,
    onLongPress: (String) -> Unit,
    onOpenSources: (String, Int?) -> Unit,
    loadImageBytes: suspend (Attachment) -> ByteArray?,
    onOpenImage: (Attachment) -> Unit,
) {
    val context = LocalContext.current
    ChatMessageList(
        sessionId = sessionId,
        rows = session.visibleMessages.filter { it is Message.User || it is Message.Assistant },
        versions = remember(session) { session.versionGroups() },
        busy = streaming,
        userTouchSignal = userTouchSignal,
        speakingId = speakingId,
        onLongPress = onLongPress,
        onOpenSources = onOpenSources,
        loadImageBytes = loadImageBytes,
        onOpenImage = onOpenImage,
        onCopy = { text ->
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbar.showSnackbar(context.getString(R.string.copied)) }
        },
        onSpeak = { message ->
            val text = replyPlainText(message)
            if (text.isNotEmpty()) {
                readAloud.toggle(message.id) { runtime.synthesizeSpeech(text) }
            }
        },
        onRegenerate = { messageId ->
            readAloud.stop()
            runtime.store.value?.regenerateReply(sessionId, messageId)
        },
        onContinue = { messageId ->
            readAloud.stop()
            runtime.store.value?.continueReply(sessionId, messageId)
        },
        onSelectVersion = { messageId ->
            runtime.store.value?.selectMessageVersion(sessionId, messageId)
        },
    )
}

@Composable
private fun EmptyChat() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.android_empty_chat_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                text = stringResource(R.string.android_empty_chat_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CenteredHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SessionPlaceholder(loadError: Boolean, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loadError) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.android_session_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Text(stringResource(R.string.android_loading_sessions), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SaveErrorBanner(onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.android_session_save_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/**
 * 输入卡：文字 + 待发附件 + 两个开关 + 添加附件（一个 +）+ 发送/停止，全部用原生控件平铺。
 *
 * 右侧只有「+」和发送/停止：拍照/相册/文件都收进 + 里的同一张来源表（稿子要求），
 * 语音不再占独立按钮——输入为空时整块输入框盖一层手势层，**按住说话**（placeholder 里
 * 也写着），点一下则是正常聚焦输入。
 *
 * 附件没传完时发送键是灰的，与 `Draft.prepare()` 同一判据；语音输入（40/41）的**手势**
 * 必须挂在输入卡这里而不是挂到 40/41 屏上：屏一换就换组合，按下中的手势会被销毁，松手收不到。
 */
@Composable
private fun ChatInputBar(
    text: String,
    draft: Draft,
    enabled: Boolean,
    canSend: Boolean,
    streaming: Boolean,
    thinking: Boolean,
    search: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** 来源浮层是否展开：展开时「+」换成「×」。 */
    attachOpen: Boolean,
    onToggleAttach: () -> Unit,
    onPickSource: (AttachmentSource) -> Unit,
    onRetryAttachment: (String) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onToggleThinking: () -> Unit,
    onToggleSearch: () -> Unit,
    voiceEnabled: Boolean,
    onVoiceStart: () -> Unit,
    onVoiceSlideCancel: () -> Unit,
    onVoiceSlideBack: () -> Unit,
    onVoiceRelease: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        val focusRequester = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val inputShape = MaterialTheme.shapes.extraSmall
        Box(modifier = Modifier.fillMaxWidth()) {
            // 输入框 = 一个带边框的容器：待发附件在**边框内部、文字上方**（形态与消息气泡里的附件
            // 一致，右上角多一个 × 取消），下面是文本输入。换掉 OutlinedTextField 是因为 M3 的
            // 装饰槽不支持「文字上方塞一排附件」；边框/圆角/字号仍取 Material3 的默认值。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(inputShape)
                    .border(width = 1.dp, color = MaterialTheme.colorScheme.outline, shape = inputShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (draft.attachments.isNotEmpty()) {
                    DraftAttachmentPreviews(
                        attachments = draft.attachments,
                        onRetry = onRetryAttachment,
                        onRemove = onRemoveAttachment,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 6,
                    decorationBox = { innerTextField ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.android_input_placeholder),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
            }
            // 输入为空时盖一层透明手势层：点一下聚焦、按住说话。有文字时让位给输入框本身
            // （长按是系统选词），所以这一层只在「空输入且没有待发附件」时存在。
            if (voiceEnabled && text.isEmpty() && draft.attachments.isEmpty()) {
                HoldToTalkGestureLayer(
                    modifier = Modifier.matchParentSize(),
                    onTap = {
                        focusRequester.requestFocus()
                        keyboard?.show()
                    },
                    onStart = onVoiceStart,
                    onSlideCancel = onVoiceSlideCancel,
                    onSlideBack = onVoiceSlideBack,
                    onRelease = onVoiceRelease,
                )
            }
        }
        // 开关与动作分两行：五个控件挤一行在 390dp 上会溢出（深度思考/智能搜索是中文字）。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onToggleThinking, enabled = enabled) {
                Text(
                    tr(
                        R.string.android_toggle_format,
                        "label" to stringResource(R.string.thinking_switch),
                        "state" to stringResource(if (thinking) R.string.android_on else R.string.android_off),
                    ),
                )
            }
            TextButton(onClick = onToggleSearch, enabled = enabled) {
                Text(
                    tr(
                        R.string.android_toggle_format,
                        "label" to stringResource(R.string.search),
                        "state" to stringResource(if (search) R.string.android_on else R.string.android_off),
                    ),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f))
            // 一个 + 代替原来的「语音 + 上传附件」两个按钮：点开就是下面那三块来源瓷砖，
            // 展开期间它变成「×」，再点一下收起。
            // 和发送按钮同高：图标撑到 40dp（Button 的默认高度），而不是 IconButton 默认的 24dp，
            // 否则并排看会明显小一圈。
            IconButton(onClick = onToggleAttach, enabled = enabled) {
                Icon(
                    painter = painterResource(
                        if (attachOpen) R.drawable.ic_close_circle else R.drawable.ic_add_circle,
                    ),
                    contentDescription = if (attachOpen) {
                        stringResource(R.string.android_cd_close_attachment_sources)
                    } else {
                        stringResource(R.string.android_cd_add_attachment)
                    },
                    // 图标 44dp 时，Lucide 圆环外径 = 44×22/24 ≈ 40dp，正好等于发送按钮的高度。
                    modifier = Modifier.size(44.dp),
                    // 「+」/「×」是入口提示，不该和正文抢视觉重量：正文色压到 90%（与稿子的 0.9 一致）。
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                )
            }
            if (streaming) {
                TextButton(onClick = onStop) { Text(stringResource(R.string.android_stop)) }
            } else {
                Button(onClick = onSend, enabled = canSend) { Text(stringResource(R.string.send)) }
            }
        }
        if (attachOpen) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AttachmentSourceTile(stringResource(R.string.android_source_camera), Modifier.weight(1f)) {
                    onPickSource(AttachmentSource.CAMERA)
                }
                AttachmentSourceTile(stringResource(R.string.android_source_gallery), Modifier.weight(1f)) {
                    onPickSource(AttachmentSource.GALLERY)
                }
                AttachmentSourceTile(stringResource(R.string.android_source_files), Modifier.weight(1f)) {
                    onPickSource(AttachmentSource.FILES)
                }
            }
        }
        Text(
            text = stringResource(R.string.android_ai_footer),
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 上滑多远进入取消区（与「滑回多远恢复」分开，避免在边界上反复抖动）。 */
private val VOICE_CANCEL_DP = 64.dp
private val VOICE_RESUME_DP = 32.dp

/**
 * 输入框空态上的一层手势：点一下 = 聚焦输入，按住超过系统长按阈值 = 开始说话。
 *
 * 为什么不挂在 TextField 自己身上：TextField 的按下/长按被它自己的选区逻辑消费，
 * 外面再挂一个 detectTapGestures 收不到长按（而且有文字时长按必须是选词）。
 * 所以只在「空输入」时盖一层透明层，把这一层的两种手势分开处理。
 *
 * 手势自己收：按住够时长 → 开始录音；上滑超过阈值 → 进取消区；滑回 32dp 以内 → 恢复；
 * 松手 → 按当前是否在取消区交给调用方。阈值换算成像素后在组合期算一次。
 */
@Composable
private fun HoldToTalkGestureLayer(
    modifier: Modifier,
    onTap: () -> Unit,
    onStart: () -> Unit,
    onSlideCancel: () -> Unit,
    onSlideBack: () -> Unit,
    onRelease: (Boolean) -> Unit,
) {
    // 手势块会跨重组一直活着，回调必须读最新值，否则闭包会一直引用第一次组合的 lambda。
    val latestTap by rememberUpdatedState(onTap)
    val latestStart by rememberUpdatedState(onStart)
    val latestCancel by rememberUpdatedState(onSlideCancel)
    val latestBack by rememberUpdatedState(onSlideBack)
    val latestRelease by rememberUpdatedState(onRelease)
    val density = LocalDensity.current
    val cancelPx = with(density) { VOICE_CANCEL_DP.toPx() }
    val resumePx = with(density) { VOICE_RESUME_DP.toPx() }

    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                val slop = viewConfiguration.touchSlop * 2
                var started = false
                var cancelled = false
                // 还没开始录音就滑走（想滚页面/误触）不算点按，避免把「划走」当成「点一下输入框」。
                var aborted = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        break
                    }
                    val delta = change.position - down.position
                    // 相对按下点的纵向位移：负数是往上滑。
                    val dy = delta.y
                    if (!started) {
                        // 用平方比较，省一次开方：滑动距离超过触摸阈值就算「不是长按」。
                        if (delta.x * delta.x + delta.y * delta.y > slop * slop) {
                            aborted = true
                        }
                        if (!aborted && change.uptimeMillis - down.uptimeMillis >= longPressMs) {
                            started = true
                            latestStart()
                        }
                    }
                    if (started) {
                        if (!cancelled && dy < -cancelPx) {
                            cancelled = true
                            latestCancel()
                        } else if (cancelled && dy > -resumePx) {
                            cancelled = false
                            latestBack()
                        }
                        // 录音中吃掉事件：底下的 TextField 不该同时开始别的手势。
                        change.consume()
                    }
                }
                if (started) {
                    latestRelease(cancelled)
                } else if (!aborted) {
                    latestTap()
                }
            }
        },
    )
}

/**
 * 40/41 的整屏浮层：录音中（松开发送 / 上滑取消）与取消区（松开取消）两种文案。
 *
 * 只做「看得出现在是什么状态」：渐变、波形刻度、白色/红色提示语都是 3a-2 的视觉。
 */
@Composable
private fun VoiceHoldOverlay(cancelling: Boolean, seconds: Int) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 28.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (cancelling) {
                    stringResource(R.string.android_release_to_cancel)
                } else {
                    stringResource(R.string.android_release_to_send)
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (cancelling) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(tr(R.string.voice_input_timer, "seconds" to seconds), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (cancelling) {
                    stringResource(R.string.android_slide_back_to_continue)
                } else {
                    stringResource(R.string.android_slide_up_to_cancel)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 附件来源的一块瓷砖。3a-1 用 Material3 的默认按钮形态；3a-2 按稿子换成图标在上、
 * 文字在下的浅灰圆角方块（`chat-main-attach`）。
 */
@Composable
private fun AttachmentSourceTile(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = modifier) {
        Text(text = label)
    }
}
