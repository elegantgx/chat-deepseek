package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.speech.ReadAloudPlayer
import com.elegantgx.deepseek.data.state.Draft

/**
 * 11（新对话）与 37（有消息）的聊天正文。
 *
 * **3a-1 的原生 UI**：功能与交互都接真 [ChatRuntime]，但界面只用 Material3 默认组件，
 * 不模仿设计稿的布局/配色/图标——视觉统一留到 3a-2。每个按钮都对应一个已实现的动作
 * （状态层方法或朗读播放器），按钮平铺是这一阶段可以接受的。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    runtime: ChatRuntime,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    /** 第一条消息真的发出去之后：让状态机把 11 换成 37。 */
    onMessageSent: () -> Unit,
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

    // 朗读器跟页面同生共死：离开聊天页就停声、放掉 AudioTrack。
    val readAloud = remember { ReadAloudPlayer(scope) }
    val speakingId by readAloud.playingMessageId.collectAsStateWithLifecycle()
    DisposableEffect(readAloud) {
        onDispose { readAloud.release() }
    }
    LaunchedEffect(readAloud) {
        readAloud.errors.collect { snackbar.showSnackbar(it) }
    }
    // 切会话/换服务器后，上一条的朗读继续念是不对的。
    LaunchedEffect(activeId) { readAloud.stop() }

    val pickAttachments = rememberAttachmentPicker(
        onPicked = { files ->
            val error = store?.addDraftFiles(activeId, files)
            if (error != null) {
                scope.launch { snackbar.showSnackbar(error.message) }
            }
        },
        onError = { message -> scope.launch { snackbar.showSnackbar(message) } },
    )

    val title = activeId
        ?.let { id -> chat.sessions.firstOrNull { it.id == id }?.title }
        ?.takeIf { it.isNotBlank() }
        ?: session?.title?.takeIf { it.isNotBlank() }
        ?: "新对话"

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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = onOpenDrawer) { Text("菜单") }
                },
                actions = {
                    TextButton(
                        onClick = {
                            readAloud.stop()
                            onNewChat()
                        },
                    ) { Text("新对话") }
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
                        onMessageSent()
                    }
                },
                onStop = {
                    readAloud.stop()
                    activeId?.let { store?.stopReply(it) }
                },
                onAttach = pickAttachments,
                onRetryAttachment = { id -> store?.retryDraftAttachment(activeId, id) },
                onRemoveAttachment = { id -> store?.removeDraftAttachment(activeId, id) },
                onToggleThinking = {
                    scope.launch {
                        try {
                            runtime.updatePreferences { it.withThinking(!info.preferences.thinking) }
                        } catch (e: Exception) {
                            snackbar.showSnackbar("开关保存失败，请检查网络后重试")
                        }
                    }
                },
                onToggleSearch = {
                    scope.launch {
                        try {
                            runtime.updatePreferences { it.withSearch(!info.preferences.search) }
                        } catch (e: Exception) {
                            snackbar.showSnackbar("开关保存失败，请检查网络后重试")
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
                    text = "正在替换历史，期间不能发送。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when {
                    store == null -> CenteredHint("正在连接…")
                    activeId == null -> EmptyChat()
                    session == null -> SessionPlaceholder(
                        loadError = activeId in chat.sessionLoadErrors,
                        onRetry = { activeId?.let { store?.ensureSessionLoaded(it) } },
                    )
                    else -> MessageListContent(
                        sessionId = activeId,
                        session = session,
                        streaming = streaming,
                        speakingId = speakingId,
                        runtime = runtime,
                        clipboard = clipboard,
                        snackbar = snackbar,
                        scope = scope,
                        readAloud = readAloud,
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageListContent(
    sessionId: String,
    session: ChatSession,
    streaming: Boolean,
    speakingId: String?,
    runtime: ChatRuntime,
    clipboard: ClipboardManager,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
    readAloud: ReadAloudPlayer,
) {
    ChatMessageList(
        sessionId = sessionId,
        rows = session.visibleMessages.filter { it is Message.User || it is Message.Assistant },
        versions = remember(session) { session.versionGroups() },
        busy = streaming,
        speakingId = speakingId,
        onCopy = { text ->
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbar.showSnackbar("已复制") }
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
            Text("嗨！今天想聊些什么？", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "发送第一条消息开始新对话。",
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
                    text = "会话读取失败。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry) { Text("重试") }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Text("正在读取会话…", style = MaterialTheme.typography.bodySmall)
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
            text = "会话保存失败，改动可能没有落盘。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

/**
 * 输入卡：文字 + 待发附件 + 开关 + 附件 + 发送/停止，全部用原生控件平铺。
 *
 * 附件没传完时发送键是灰的，与 `Draft.prepare()` 同一判据；语音输入（40/41）还没做，
 * 所以这里不放麦克风。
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
    onAttach: () -> Unit,
    onRetryAttachment: (String) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onToggleThinking: () -> Unit,
    onToggleSearch: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        if (draft.attachments.isNotEmpty()) {
            DraftAttachmentList(
                attachments = draft.attachments,
                onRetry = onRetryAttachment,
                onRemove = onRemoveAttachment,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("发消息…") },
            maxLines = 6,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onToggleThinking, enabled = enabled) {
                Text("深度思考：" + if (thinking) "开" else "关")
            }
            TextButton(onClick = onToggleSearch, enabled = enabled) {
                Text("智能搜索：" + if (search) "开" else "关")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onAttach, enabled = enabled) { Text("附件") }
            if (streaming) {
                TextButton(onClick = onStop) { Text("停止") }
            } else {
                Button(onClick = onSend, enabled = canSend) { Text("发送") }
            }
        }
        Text(
            text = "回答由 AI 生成，仅供参考",
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
