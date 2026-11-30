package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.state.ChatState

/**
 * 12 会话抽屉的默认 UI：真的会话列表，点一条真的打开。
 *
 * 会话行右侧的「⋯」（改名/删除）与搜索框还没接，所以这里**不画**——自绘时一起补。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrawerScreen(
    ui: UiState,
    chat: ChatState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("会话") },
                navigationIcon = {
                    TextButton(onClick = { onEvent(UiEvent.CloseDrawer) }) { Text("关闭") }
                },
            )
        },
    ) { inset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inset)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                info.serverLabel.ifBlank { "未连接" } + " · " + info.username.ifBlank { "-" },
                style = MaterialTheme.typography.labelMedium,
            )
            // 稿子 12 里没有「新建对话」：新对话的入口在 37 顶栏（见 chat/ChatScreen.kt）。
            if (!chat.ready && !chat.initError) {
                Text("正在读取会话…", style = MaterialTheme.typography.bodySmall)
            }
            if (chat.initError) {
                Text(
                    "会话列表读取失败。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (chat.ready && chat.sessions.isEmpty()) {
                Text("还没有会话。", style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(chat.sessions, key = { it.id }) { session ->
                    val active = session.id == chat.activeId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onOpenSession(session.id)
                                onEvent(UiEvent.OpenSession)
                            }
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            session.title.ifBlank { "（无标题）" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (chat.streaming.contains(session.id)) "正在回复…" else "点开继续",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            HorizontalDivider()
            WideOutlinedButton("设置", ui) { onEvent(UiEvent.OpenSettings) }
        }
    }
}
