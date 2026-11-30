package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.data.state.ChatStore
import com.elegantgx.deepseek.data.state.Draft

/**
 * 11（新对话）与 37（有消息）的聊天正文。
 *
 * **这是默认 UI，不是最终视觉**：3a-1 的判据是「状态层真的能被界面驱动」——
 * 消息列表读 `ChatState`，草稿、发送、流式、停止全部走真 [ChatStore]，
 * 这里没有一条假数据，也没有一个按下去不发生的按钮。
 *
 * 渲染管线（Markdown/代码高亮/数学/Mermaid）与自绘视觉是后续步骤：
 * 换的是这一层的呈现，事件与数据都不动。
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
    val activeId = chat.activeId
    val session = activeId?.let { chat.sessionCache[it] }
    val draft = chat.drafts[activeId] ?: Draft()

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
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    TextButton(onClick = onOpenDrawer) { Text("菜单") }
                },
                actions = {
                    TextButton(onClick = onNewChat) { Text("新对话") }
                },
            )
        },
        bottomBar = {
            ChatInputBar(
                text = draft.text,
                enabled = store != null && !chat.importingHistory,
                canSend = canSend,
                streaming = streaming,
                onTextChange = { store?.setDraftText(activeId, it) },
                onSend = {
                    if (store?.sendMessage(activeId) == true) {
                        onMessageSent()
                    }
                },
                onStop = { activeId?.let { store?.stopReply(it) } },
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
                    else -> ChatMessageList(
                        sessionId = activeId,
                        rows = session.visibleMessages.filter {
                            it is Message.User || it is Message.Assistant
                        },
                    )
                }
            }
        }
    }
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
 * 输入栏。流式中只有一个动作可做：停止——这时发送会被状态层挡掉，画成可点的假按钮是骗人。
 *
 * 底栏自己处理导航栏与输入法的 inset：targetSdk 35 在 Android 15 上强制 edge-to-edge，
 * Scaffold 的 `contentWindowInsets` 管不到 bottomBar。
 */
@Composable
private fun ChatInputBar(
    text: String,
    enabled: Boolean,
    canSend: Boolean,
    streaming: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            placeholder = { Text("发送消息…") },
            maxLines = 6,
        )
        if (streaming) {
            Button(onClick = onStop) { Text("停止") }
        } else {
            Button(onClick = onSend, enabled = canSend) { Text("发送") }
        }
    }
}
