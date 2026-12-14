package com.elegantgx.deepseek.ui.screens.chat

import android.Manifest
import android.graphics.BlurMaskFilter
import android.graphics.RectF
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.pricing.StoredUsageCost
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.speech.AndroidAudioFocus
import com.elegantgx.deepseek.data.speech.ReadAloudPlayer
import com.elegantgx.deepseek.data.speech.VoiceRecorder
import com.elegantgx.deepseek.data.speech.pcm16WavOrNull
import com.elegantgx.deepseek.data.state.Draft
import com.elegantgx.deepseek.render.CitationSource
import com.elegantgx.deepseek.render.ReplyMarkdown
import com.elegantgx.deepseek.render.sourcesFor
import com.elegantgx.deepseek.ui.LocalDarkTheme
import com.elegantgx.deepseek.ui.components.DsAddButton
import com.elegantgx.deepseek.ui.components.DsAttachmentTile
import com.elegantgx.deepseek.ui.components.DsChipToggle
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsIconButton
import com.elegantgx.deepseek.ui.components.DsSendButton
import com.elegantgx.deepseek.ui.components.DsSmallOutlineButton
import com.elegantgx.deepseek.ui.components.DsSpinner
import com.elegantgx.deepseek.ui.components.DsSheet
import com.elegantgx.deepseek.ui.components.DsSheetHeader
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.components.DsTopBar
import com.elegantgx.deepseek.ui.components.SiteIcon
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.screens.isSessionExpired
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsGradients
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 11（新对话）与 37（有消息）的聊天正文，加 38 长按菜单、39 选中态、42 来源卡、
 * 40/41 按住说话浮层——后两者必须与 37 共用同一个 Composable，否则按住中的手势会随换屏被销毁。
 * 43 是独立整页（`BrowseScreen`）。
 */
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
    // 编辑提问的界面状态：记住被编辑的用户消息 id。键是 activeId，换会话自动清空；
    // 取消/发送成功/新对话/导入历史再显式清一次。
    var editTarget by remember(activeId) { mutableStateOf<String?>(null) }
    // 38 浮卡的锚点：长按时的窗口坐标。菜单只在 ChatMenu 路由下画，锚点跟着消息行与手指走。
    var menuAnchor by remember { mutableStateOf(Offset.Zero) }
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
    // 本轮消耗抽屉：同属界面上的浮层，不进路由表；换会话自动关闭。
    var costMessageId by remember(activeId) { mutableStateOf<String?>(null) }
    // 原件读取器只依赖 runtime；remember 住，避免每次重组都把新 lambda 传进消息列表。
    val loadImageBytes: suspend (Attachment) -> ByteArray? = remember(runtime) {
        { attachment -> runtime.attachmentBytes(attachment) }
    }
    // 切会话/换服务器后，上一条的朗读继续念是不对的；挂着的大图也一并关掉。
    LaunchedEffect(activeId) {
        readAloud.stop()
        imagePreview = null
    }
    // 导入历史会整库替换，编辑目标可能已经不存在了。
    LaunchedEffect(chat.importingHistory) {
        if (chat.importingHistory) {
            editTarget = null
        }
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

    /**
     * 进入编辑：正文填回草稿；先清掉草稿里已有的待发附件——`editMessage` 只沿用原消息的附件，
     * 不清掉的话这些附件会在发送时被静默丢弃。
     */
    fun startEdit(message: Message.User, sessionId: String) {
        val current = runtime.store.value ?: return
        current.getDraft(sessionId).attachments.forEach { current.removeDraftAttachment(sessionId, it.id) }
        current.setDraftText(sessionId, message.content)
        editTarget = message.id
        if (attachmentsOpen) {
            picker.toggle()
        }
    }

    /** 取消编辑：清目标，并把编辑时填进草稿的文字/附件清掉，回到普通输入。 */
    fun cancelEdit() {
        val id = activeId ?: return
        editTarget = null
        val current = runtime.store.value ?: return
        current.getDraft(id).attachments.forEach { current.removeDraftAttachment(id, it.id) }
        current.setDraftText(id, "")
    }

    // 11（还没有当前会话）的顶栏中间是空的——稿件 11 汉堡与静音之间没有标题；
    // 「新对话」只是 37 里标题为空的会话兜底，不能用来填空态顶栏。
    val title = if (activeId == null) {
        ""
    } else {
        session?.title?.takeIf { it.isNotBlank() }
            ?: chat.sessions.firstOrNull { it.id == activeId }?.title?.takeIf { it.isNotBlank() }
            ?: tr(R.string.untitled_chat)
    }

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
     * 结束一次按住说话（[cancelled] = 在取消区松手）。松手与 120 秒上限共用这一个出口：
     * 先把路由退回 37，识别结果再追加到草稿末尾。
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

    // 浮层的目标消息：会话缓存里可能刚好没有（被淘汰/还没读回来），这时候浮层给一句话而不是空着。
    val overlayMessage = when (val route = ui.route) {
        is Route.ChatMenu -> route.messageId
        is Route.ChatSelect -> route.messageId
        is Route.SourceCard -> route.messageId
        else -> null
    }?.let { id ->
        session?.visibleMessages?.firstOrNull { it.id == id }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    userTouchSignal++
                }
            },
        containerColor = dsColors.bg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            DsTopBar(
                title = title,
                modifier = Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top),
                ),
                onMenu = { onEvent(UiEvent.OpenDrawer) },
                menuContentDescription = stringResource(R.string.android_menu),
                actions = {
                    // 静音/自动朗诵：切开关本身不改当前这条；从「开」切到「静音」时立即停声。
                    DsIconButton(
                        onClick = {
                            val next = !autoRead
                            autoRead = next
                            autoReadPrefs.enabled = next
                            if (!next) {
                                readAloud.stop()
                            }
                        },
                        icon = if (autoRead) R.drawable.ds_volume_2 else R.drawable.ds_mute,
                        contentDescription = stringResource(
                            if (autoRead) R.string.android_mute else R.string.android_auto_read,
                        ),
                        iconSize = 24.dp,
                    )
                    DsIconButton(
                        onClick = {
                            readAloud.stop()
                            editTarget = null
                            store?.newChat()
                            onEvent(UiEvent.NewChat)
                        },
                        icon = R.drawable.ds_newchat,
                        contentDescription = stringResource(R.string.new_chat),
                        iconSize = 22.dp,
                    )
                },
            )
        },
        bottomBar = {
            val holding = ui.route is Route.ChatHold || ui.route is Route.ChatHoldCancel
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .alpha(if (holding) 0f else 1f),
            ) {
            ChatInputBar(
                text = draft.text,
                draft = draft,
                enabled = store != null && !chat.importingHistory,
                canSend = canSend,
                streaming = streaming,
                editing = editTarget != null,
                onCancelEdit = { cancelEdit() },
                thinking = info.preferences.thinking,
                search = info.preferences.search,
                onTextChange = { store?.setDraftText(activeId, it) },
                onSend = {
                    readAloud.stop()
                    val id = activeId
                    val target = editTarget
                    val current = runtime.store.value
                    if (id != null && target != null) {
                        // 编辑态：新建分支替换这条提问，成功后回到普通输入。
                        if (current?.editMessage(id, target, draft.text) == true) {
                            editTarget = null
                            current.setDraftText(id, "")
                            onEvent(UiEvent.MessageSent)
                        }
                    } else if (store?.sendMessage(activeId) == true) {
                        onEvent(UiEvent.MessageSent)
                    }
                },
                onStop = {
                    readAloud.stop()
                    activeId?.let { store?.stopReply(it) }
                },
                // 编辑态不带草稿附件：`editMessage` 只沿用原消息附件，附件入口先收起。
                attachOpen = attachmentsOpen && editTarget == null,
                onToggleAttach = { if (editTarget == null) picker.toggle() },
                onPickSource = picker.pick,
                onRetryAttachment = { id -> store?.retryDraftAttachment(activeId, id) },
                onRemoveAttachment = { id -> store?.removeDraftAttachment(activeId, id) },
                voiceEnabled = store != null && !chat.importingHistory,
                // 稿子的 AI 提示只在已经有一轮对话后出现；空态 11 不显示。
                showAiFooter = session?.visibleMessages?.isNotEmpty() == true,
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
            }
        },
    ) { inset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(dsColors.bg)
                .padding(inset),
        ) {
            if (activeId != null && activeId in chat.sessionSaveErrors) {
                SaveErrorBanner(onRetry = { store?.retrySaveSessions() })
            }
            if (chat.importingHistory) {
                DsText(
                    text = stringResource(R.string.android_importing_history_note),
                    style = DsType.caption,
                    color = dsColors.danger,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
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
                        onLongPress = { id, position ->
                            menuAnchor = position
                            onEvent(UiEvent.LongPressMessage(id))
                        },
                        onOpenSources = { id, index ->
                            onEvent(UiEvent.OpenSourceCard(id, index))
                        },
                        onRetryUpload = { id ->
                            readAloud.stop()
                            activeId?.let { store?.retryUpload(it, id) }
                        },
                        onOpenCost = { id -> costMessageId = id },
                        loadImageBytes = loadImageBytes,
                        onOpenImage = { attachment -> imagePreview = attachment },
                    )
                }
            }
        }
    }

    // ---------- 38 长按菜单 ----------
    if (ui.route is Route.ChatMenu) {
        MessageMenuCard(
            message = overlayMessage,
            anchor = menuAnchor,
            onAction = { action ->
                val target = overlayMessage
                val sessionId = activeId
                if (target == null || sessionId == null) {
                    onEvent(UiEvent.Back)
                } else {
                    when (action) {
                        MessageAction.SELECT_TEXT -> onEvent(UiEvent.SelectText(target.id))
                        MessageAction.EDIT -> {
                            val user = target as? Message.User
                            val id = activeId
                            if (user != null && id != null) {
                                startEdit(user, id)
                            }
                            onEvent(UiEvent.Back)
                        }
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

    // ---------- 本轮消耗 ----------
    // 只读消息里存下的费用，展示时不按当前价目补算；会话累计另走 session.messages（含全部版本）。
    val costMessage = if (session != null && costMessageId != null) {
        session.visibleMessages.firstOrNull { it.id == costMessageId } as? Message.Assistant
    } else {
        null
    }
    val cost = remember(costMessage) { costMessage?.cost }
    val sessionTotal = remember(session, cost) {
        if (cost != null) session?.let(StoredUsageCost::sessionTotal) else null
    }
    // 被点的消息没了费用（删除/不能解析）就把抽屉收掉，别让它停在一条过期的金额上。
    LaunchedEffect(costMessageId, cost) {
        if (costMessageId != null && cost == null) {
            costMessageId = null
        }
    }
    if (cost != null) {
        UsageCostSheet(
            cost = cost,
            sessionTotal = sessionTotal,
            onDismiss = { costMessageId = null },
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
        VoiceHoldOverlay(cancelling = ui.route is Route.ChatHoldCancel)
    }

    // 已经松手、正在等 ASR：路由已退回 37，用一个不可关闭的对话框说明「在处理」。
    if (voicePhase == VoicePhase.TRANSCRIBING) {
        Dialog(onDismissRequest = {}) {
            Column(
                modifier = Modifier
                    .width(DsDimens.modalWidth)
                    .clip(DsShapes.modal)
                    .background(dsColors.card)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                DsText(
                    text = stringResource(R.string.android_transcribing_title),
                    style = DsType.pageTitle,
                    color = dsColors.text,
                    textAlign = TextAlign.Center,
                )
                DsText(
                    text = stringResource(R.string.android_transcribing_body),
                    modifier = Modifier.padding(top = 8.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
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
 * 38 长按菜单：在**手指位置**弹出（与 12 会话菜单一致），超出屏幕就往回收：
 * 优先放手指右下方，右侧放不下贴右、下方放不下翻到手指上方。无遮罩，点空白或返回关闭。
 * 四行动作由数据层决定，不摆没反应的项。
 */
@Composable
private fun MessageMenuCard(
    message: Message?,
    /** 长按时的窗口坐标（px），由 [MessageList][com.elegantgx.deepseek.ui.screens.chat.ChatMessageList] 的行位置 + 行内偏移算出。 */
    anchor: Offset,
    onAction: (MessageAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val actions = message?.let(::messageActions).orEmpty()
    val placeholder = message == null || actions.isEmpty()
    // 浮卡高度可以算出来：每行 52、行间 1dp 细线；占位卡按一行文字 + 16dp 上下留白估。
    val cardHeight = if (placeholder) {
        54.dp
    } else {
        DsDimens.menuItem * actions.size.toFloat() + 1.dp * (actions.size - 1).toFloat()
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // 单独的透明层负责「点外面关闭」；不能挂在父 Box 上，否则卡片里的点击也会被它收走。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { onDismiss() }
                },
        )
        val density = LocalDensity.current
        val position = menuCardPosition(
            anchorX = anchor.x,
            anchorY = anchor.y,
            cardWidth = with(density) { DsDimens.menuWidth.roundToPx() },
            cardHeight = with(density) { cardHeight.roundToPx() },
            viewportWidth = constraints.maxWidth,
            viewportHeight = constraints.maxHeight,
            marginPx = with(density) { 16.dp.roundToPx() },
            gapPx = with(density) { 10.dp.roundToPx() },
        )
        Column(
            modifier = Modifier
                .offset { position }
                .width(DsDimens.menuWidth)
                .shadow(8.dp, DsShapes.menu)
                .clip(DsShapes.menu)
                .background(dsColors.card),
        ) {
            if (message == null) {
                DsText(
                    text = stringResource(R.string.android_message_not_loaded),
                    modifier = Modifier.padding(16.dp),
                    style = DsType.menu,
                    color = dsColors.text,
                )
            } else {
                if (actions.isEmpty()) {
                    DsText(
                        text = stringResource(R.string.android_no_message_actions),
                        modifier = Modifier.padding(16.dp),
                        style = DsType.menu,
                        color = dsColors.text3,
                    )
                }
                actions.forEachIndexed { index, action ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DsDimens.menuItem)
                            .clickable { onAction(action) }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DsIcon(
                            icon = when (action) {
                                MessageAction.COPY -> R.drawable.ds_menu_copy
                                MessageAction.SELECT_TEXT -> R.drawable.ds_menu_select
                                MessageAction.EDIT -> R.drawable.ds_edit
                                MessageAction.REGENERATE -> R.drawable.ds_menu_regen
                                MessageAction.SPEAK -> R.drawable.ds_menu_speak
                            },
                            contentDescription = null,
                            size = 20.dp,
                            tint = dsColors.text,
                        )
                        DsText(
                            text = action.label().text(),
                            style = DsType.menu,
                            color = dsColors.text,
                            maxLines = 1,
                        )
                    }
                    if (index != actions.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(dsColors.borderSoft),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 39 文本选中：与稿件一致，从底部升起抽屉（占屏约 64%），标题居中 + 右上 ✕；
 * 抽屉里是这条回复的**纯文本**，可滚动、可整段选中复制（系统选区手柄 + 系统浮条）。
 */
@Composable
private fun SelectTextSheet(text: String?, onDismiss: () -> Unit) {
    DsSheet(
        onDismiss = onDismiss,
        height = DsDimens.selectSheetHeight,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            DsSheetHeader(
                title = stringResource(R.string.android_select_text),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.close),
            )
            if (text.isNullOrBlank()) {
                DsText(
                    text = stringResource(R.string.android_message_not_loaded),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            } else {
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    ) {
                        DsText(
                            text = text,
                            style = DsType.select,
                            color = dsColors.text,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 42 来源卡（底部抽屉）：站点/日期/标题/摘要，序号与正文角标一致。高度按内容走，
 * 只有一条就只占一条；列表长了才封顶到 [DsDimens.sourceSheetHeight] 并滚动。
 */
@Composable
private fun SourceCardSheet(
    sources: List<CitationSource>,
    onOpen: (CitationSource) -> Unit,
    onDismiss: () -> Unit,
) {
    DsSheet(onDismiss = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsSheetHeader(
                title = stringResource(R.string.search_result),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.close),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = DsDimens.sourceSheetHeight - DsDimens.sheetHead)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (sources.isEmpty()) {
                    DsText(
                        text = stringResource(R.string.android_no_sources),
                        style = DsType.caption,
                        color = dsColors.text3,
                    )
                }
                sources.forEach { source ->
                    SourceItem(source = source, onOpen = { onOpen(source) })
                }
            }
        }
    }
}

/** 42 的一条来源：meta 行（站点/日期/序号）+ 两行标题 + 两行摘要。 */
@Composable
private fun SourceItem(source: CitationSource, onOpen: () -> Unit) {
    val (logoColor, logoText) = sourceBrand(source.siteName)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            SiteIcon(
                url = source.siteIcon,
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(5.dp)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(logoColor),
                    contentAlignment = Alignment.Center,
                ) {
                    DsText(
                        text = logoText,
                        style = DsType.cite.copy(fontSize = 10.sp, lineHeight = 10.sp),
                        color = Color.White,
                    )
                }
            }
            DsText(
                text = source.siteName.ifBlank { source.url },
                style = DsType.sourceName,
                color = dsColors.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(10.dp)
                    .background(dsColors.border),
            )
            sourceDateLabel(source.publishedAt)?.let { date ->
                DsText(text = date, style = DsType.sourceDate, color = dsColors.text3)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .height(20.dp)
                    .widthIn(min = 20.dp)
                    .clip(DsShapes.pill)
                    .background(dsColors.fill2)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                DsText(
                    text = "${source.index}",
                    style = DsType.badge,
                    color = dsColors.text3,
                    textAlign = TextAlign.Center,
                )
            }
        }
        DsText(
            text = source.title,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 7.dp)
                .clickable(onClick = onOpen),
            style = DsType.sourceTitle,
            color = dsColors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        source.snippet?.takeIf { it.isNotBlank() }?.let { snippet ->
            DsText(
                text = snippet,
                modifier = Modifier.padding(top = 4.dp),
                style = DsType.sourceSnippet,
                color = dsColors.text3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 稿子里的来源 logo：只给已知站点配品牌色与首字，未知站点退回品牌蓝 + 名称首字。 */
private fun sourceBrand(site: String): Pair<Color, String> {
    val name = site.trim()
    val known = when {
        name.contains("掘金") -> Color(0xFF1E80FF) to "J"
        name.contains("CSDN") -> Color(0xFFFC5531) to "C"
        name.contains("Android Developers") -> Color(0xFF34A853) to "A"
        name.contains("知乎") -> Color(0xFF1772F6) to "知"
        name.contains("少数派") -> Color(0xFFD71A1B) to "少"
        name.contains("36氪") -> Color(0xFF1E80FF) to "3"
        else -> Color(0xFF3964FE) to name.take(1).ifBlank { "?" }
    }
    return known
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
    onLongPress: (String, Offset) -> Unit,
    onOpenSources: (String, Int?) -> Unit,
    onRetryUpload: (String) -> Unit,
    onOpenCost: (String) -> Unit,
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
        onOpenCost = onOpenCost,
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
        onRetryUpload = onRetryUpload,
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
            modifier = Modifier.padding(bottom = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DsIcon(
                icon = R.drawable.ds_whale,
                contentDescription = null,
                size = 46.dp,
                tint = dsColors.brand,
            )
            DsText(
                text = stringResource(R.string.android_empty_chat_title),
                style = DsType.welcome,
                color = dsColors.text,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CenteredHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        DsText(text = text, style = DsType.caption, color = dsColors.text3)
    }
}

@Composable
private fun SessionPlaceholder(loadError: Boolean, onRetry: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (loadError) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DsText(
                    text = stringResource(R.string.android_session_load_failed),
                    style = DsType.caption,
                    color = dsColors.danger,
                )
                DsSmallOutlineButton(
                    text = stringResource(R.string.retry),
                    onClick = onRetry,
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DsSpinner(size = 20.dp, color = dsColors.brand)
                DsText(
                    text = stringResource(R.string.android_loading_sessions),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            }
        }
    }
}

@Composable
private fun SaveErrorBanner(onRetry: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DsText(
            text = stringResource(R.string.android_session_save_failed),
            modifier = Modifier.weight(1f),
            style = DsType.caption,
            color = dsColors.danger,
        )
        DsSmallOutlineButton(
            text = stringResource(R.string.retry),
            onClick = onRetry,
        )
    }
}

/**
 * 输入卡：文字 + 待发附件 + 两个开关 + 添加附件（+）+ 发送/停止，尺寸见 `.composer`。
 * 语音不占按钮——输入为空时整块输入框盖一层手势层，按住说话、点一下聚焦。
 * 手势必须挂在这里而不是 40/41 屏：屏一换就换组合，按下中的手势会被销毁。
 */
@Composable
private fun ChatInputBar(
    text: String,
    draft: Draft,
    /** 正在编辑一条提问：输入卡顶部显示「编辑消息 + 取消」，发送走 `editMessage`。 */
    editing: Boolean,
    onCancelEdit: () -> Unit,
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
    showAiFooter: Boolean,
    onVoiceStart: () -> Unit,
    onVoiceSlideCancel: () -> Unit,
    onVoiceSlideBack: () -> Unit,
    onVoiceRelease: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 6.dp),
    ) {
        val focusRequester = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val darkTheme = LocalDarkTheme.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    // 稿子 `.composer` 的 --shadow-composer 是很淡的三层投影（不透明度 1–3%），
                    // 深色下是 none。平台的 elevation 阴影偏「实」，3dp 已经比稿子重，改用
                    // 按 CSS 参数自绘的模糊层（见 [composerShadow]）。
                    if (darkTheme) Modifier else Modifier.composerShadow(),
                )
                .clip(DsShapes.composer)
                .background(dsColors.bg)
                .border(1.dp, dsColors.border, DsShapes.composer),
        ) {
            // 编辑提示行在输入卡内部顶部，不额外占位；浅色文字 + 品牌色「取消」，不抢输入区。
            if (editing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DsText(
                        text = stringResource(R.string.edit_message),
                        style = DsType.caption,
                        color = dsColors.text3,
                        modifier = Modifier.weight(1f),
                    )
                    DsText(
                        text = stringResource(R.string.cancel),
                        style = DsType.caption.copy(fontWeight = FontWeight.Medium),
                        color = dsColors.brand,
                        modifier = Modifier
                            .clip(DsShapes.pill)
                            .clickable(onClick = onCancelEdit)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (draft.attachments.isNotEmpty()) {
                DraftAttachmentPreviews(
                    attachments = draft.attachments,
                    onRetry = onRetryAttachment,
                    onRemove = onRemoveAttachment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 12.dp),
                )
            }
            // 输入为空且可语音时，这一块由下面的手势层接管（点一下聚焦 / 按住说话）；
            // 其余时候整块可点：点中文字以外的留白也要能进入输入态，而不是只有光标那一小块。
            val voiceOverlay = voiceEnabled && text.isEmpty() && draft.attachments.isEmpty()
            val textInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (voiceOverlay) {
                            Modifier
                        } else {
                            Modifier.clickable(
                                interactionSource = textInteraction,
                                indication = null,
                            ) {
                                focusRequester.requestFocus()
                                keyboard?.show()
                            }
                        },
                    ),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    enabled = enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .padding(start = 16.dp, end = 12.dp, top = 12.dp)
                        .heightIn(min = 30.dp),
                    textStyle = DsType.bubble.copy(color = dsColors.text),
                    cursorBrush = SolidColor(dsColors.brand),
                    maxLines = 6,
                    decorationBox = { innerTextField ->
                        Box {
                            if (text.isEmpty()) {
                                DsText(
                                    text = stringResource(R.string.android_input_placeholder),
                                    style = DsType.bubble,
                                    color = dsColors.caption,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                // 输入为空时盖一层透明手势层：点一下聚焦、按住说话。有文字时让位给输入框本身
                // （长按是系统选词），所以这一层只在「空输入且没有待发附件」时存在。
                if (voiceOverlay) {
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    // 开关先让位，右侧「+」和发送有固定尺寸，不会被字号偏大挤成竖条。
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(DsDimens.toggleGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DsChipToggle(
                        label = stringResource(R.string.thinking_switch),
                        icon = R.drawable.ds_think,
                        on = thinking,
                        enabled = enabled,
                        onClick = onToggleThinking,
                    )
                    DsChipToggle(
                        label = stringResource(R.string.search),
                        icon = R.drawable.ds_globe,
                        on = search,
                        enabled = enabled,
                        onClick = onToggleSearch,
                    )
                }
                DsAddButton(
                    open = attachOpen,
                    enabled = enabled,
                    contentDescription = stringResource(
                        if (attachOpen) {
                            R.string.android_cd_close_attachment_sources
                        } else {
                            R.string.android_cd_add_attachment
                        },
                    ),
                    onClick = onToggleAttach,
                )
                Spacer(Modifier.width(DsDimens.sendMargin))
                DsSendButton(
                    streaming = streaming,
                    enabled = if (streaming) enabled else canSend,
                    onSend = onSend,
                    onStop = onStop,
                    contentDescription = stringResource(
                        if (streaming) R.string.android_stop else R.string.send,
                    ),
                )
            }
        }
        if (attachOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DsAttachmentTile(
                    label = stringResource(R.string.android_source_camera),
                    icon = R.drawable.ds_camera,
                    modifier = Modifier.weight(1f),
                    onClick = { onPickSource(AttachmentSource.CAMERA) },
                )
                DsAttachmentTile(
                    label = stringResource(R.string.android_source_gallery),
                    icon = R.drawable.ds_image,
                    modifier = Modifier.weight(1f),
                    onClick = { onPickSource(AttachmentSource.GALLERY) },
                )
                DsAttachmentTile(
                    label = stringResource(R.string.android_source_files),
                    icon = R.drawable.ds_clip,
                    modifier = Modifier.weight(1f),
                    onClick = { onPickSource(AttachmentSource.FILES) },
                )
            }
        }
        // 始终预留这块高度：第一轮消息到达后提示语只是「出现」，不会把输入卡往上顶。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (showAiFooter) {
                DsText(
                    text = stringResource(R.string.android_ai_footer),
                    modifier = Modifier.padding(top = 6.dp),
                    style = DsType.micro,
                    // 比输入框弱一档：提示语不该和正文/输入框抢视觉重量。
                    color = dsColors.caption,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 上滑多远进入取消区（与「滑回多远恢复」分开，避免在边界上反复抖动）。 */
private val VOICE_CANCEL_DP = 64.dp
private val VOICE_RESUME_DP = 32.dp

/**
 * 输入框空态上的一层手势：点一下聚焦，按住超过长按阈值开始说话。不挂在 TextField 上是因为
 * 它的按下/长按被选区逻辑消费；只在空输入时盖透明层，上滑进取消区、滑回 32dp 恢复。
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
 * 40/41 的整屏浮层：录音中与取消区两套渐变/提示/波形，色标与稿子逐像素采样一致。
 *
 * 只负责「看得出现在是什么状态」；真实音量波形还没接（见产品文档 §12.3），
 * 这排刻度是稿子里的静态示意。
 */
@Composable
private fun VoiceHoldOverlay(cancelling: Boolean) {
    val dark = LocalDarkTheme.current
    val colors = dsColors
    val stops = when {
        cancelling && dark -> DsGradients.cancelDark
        cancelling -> DsGradients.cancelLight
        dark -> DsGradients.holdDark
        else -> DsGradients.holdLight
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colorStops = stops.toTypedArray())),
    ) {
        val height = maxHeight
        DsText(
            text = if (cancelling) {
                stringResource(R.string.android_release_to_cancel)
            } else {
                stringResource(R.string.android_release_to_send)
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = height * (587f / 844f))
                .fillMaxWidth(),
            style = DsType.body.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
            color = if (cancelling) colors.cancelHint else colors.holdHint,
            textAlign = TextAlign.Center,
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = height * (684f / 844f) - 14.dp)
                .height(28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(38) { index ->
                // 稿子的刻度是固定高度；用确定性的起伏，避免每次重组随机跳动。
                val bar = (6 + (index * 7) % 18).dp
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(bar)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(if (cancelling) colors.cancelWave else colors.holdWave),
                )
            }
        }
    }
}

/**
 * 输入卡投影（稿子 `--shadow-composer`）：平台 elevation 阴影比稿子重，按 CSS 三层极淡投影自绘，
 * BlurMaskFilter 的 radius 取 blur/2；深色主题稿子是 none，调用方不挂。
 */
private fun Modifier.composerShadow(): Modifier = drawBehind {
    // 与 DsShapes.composer 的 24dp 圆角一致。
    val radius = 24.dp.toPx()

    fun layer(offsetY: Float, blur: Float, color: Color) {
        val paint = android.graphics.Paint().apply {
            this.color = color.toArgb()
            isAntiAlias = true
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRoundRect(
                RectF(0f, offsetY, size.width, size.height + offsetY),
                radius,
                radius,
                paint,
            )
        }
    }

    layer(offsetY = 4.dp.toPx(), blur = 6.dp.toPx(), color = Color.Black.copy(alpha = 0.02f))
    layer(offsetY = 2.dp.toPx(), blur = 1.dp.toPx(), color = Color(0xFF4868B2).copy(alpha = 0.01f))
    layer(offsetY = 30.dp.toPx(), blur = 30.dp.toPx(), color = Color(0xFF4868B2).copy(alpha = 0.03f))
}
