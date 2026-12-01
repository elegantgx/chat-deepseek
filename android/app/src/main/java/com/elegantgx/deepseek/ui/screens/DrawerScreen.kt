package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import kotlinx.coroutines.launch

/**
 * 12 会话抽屉的默认 UI：真的会话列表，点一条真的打开。
 *
 * 会话操作走「长按会话行 → 底部抽屉」：稿子 12 上只有会话行右侧的「⋯」，
 * 3a-1 不画逐行的图标按钮，用 M3 默认浮层表达；重命名 / 删除都接到真数据层的
 * `ChatStore.renameSession` / `removeSession`，不在界面里另存一份标题或列表。
 * 搜索框与底部「⋯」仍不进这一轮（没有可接的动作），所以这里不画。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrawerScreen(
    ui: UiState,
    chat: ChatState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // snackbar 在协程里弹，不在组合期，所以文案在这里先取成 String。
    val context = LocalContext.current
    // 三个浮层都只记会话 id，不存整条快照：列表在改名/删除后会刷新，
    // 存快照会拿到过期标题；id 对应的会话没了，浮层自然不再渲染。
    var actionId by remember { mutableStateOf<String?>(null) }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var deletingId by remember { mutableStateOf<String?>(null) }
    var deletePending by remember { mutableStateOf(false) }

    // 抽屉内横向滑动回聊天页（12 → 37）：和聊天页的右滑进抽屉互补。
    // 3a-1 从宽：向右滑（回到右边聊天页）与向左滑都接受，不做跟手动画；左缘不判定，
    // 免得和系统返回手势抢。阈值按 dp 走，不同密度手感一致。
    val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    Scaffold(
        modifier = Modifier.pointerInput(swipeThresholdPx) {
            var travelled = 0f
            detectHorizontalDragGestures(
                onDragStart = { travelled = 0f },
                onDragCancel = { travelled = 0f },
                onDragEnd = {
                    if (abs(travelled) >= swipeThresholdPx) {
                        onEvent(UiEvent.CloseDrawer)
                    }
                    travelled = 0f
                },
                onHorizontalDrag = { change, dragAmount ->
                    travelled += dragAmount
                    // 消费横向位移，避免同一次拖动被列表再解释一遍。
                    change.consume()
                },
            )
        },
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.android_sessions)) },
                navigationIcon = {
                    TextButton(onClick = { onEvent(UiEvent.CloseDrawer) }) { Text(stringResource(R.string.close)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inset)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                (info.serverLabel?.text() ?: tr(R.string.android_not_connected)) +
                    " · " +
                    info.username.ifBlank { "-" },
                style = MaterialTheme.typography.labelMedium,
            )
            // 稿子 12 里没有「新建对话」：新对话的入口在 37 顶栏（见 chat/ChatScreen.kt）。
            if (!chat.ready && !chat.initError) {
                Text(tr(R.string.android_loading_sessions), style = MaterialTheme.typography.bodySmall)
            }
            if (chat.initError) {
                Text(
                    tr(R.string.android_session_list_failed),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (chat.ready && chat.sessions.isEmpty()) {
                Text(tr(R.string.android_no_sessions), style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(chat.sessions, key = { it.id }) { session ->
                    val active = session.id == chat.activeId
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 点击与长按交给同一个手势检测器（与聊天页长按消息同一写法）：
                            // 再叠一个 clickable 的话，两个手势共用同一次按下、会互相消费事件，
                            // 结果不是点击不响应就是长按后又顺手开了会话。
                            .pointerInput(session.id) {
                                detectTapGestures(
                                    onTap = {
                                        onOpenSession(session.id)
                                        onEvent(UiEvent.OpenSession)
                                    },
                                    onLongPress = { actionId = session.id },
                                )
                            }
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            displaySessionTitle(session.title, untitled = stringResource(R.string.untitled_chat)),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (chat.streaming.contains(session.id)) tr(R.string.android_replying) else tr(R.string.android_tap_to_continue),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            HorizontalDivider()
            WideOutlinedButton(tr(R.string.android_settings), ui) { onEvent(UiEvent.OpenSettings) }
        }
    }

    // 目标会话在列表里查不到时（例如别处已删掉）浮层不渲染，不用额外清理状态。
    val actionSession = actionId?.let { id -> chat.sessions.firstOrNull { it.id == id } }
    if (actionSession != null) {
        SessionActionSheet(
            onRename = {
                renamingId = actionSession.id
                actionId = null
            },
            onDelete = {
                deletingId = actionSession.id
                actionId = null
            },
            onDismiss = { actionId = null },
        )
    }

    val renamingSession = renamingId?.let { id -> chat.sessions.firstOrNull { it.id == id } }
    if (renamingSession != null) {
        RenameSessionDialog(
            currentTitle = renamingSession.title,
            onSave = { title ->
                // 数据层同步改列表；失败只标记 sessionSaveErrors，由列表上方的横幅提示。
                runtime.store.value?.renameSession(renamingSession.id, title)
                renamingId = null
            },
            onDismiss = { renamingId = null },
        )
    }

    val deletingSession = deletingId?.let { id -> chat.sessions.firstOrNull { it.id == id } }
    if (deletingSession != null) {
        DeleteSessionDialog(
            deleting = deletePending,
            onConfirm = {
                val id = deletingSession.id
                // 当前会话被删后 activeId 会被置空；这里要在删除前记下「删的是不是当前会话」，
                // 成功后交给状态机回 11（抽屉随之关闭）。
                val wasActive = chat.activeId == id
                deletePending = true
                scope.launch {
                    val ok = runtime.store.value?.removeSession(id) == true
                    deletePending = false
                    if (ok) {
                        deletingId = null
                        if (wasActive) {
                            onEvent(UiEvent.NewChat)
                        }
                    } else {
                        // 失败时保留对话框（Web 同样不关），按钮恢复可点，用户可直接重试。
                        snackbar.showSnackbar(context.getString(R.string.session_delete_failed))
                    }
                }
            },
            onDismiss = { if (!deletePending) deletingId = null },
        )
    }
}
