package com.elegantgx.deepseek.ui.screens

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import com.elegantgx.deepseek.R
import android.content.Context
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.state.ChatState
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.components.rememberAvatarBitmap
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.launch

/**
 * 12 会话抽屉：310dp 覆盖式抽屉 + 32% 遮罩，盖在聊天页上。
 *
 * 视觉照 `chat-drawer`：会话行 50dp、当前行品牌淡底、底部 68dp 账户行。
 * 稿子顶部有搜索框，但搜索还没有接任何数据/动作——这一轮**不画假控件**，
 * 顶部改成「会话」分节；搜索接入后再补。正文与输入卡由下面的 [ChatScreen] 继续画着，
 * 抽屉只盖左侧 310dp，右侧透出真实聊天页。
 */
@Composable
fun DrawerScreen(
    chat: ChatState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var actionId by remember { mutableStateOf<String?>(null) }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var deletingId by remember { mutableStateOf<String?>(null) }
    var deletePending by remember { mutableStateOf(false) }
    // 账户行的头像跟服务端走：有真头像画圆图，没有或解不出来才回退稿子的人像图标。
    // 27 账号页用的是同一份解码（helper 内部按 data URL 缓存），这里只决定 36dp 小尺寸的画法。
    val avatar = rememberAvatarBitmap(info.avatar)

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .width(DsDimens.drawerWidth)
                .fillMaxHeight()
                .background(dsColors.bg)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Spacer(Modifier.height(22.dp))
            // 稿子的搜索框；功能还没接，点击明确提示「当前版本暂不支持」，不留一个没反应的假输入。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 24.dp)
                    .height(DsDimens.drawerSearch)
                    .clip(DsShapes.pill)
                    .background(dsColors.fill2)
                    .clickable {
                        Toast.makeText(
                            context,
                            R.string.android_feature_unavailable,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    .padding(start = 16.dp, end = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            ) {
                DsIcon(
                    icon = R.drawable.ds_search,
                    contentDescription = null,
                    size = 22.dp,
                    tint = dsColors.text3,
                )
                DsText(
                    text = stringResource(R.string.android_search_chats),
                    style = DsType.row,
                    color = dsColors.text3,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(14.dp))
            if (!chat.ready && !chat.initError) {
                DsText(
                    text = stringResource(R.string.android_loading_sessions),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            }
            if (chat.initError) {
                DsText(
                    text = stringResource(R.string.android_session_list_failed),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                    style = DsType.caption,
                    color = dsColors.danger,
                )
            }
            if (chat.ready && chat.sessions.isEmpty()) {
                DsText(
                    text = stringResource(R.string.android_no_sessions),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
                    style = DsType.caption,
                    color = dsColors.text3,
                )
            }
            val sessionsWithDay = remember(chat.sessions, context) {
                val today = LocalDate.now()
                chat.sessions.map { it to sessionDayLabel(it.updatedAt, today, context) }
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                var lastDay: String? = null
                sessionsWithDay.forEach { (session, day) ->
                    if (day != lastDay) {
                        item(key = "day:$day") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DsText(
                                    text = day,
                                    style = DsType.section,
                                    color = dsColors.text3,
                                )
                            }
                        }
                        lastDay = day
                    }
                    item(key = session.id) {
                        val active = session.id == chat.activeId
                        val menuOpen = actionId == session.id
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(DsDimens.sessionRow)
                                    .padding(bottom = 2.dp)
                                    .clip(DsShapes.row)
                                    .background(
                                        when {
                                            menuOpen -> dsColors.fill3
                                            active -> dsColors.brandSoft
                                            else -> Color.Transparent
                                        },
                                    )
                                    // 点击与长按交给同一个手势检测器（与聊天页长按消息同一写法）：
                                    // 再叠一个 clickable 的话，两个手势共用同一次按下、会互相消费事件。
                                    .pointerInput(session.id) {
                                        detectTapGestures(
                                            onTap = {
                                                onOpenSession(session.id)
                                                onEvent(UiEvent.OpenSession)
                                            },
                                            onLongPress = { actionId = session.id },
                                        )
                                    }
                                    .padding(start = 16.dp, end = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DsText(
                                    text = displaySessionTitle(
                                        session.title,
                                        untitled = stringResource(R.string.untitled_chat),
                                    ),
                                    modifier = Modifier.weight(1f),
                                    style = DsType.row,
                                    color = when {
                                        menuOpen -> dsColors.text
                                        active -> dsColors.brand
                                        else -> dsColors.text
                                    },
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                // 稿子只在选中行画「⋯」；它是装饰，点击/长按都作用在整行。
                                if (active) {
                                    // 选中行尾的「⋯」可点开同一菜单；不加 ripple/clip，
                                    // 因为它只是行内图标，按下时不应该冒出一圈圆形阴影。
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) { actionId = session.id },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        DsIcon(
                                            icon = R.drawable.ds_ellipsis,
                                            contentDescription = stringResource(R.string.android_menu),
                                            size = 18.dp,
                                            tint = dsColors.text3,
                                        )
                                    }
                                }
                            }
                            if (menuOpen) {
                                SessionContextMenu(
                                    onRename = {
                                        actionId = null
                                        renamingId = session.id
                                    },
                                    onDelete = {
                                        actionId = null
                                        deletingId = session.id
                                    },
                                    onDismiss = { actionId = null },
                                )
                            }
                        }
                    }
                }
            }
            // 底部账户行（进 27 设置）：按下的反馈要是一张圆角卡片，不是横穿抽屉的灰条。
            // 所以先留出左右 12dp、底 8dp，再 clip 成行圆角，点击层只落在卡片内。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DsDimens.drawerBottom)
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(DsShapes.row)
                        .clickable { onEvent(UiEvent.OpenSettings) }
                        .padding(start = 14.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(dsColors.fill3),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (avatar != null) {
                            // Crop 保证任意比例的方形原图填满圆；不 clip 会盖出圆外。
                            Image(
                                bitmap = avatar,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            // 回退：稿子的通用占位（fill3 底 + ds_user 人像图标）。
                            DsIcon(
                                icon = R.drawable.ds_user,
                                contentDescription = null,
                                size = 20.dp,
                                tint = dsColors.text3,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    DsText(
                        text = info.username.ifBlank { "-" },
                        modifier = Modifier.weight(1f),
                        style = DsType.rowMedium,
                        color = dsColors.text,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    DsIcon(
                        icon = R.drawable.ds_ellipsis,
                        contentDescription = null,
                        size = 18.dp,
                        tint = dsColors.text3,
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    val renamingSession = renamingId?.let { id -> chat.sessions.firstOrNull { it.id == id } }
    if (renamingSession != null) {
        RenameSessionDialog(
            currentTitle = renamingSession.title,
            onSave = { title ->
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
                        snackbar.showSnackbar(context.getString(R.string.session_delete_failed))
                    }
                }
            },
            onDismiss = { if (!deletePending) deletingId = null },
        )
    }
}

/**
 * 会话行的长按菜单：在**手指位置**弹出的小卡，而不是底部抽屉。
 *
 * 用 `DropdownMenu` 只是因为它的 Popup 会自动避让屏幕边缘；外观显式覆盖成稿子的
 * 16 圆角/卡片色，不读 MaterialTheme 的设计 token。删除项用危险色。
 */
@Composable
private fun SessionContextMenu(
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        shape = DsShapes.menu,
        containerColor = dsColors.card,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
    ) {
        DropdownMenuItem(
            leadingIcon = {
                DsIcon(
                    icon = R.drawable.ds_edit,
                    contentDescription = null,
                    size = 18.dp,
                    tint = dsColors.text,
                )
            },
            text = {
                DsText(
                    text = tr(R.string.session_item_menu_rename_option),
                    style = DsType.menu,
                    color = dsColors.text,
                    maxLines = 1,
                )
            },
            onClick = onRename,
            modifier = Modifier.height(48.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
        DropdownMenuItem(
            leadingIcon = {
                DsIcon(
                    icon = R.drawable.ds_trash,
                    contentDescription = null,
                    size = 18.dp,
                    tint = dsColors.danger,
                )
            },
            text = {
                DsText(
                    text = tr(R.string.delete),
                    style = DsType.menu,
                    color = dsColors.danger,
                    maxLines = 1,
                )
            },
            onClick = onDelete,
            modifier = Modifier.height(48.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
    }
}

/** 会话分组：今天 / 昨天 / N 天前（按本地时区的自然日算）。 */
private fun sessionDayLabel(updatedAt: Long, today: LocalDate, context: Context): String {
    val day = Instant.ofEpochMilli(updatedAt).atZone(ZoneId.systemDefault()).toLocalDate()
    val days = ChronoUnit.DAYS.between(day, today).toInt().coerceAtLeast(0)
    return when (days) {
        0 -> context.getString(R.string.session_history_timeline_label_today)
        1 -> context.getString(R.string.session_history_timeline_label_yesterday)
        else -> context.tr(R.string.android_days_ago, "days" to days)
    }
}
