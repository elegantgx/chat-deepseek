package com.elegantgx.deepseek.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.admin.AccountRole
import com.elegantgx.deepseek.data.admin.AdminResult
import com.elegantgx.deepseek.data.admin.BackupEntry
import com.elegantgx.deepseek.data.admin.BackupsView
import com.elegantgx.deepseek.data.admin.HostView
import com.elegantgx.deepseek.data.admin.LocalAccount
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.admin.RestoreOutcome
import com.elegantgx.deepseek.data.admin.createdLabel
import com.elegantgx.deepseek.data.admin.sizeLabel
import com.elegantgx.deepseek.data.admin.timeLabel
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsField
import com.elegantgx.deepseek.ui.components.DsFormCard
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPlaceholder
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsRadioMark
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.launch

/**
 * 20–26 七屏：本机账户、备份、主机参数（2026-12-02 按 `docs/android/mockups/` 换装）。
 *
 * 判据照旧：**每个控件都必须真的接上管理面或状态机**。列表来自 `account.list` / `backup.list`，
 * 写动作来自 `account.add` / `backup.*` / `config.set`；失败把 ipc 的 detail 原样贴在屏上。
 *
 * 视觉只换表现层：事件、读到的字段、函数签名全部保留（`AppRoot` 直接调这些函数）。
 * 结构照稿子：56dp 返回栏由 [ScreenScaffold] 提供，页面主体是「组标题 + 16 圆角白卡 + 行」；
 * 控制件全部走 `ui/components/DsForms.kt`（`DsSettingsGroup`/`DsSettingsRow`/`DsField`/
 * `DsPillField`/`DsRadioMark`/`DsFormCard`/`DsNote`/`DsConfirmDialog`/`DsPrimaryButton`），
 * 颜色/字号/圆角/尺寸只从 `DsColors`/`DsType`/`DsShapes`/`DsDimens` 取，深色跟随 token。
 * 动作行（添加账户、新建备份、恢复、删除）稿子里不带 chevron，用 `showChevron = false`。
 *
 * 这些屏不把数据放进 `UiState`：账户/备份/主机参数的寿命是「这一屏开着」，
 * 不是「这台设备连着哪台服务器」。换屏重进就重新拉一次，省掉一层缓存失效。
 */

// ---------- 20 本机账户 ----------

@Composable
fun ServerAccountsScreen(
    ui: UiState,
    info: ConnectionInfo,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    var accounts by remember { mutableStateOf<List<LocalAccount>?>(null) }
    var error by remember { mutableStateOf<UiText?>(null) }
    var reload by remember { mutableStateOf(0) }
    // groups 为空表示「还不知道」（比如还没建立数据面会话）；这时仍然让 ipc 自己回答，
    // 因为管理面可能已经登录着。已知是普通 User 时，直接说清楚，别去撞一条 unauthenticated。
    val restricted = info.groups.isNotEmpty() && !info.canManageAccounts

    LaunchedEffect(reload, restricted) {
        if (restricted) {
            accounts = emptyList()
            error = null
            return@LaunchedEffect
        }
        when (val result = admin.accounts()) {
            is AdminResult.Ok -> {
                accounts = result.value
                error = null
            }
            is AdminResult.Failed -> {
                accounts = null
                error = result.message
            }
        }
    }

    ScreenScaffold(tr(R.string.android_local_accounts), ui, onEvent) {
        FormError(error)
        if (restricted) {
            DsNote(tr(R.string.android_admin_restricted_accounts, "username" to info.username))
        } else {
            when {
                accounts == null && error == null -> DsPlaceholder(tr(R.string.android_loading_accounts))
                accounts != null -> {
                    val list = accounts.orEmpty()
                    if (list.isEmpty()) {
                        DsPlaceholder(tr(R.string.android_no_accounts))
                    } else {
                        // 稿子：组标题「账户」+ 一张卡，账户行 64 高（图标 / 两行 / chevron）。
                        DsSettingsGroup(title = tr(R.string.android_group_account)) {
                            for (account in list) AccountRow(account)
                        }
                    }
                }
            }
        }
        // 稿子：添加账户是独立一张卡，和上方卡片之间 30dp（内容列自带 12dp，再补 18dp）。
        Column(modifier = Modifier.padding(top = 18.dp)) {
            DsSettingsGroup {
                DsSettingsRow(
                    title = tr(R.string.android_add_account),
                    icon = R.drawable.ds_plus,
                    enabled = !restricted && ui.busy == Busy.None,
                    showChevron = false,
                    onClick = { onEvent(UiEvent.AddAccount) },
                )
            }
        }
        DsNote(tr(R.string.android_local_accounts_note))
    }
}

@Composable
private fun AccountRow(account: LocalAccount) {
    // 出口表里 20 没有「账户详情」这一跳：行不可点，也不画 chevron（不做假动作）。
    DsSettingsRow(
        title = account.username.ifBlank { tr(R.string.android_unnamed) },
        subtitle = account.detailLabel(),
        icon = R.drawable.ds_user,
        doubleLine = true,
    )
}

/** 稿子副标题：`所有者 · 当前账户` / `成员 · 2026-11-02 创建`。 */
@Composable
private fun LocalAccount.detailLabel(): String = buildString {
    append(role.label())
    if (isCurrent) append(" · ").append(tr(R.string.android_current_account))
    if (disabled) append(tr(R.string.android_disabled_suffix))
    if (createdAt.isNotBlank()) {
        append(tr(R.string.android_created_suffix, "time" to createdLabel()))
    }
}

@Composable
private fun AccountRole.label(): String = when (this) {
    AccountRole.OWNER -> tr(R.string.android_role_owner)
    AccountRole.ADMIN -> tr(R.string.android_role_admin)
    AccountRole.USER -> tr(R.string.android_role_user)
}

// ---------- 21 添加账户 ----------

@Composable
fun ServerAccountsAddScreen(
    ui: UiState,
    info: ConnectionInfo,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var adminRole by remember { mutableStateOf(false) }
    var selfRole by remember { mutableStateOf<AccountRole?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }
    val restricted = info.groups.isNotEmpty() && !info.canManageAccounts

    // 角色选项要按当前管理面账户的权限收窄：Admin 不能指定组，只有 Owner 能建管理员。
    LaunchedEffect(Unit) {
        if (restricted) return@LaunchedEffect
        val result = admin.accounts()
        if (result is AdminResult.Ok) {
            selfRole = result.value.firstOrNull { it.isCurrent }?.role
        }
    }
    val canCreateAdmin = selfRole == AccountRole.OWNER
    val roleAdmin = adminRole && canCreateAdmin
    val filled = username.isNotBlank() && password.length >= 8 && confirm.isNotEmpty()
    if (restricted) {
        ScreenScaffold(tr(R.string.android_add_account), ui, onEvent) {
            DsNote(tr(R.string.android_admin_restricted_add, "username" to info.username))
        }
        return
    }
    ScreenScaffold(tr(R.string.android_add_account), ui, onEvent) {
        // 稿子：三个胶囊输入直接铺在页底上（不是一张卡），字段之间 12dp 由内容列提供。
        DsPillField(
            value = username,
            onValueChange = { username = it },
            placeholder = stringResource(R.string.login_username),
            enabled = !working,
        )
        DsPillField(
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(R.string.login_password),
            password = true,
            keyboardType = KeyboardType.Password,
            enabled = !working,
        )
        DsPillField(
            value = confirm,
            onValueChange = { confirm = it },
            placeholder = stringResource(R.string.android_confirm_password),
            password = true,
            keyboardType = KeyboardType.Password,
            enabled = !working,
        )
        // 稿子 `.pill-hint`：12/18 text3、左边距 4、上边距 12（内容列恰好也是 12）。
        DsText(
            text = tr(R.string.android_password_min),
            modifier = Modifier.padding(start = 4.dp),
            style = DsType.fieldHint,
            color = dsColors.text3,
        )
        // 稿子：角色组与上方留 28dp（内容列 12 + 16）。
        Column(modifier = Modifier.padding(top = 16.dp)) {
            DsSettingsGroup(title = tr(R.string.android_role)) {
                RoleOptionRow(
                    label = tr(R.string.android_role_user),
                    detail = tr(R.string.android_role_user_detail),
                    icon = R.drawable.ds_user,
                    selected = !roleAdmin,
                    enabled = !working,
                ) { adminRole = false }
                RoleOptionRow(
                    label = tr(R.string.android_role_admin),
                    detail = if (canCreateAdmin) {
                        tr(R.string.android_role_admin_detail)
                    } else {
                        tr(R.string.android_role_admin_owner_only)
                    },
                    icon = R.drawable.ds_shield,
                    selected = roleAdmin,
                    enabled = !working && canCreateAdmin,
                ) { adminRole = true }
            }
        }
        FormError(error)
        // 稿子：主按钮与角色组留 20dp（内容列 12 + 8），整宽胶囊（`.btn-block` + `.pill-submit`）。
        Column(modifier = Modifier.padding(top = 8.dp)) {
            DsPrimaryButton(
                text = tr(R.string.android_create),
                onClick = {
                    when {
                        password != confirm -> error = UiText.res(R.string.android_password_mismatch)
                        else -> {
                            working = true
                            error = null
                            scope.launch {
                                when (val result = admin.addAccount(username, password, roleAdmin)) {
                                    is AdminResult.Ok -> onEvent(UiEvent.CreateLocalAccount)
                                    is AdminResult.Failed -> {
                                        error = result.message
                                        working = false
                                    }
                                }
                            }
                        }
                    }
                },
                enabled = filled && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}

/**
 * 稿子的角色行：`.settings-row.is-double`（64 高）+ 图标 + 标题/副标题 + 右侧单选圆环。
 *
 * `DsChoiceRow` 只画「22 圆环 + 单行标题」，装不下图标和副标题；用共享的 [DsSettingsRow]
 * 拼出同一种行，圆环用共享的 [DsRadioMark]，与 `DsChoiceRow` 是同一份视觉。
 */
@Composable
private fun RoleOptionRow(
    label: String,
    detail: String,
    @DrawableRes icon: Int,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    DsSettingsRow(
        title = label,
        subtitle = detail,
        icon = icon,
        doubleLine = true,
        enabled = enabled,
        onClick = onSelect,
        trailing = { DsRadioMark(selected = selected, enabled = enabled) },
    )
}

// ---------- 22 本机备份 ----------

@Composable
fun ServerBackupsScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    // 备份属于 ipc 的「本机管理」，和 config/service 一样不要求登录态：普通 User 也能用。
    // 要挡的只有 account.*（20/21），那里的权限门槛才是 Admin 起。
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<BackupsView?>(null) }
    var error by remember { mutableStateOf<UiText?>(null) }
    var creating by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }

    LaunchedEffect(reload) {
        when (val result = admin.backups()) {
            is AdminResult.Ok -> {
                view = result.value
                error = null
            }
            is AdminResult.Failed -> {
                view = null
                error = result.message
            }
        }
    }

    ScreenScaffold(tr(R.string.android_local_backups), ui, onEvent) {
        FormError(error)
        // 稿子：新建备份是顶部独立一张卡；服务跑着时整行降级，右侧写清原因。
        DsSettingsGroup {
            DsSettingsRow(
                title = tr(R.string.android_new_backup),
                icon = R.drawable.ds_plus,
                value = if (ui.localRunning) tr(R.string.android_stop_service_first) else null,
                enabled = !ui.localRunning && !creating && ui.busy == Busy.None,
                showChevron = false,
                onClick = {
                    creating = true
                    error = null
                    scope.launch {
                        when (val result = admin.createBackup()) {
                            is AdminResult.Ok -> reload += 1
                            is AdminResult.Failed -> error = result.message
                        }
                        creating = false
                    }
                },
            )
        }
        // 稿子：备份列表与上方留 24dp（内容列 12 + 12）。
        val loaded = view
        Column(modifier = Modifier.padding(top = 12.dp)) {
            when {
                loaded == null && error == null -> DsPlaceholder(tr(R.string.android_loading_backups))
                loaded != null -> {
                    if (loaded.backups.isEmpty()) {
                        DsPlaceholder(tr(R.string.android_no_backups))
                    } else {
                        DsSettingsGroup(title = tr(R.string.android_backup)) {
                            // 备份行 52 高：图标 / 时间 / 大小 / chevron，点进详情。
                            for (backup in loaded.backups) {
                                DsSettingsRow(
                                    title = backup.timeLabel(),
                                    icon = R.drawable.ds_archive,
                                    value = sizeLabel(backup.size),
                                    onClick = { onEvent(UiEvent.OpenBackup(backup.file)) },
                                )
                            }
                        }
                    }
                    // 当前备份目录是这一屏的真实数据（稿子没画，Android 上是绝对路径）；
                    // 等宽小字单行省略，别把这张卡顶成两行。
                    DsText(
                        text = tr(R.string.android_backup_dir, "dir" to loaded.dir),
                        modifier = Modifier.padding(start = 17.dp, top = 12.dp),
                        style = DsType.monoSmall,
                        color = dsColors.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DsNote(tr(R.string.android_backup_note))
    }
}

// ---------- 23 备份详情 ----------

@Composable
fun BackupDetailScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    val file = ui.backupId
    val (backup, dir, error) = rememberBackup(admin, file)
    ScreenScaffold(tr(R.string.android_backup), ui, onEvent) {
        FormError(error)
        if (backup == null) {
            if (error == null) DsPlaceholder(tr(R.string.android_loading_backups))
        } else {
            BackupFacts(backup, dir)
            // 稿子：动作卡与事实卡留 30dp（内容列 12 + 18）。
            Column(modifier = Modifier.padding(top = 18.dp)) {
                BackupActions(
                    onRestore = { onEvent(UiEvent.RestoreBackup) },
                    onDelete = { onEvent(UiEvent.DeleteBackup) },
                )
            }
        }
    }
}

/** 稿子的只读事实卡：时间 / 位置 / 大小，三行 52 高。 */
@Composable
private fun BackupFacts(backup: BackupEntry, dir: String) {
    DsSettingsGroup {
        DsSettingsRow(title = tr(R.string.android_fact_time), value = backup.timeLabel())
        // Android 上备份目录是绝对路径；值限宽 + 省略，不挤掉左侧标签。
        DsSettingsRow(
            title = tr(R.string.android_fact_location),
            value = dir.ifBlank { backup.path },
            monoValue = true,
        )
        DsSettingsRow(title = tr(R.string.android_fact_size), value = sizeLabel(backup.size))
    }
}

/** 稿子的动作卡：恢复（普通）/ 删除（danger）；24/25 的底页画同一张卡但不可点。 */
@Composable
private fun BackupActions(
    onRestore: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    DsSettingsGroup {
        // 动作行按稿子不带 chevron。
        DsSettingsRow(
            title = tr(R.string.android_restore_and_restart),
            icon = R.drawable.ds_restore,
            showChevron = false,
            onClick = onRestore,
        )
        DsSettingsRow(
            title = tr(R.string.android_delete_backup),
            icon = R.drawable.ds_trash,
            danger = true,
            showChevron = false,
            onClick = onDelete,
        )
    }
}

/**
 * 从 `backup.list` 里找当前选中的那条。
 *
 * 不把整个 [BackupEntry] 塞进路由：`backupId` 只是一个文件名，文件被别的路径删掉时
 * 这里会诚实地显示读不到，而不是拿一份过期快照继续画。
 */
@Composable
private fun rememberBackup(
    admin: LocalAdmin,
    file: String?,
): Triple<BackupEntry?, String, UiText?> {
    var backup by remember(file) { mutableStateOf<BackupEntry?>(null) }
    var dir by remember(file) { mutableStateOf("") }
    var error by remember(file) { mutableStateOf<UiText?>(null) }
    LaunchedEffect(file) {
        if (file.isNullOrBlank()) {
            error = UiText.res(R.string.android_no_backup_selected)
            return@LaunchedEffect
        }
        when (val result = admin.backups()) {
            is AdminResult.Ok -> {
                dir = result.value.dir
                backup = result.value.backups.firstOrNull { it.file == file }
                error = if (backup == null) UiText.res(R.string.android_backup_missing) else null
            }
            is AdminResult.Failed -> error = result.message
        }
    }
    return Triple(backup, dir, error)
}

// ---------- 24 恢复确认 ----------

@Composable
fun BackupRestoreConfirmScreen(
    ui: UiState,
    admin: LocalAdmin,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val file = ui.backupId
    val (backup, dir, loadError) = rememberBackup(admin, file)
    var working by remember { mutableStateOf(false) }

    // 稿子 24 是「23 上盖一层确认弹窗」：底页仍是备份详情，弹窗只负责确认。
    ScreenScaffold(tr(R.string.android_backup), ui, onEvent) {
        if (backup == null) {
            if (loadError == null) DsPlaceholder(tr(R.string.android_loading_backups))
        } else {
            BackupFacts(backup, dir)
            Column(modifier = Modifier.padding(top = 18.dp)) {
                // 弹窗打开时底页的动作卡只是稿子里的背景，不可点。
                BackupActions(onRestore = null, onDelete = null)
            }
        }
        DsConfirmDialog(
            title = tr(R.string.android_restore_title),
            body = tr(
                R.string.android_restore_body,
                "time" to (backup?.timeLabel() ?: tr(R.string.android_this_backup)),
            ),
            confirmText = tr(R.string.android_restore_and_restart),
            onConfirm = {
                if (file == null || backup == null) return@DsConfirmDialog
                working = true
                scope.launch {
                    when (val result = runtime.restoreBackupAndRestart(file)) {
                        RestoreOutcome.Started -> onEvent(UiEvent.ConfirmDialog)
                        RestoreOutcome.NeedLogin -> onEvent(UiEvent.ServeNeedLogin)
                        is RestoreOutcome.Failed -> {
                            // 服务还在跑就留在 24 贴字；已经停了就落 09。两种情况都由状态机定，
                            // 避免界面自己 copy 一份 localRunning。
                            working = false
                            onEvent(
                                UiEvent.BackupRestoreFailed(
                                    result.message,
                                    serviceRunning = result.serviceRunning,
                                ),
                            )
                        }
                    }
                }
            },
            onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
            danger = true,
            working = working,
            confirmEnabled = file != null && backup != null,
            // 失败留在 24 时错误进 `UiState.error`（由状态机决定留不留）；弹窗盖住了页面顶部，
            // 所以同一句红字要在弹窗里再显示一次，否则用户看不到失败原因。
            error = loadError?.text() ?: ui.error?.text(),
        )
    }
}

// ---------- 25 删除确认 ----------

@Composable
fun BackupDeleteConfirmScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val file = ui.backupId
    val (backup, dir, loadError) = rememberBackup(admin, file)
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    // 稿子 25 同样是「23 上盖一层确认弹窗」。
    ScreenScaffold(tr(R.string.android_backup), ui, onEvent) {
        if (backup == null) {
            if (loadError == null) DsPlaceholder(tr(R.string.android_loading_backups))
        } else {
            BackupFacts(backup, dir)
            Column(modifier = Modifier.padding(top = 18.dp)) {
                BackupActions(onRestore = null, onDelete = null)
            }
        }
        DsConfirmDialog(
            title = tr(R.string.android_delete_backup_title),
            body = tr(R.string.android_delete_backup_body),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                if (file == null) return@DsConfirmDialog
                working = true
                error = null
                scope.launch {
                    when (val result = admin.deleteBackup(file)) {
                        is AdminResult.Ok -> onEvent(UiEvent.ConfirmDialog)
                        is AdminResult.Failed -> {
                            error = result.message
                            working = false
                        }
                    }
                }
            },
            onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
            danger = true,
            working = working,
            confirmEnabled = file != null,
            error = error?.text() ?: loadError?.text() ?: ui.error?.text(),
        )
    }
}

// ---------- 26 主机参数 ----------

@Composable
fun ServerHostScreen(
    ui: UiState,
    admin: LocalAdmin,
    onEvent: (UiEvent) -> Unit,
) {
    // 主机参数同样是 ipc 的本机能力，不按数据面角色收窄。
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf<HostView?>(null) }
    var apiOrigin by remember { mutableStateOf("") }
    var backupDir by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<UiText?>(null) }
    var working by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        when (val result = admin.host()) {
            is AdminResult.Ok -> {
                host = result.value
                apiOrigin = result.value.apiOrigin
                backupDir = result.value.backupDir
                error = null
            }
            is AdminResult.Failed -> error = result.message
        }
    }

    ScreenScaffold(tr(R.string.android_host_settings), ui, onEvent) {
        FormError(error)
        if (host == null) {
            if (error == null) DsPlaceholder(tr(R.string.android_loading_host))
        } else {
            val current = host ?: return@ScreenScaffold
            // 稿子把字段分两张 form-card：只读的监听地址 / 可改的 API 地址，只读的数据目录 / 可改的备份目录。
            DsFormCard {
                DsField(
                    value = listenLabel(current.listen),
                    onValueChange = {},
                    label = tr(R.string.android_fact_listen),
                    hint = tr(R.string.android_listen_detail),
                    readOnly = true,
                )
                Spacer(Modifier.height(16.dp))
                DsField(
                    value = apiOrigin,
                    onValueChange = { apiOrigin = it },
                    label = tr(R.string.android_api_address),
                    hint = tr(R.string.android_api_address_hint),
                    enabled = !working,
                )
            }
            DsFormCard {
                DsField(
                    value = current.dataDir.ifBlank { "—" },
                    onValueChange = {},
                    label = tr(R.string.android_fact_data_dir),
                    hint = tr(R.string.android_data_dir_detail),
                    readOnly = true,
                )
                Spacer(Modifier.height(16.dp))
                DsField(
                    value = backupDir,
                    onValueChange = { backupDir = it },
                    label = tr(R.string.android_fact_backup_dir),
                    hint = tr(R.string.android_backup_dir_hint),
                    enabled = !working,
                )
            }
            // 稿子：整宽胶囊主按钮（`.btn-block`），与字段卡留 16dp（内容列 12 + 4）。
            Column(modifier = Modifier.padding(top = 4.dp)) {
                DsPrimaryButton(
                    text = stringResource(R.string.account_save),
                    onClick = {
                        working = true
                        error = null
                        scope.launch {
                            when (val result = admin.setHost(apiOrigin, backupDir)) {
                                is AdminResult.Ok -> onEvent(UiEvent.SaveHost)
                                is AdminResult.Failed -> {
                                    error = result.message
                                    working = false
                                }
                            }
                        }
                    },
                    enabled = apiOrigin.isNotBlank() && !working && ui.busy == Busy.None,
                    shape = DsShapes.pill,
                )
            }
            DsNote(tr(R.string.android_version_value, "version" to current.version))
        }
    }
}

/** `config.listen` 在 Android 上是 `:0`（内核分配）；停着时没有真实端口，不能把它当地址画出来。 */
@Composable
private fun listenLabel(raw: String): String =
    if (raw.isBlank() || raw.endsWith(":0")) tr(R.string.android_service_not_running) else raw
