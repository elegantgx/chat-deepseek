package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import kotlinx.coroutines.launch

/**
 * 20–26 七屏的默认 UI：本机账户、备份、主机参数。
 *
 * 判据照旧：**每个控件都必须真的接上管理面或状态机**。列表来自 `account.list` / `backup.list`，
 * 写动作来自 `account.add` / `backup.*` / `config.set`；失败把 ipc 的 detail 原样贴在屏上。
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
        AdminMessage(error)
        if (restricted) {
            Text(
                tr(R.string.android_admin_restricted_accounts, "username" to info.username),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            when {
                accounts == null && error == null -> Text(
                    tr(R.string.android_loading_accounts),
                    style = MaterialTheme.typography.bodyMedium,
                )
                accounts != null -> {
                    val list = accounts.orEmpty()
                    if (list.isEmpty()) {
                        Text(tr(R.string.android_no_accounts), style = MaterialTheme.typography.bodyMedium)
                    }
                    for (account in list) AccountRow(account)
                }
            }
        }
        WideButton(tr(R.string.android_add_account), ui, enabled = !restricted) {
            onEvent(UiEvent.AddAccount)
        }
        Text(
            tr(R.string.android_local_accounts_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AccountRow(account: LocalAccount) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                account.username.ifBlank { tr(R.string.android_unnamed) },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (account.isCurrent) {
                Text(tr(R.string.android_current_account), style = MaterialTheme.typography.labelMedium)
            }
        }
        val detail = buildString {
            append(account.role.label())
            if (account.disabled) append(tr(R.string.android_disabled_suffix))
            if (account.createdAt.isNotBlank()) {
                append(tr(R.string.android_created_suffix, "time" to account.createdLabel()))
            }
        }
        Text(detail, style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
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
            Text(
                tr(R.string.android_admin_restricted_add, "username" to info.username),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }
    ScreenScaffold(tr(R.string.android_add_account), ui, onEvent) {
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.login_username)) },
            singleLine = true,
            enabled = !working,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.login_password)) },
            singleLine = true,
            enabled = !working,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = { Text(stringResource(R.string.android_password_min)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = confirm,
            onValueChange = { confirm = it },
            label = { Text(stringResource(R.string.android_confirm_password)) },
            singleLine = true,
            enabled = !working,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(tr(R.string.android_role), style = MaterialTheme.typography.titleSmall)
        RoleOption(
            label = tr(R.string.android_role_user),
            detail = tr(R.string.android_role_user_detail),
            selected = !roleAdmin,
            enabled = !working,
        ) { adminRole = false }
        RoleOption(
            label = tr(R.string.android_role_admin),
            detail = if (canCreateAdmin) {
                tr(R.string.android_role_admin_detail)
            } else {
                tr(R.string.android_role_admin_owner_only)
            },
            selected = roleAdmin,
            enabled = !working && canCreateAdmin,
        ) { adminRole = true }
        AdminMessage(error)
        WideButton(tr(R.string.android_create), ui, enabled = filled && !working) {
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
        }
    }
}

@Composable
private fun RoleOption(
    label: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect, enabled = enabled)
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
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
        AdminMessage(error)
        WideButton(
            tr(R.string.android_new_backup),
            ui,
            enabled = !ui.localRunning && !creating,
        ) {
            creating = true
            error = null
            scope.launch {
                when (val result = admin.createBackup()) {
                    is AdminResult.Ok -> reload += 1
                    is AdminResult.Failed -> error = result.message
                }
                creating = false
            }
        }
        if (ui.localRunning) {
            Text(tr(R.string.android_stop_service_first), style = MaterialTheme.typography.bodySmall)
        }
        when {
            view == null && error == null -> Text(
                tr(R.string.android_loading_backups),
                style = MaterialTheme.typography.bodyMedium,
            )
            view != null -> {
                val loaded = view ?: return@ScreenScaffold
                if (loaded.backups.isEmpty()) {
                    Text(tr(R.string.android_no_backups), style = MaterialTheme.typography.bodyMedium)
                }
                for (backup in loaded.backups) {
                    BackupRow(backup) { onEvent(UiEvent.OpenBackup(backup.file)) }
                }
                Text(
                    tr(R.string.android_backup_dir, "dir" to loaded.dir),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text(
            tr(R.string.android_backup_note),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun BackupRow(backup: BackupEntry, onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            backup.timeLabel(),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Text(sizeLabel(backup.size), style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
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
        AdminMessage(error)
        if (backup == null) {
            if (error == null) Text(tr(R.string.android_loading_backups), style = MaterialTheme.typography.bodyMedium)
        } else {
            BackupFacts(backup, dir)
            WideButton(tr(R.string.android_restore_and_restart), ui) { onEvent(UiEvent.RestoreBackup) }
            WideOutlinedButton(tr(R.string.android_delete_backup), ui) { onEvent(UiEvent.DeleteBackup) }
        }
    }
}

@Composable
private fun BackupFacts(backup: BackupEntry, dir: String) {
    FactLine(tr(R.string.android_fact_time), backup.timeLabel())
    FactLine(tr(R.string.android_fact_location), dir.ifBlank { backup.path })
    FactLine(tr(R.string.android_fact_size), sizeLabel(backup.size))
    HorizontalDivider()
}

@Composable
private fun FactLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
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

    ScreenScaffold(tr(R.string.android_restore_title), ui, onEvent) {
        Text(
            tr(
                R.string.android_restore_body,
                "time" to (backup?.timeLabel() ?: tr(R.string.android_this_backup)),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (backup != null) BackupFacts(backup, dir)
        AdminMessage(loadError)
        WideButton(tr(R.string.android_restore_and_restart), ui, enabled = file != null && backup != null && !working) {
            if (file == null) return@WideButton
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
        }
        WideOutlinedButton(tr(R.string.cancel), ui, enabled = !working) { onEvent(UiEvent.CancelDialog) }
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
    val (backup, _, loadError) = rememberBackup(admin, file)
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    ScreenScaffold(tr(R.string.android_delete_backup_title), ui, onEvent) {
        Text(tr(R.string.android_delete_backup_body), style = MaterialTheme.typography.bodyMedium)
        if (backup != null) FactLine(tr(R.string.android_fact_time), backup.timeLabel())
        AdminMessage(loadError)
        AdminMessage(error)
        WideButton(tr(R.string.delete), ui, enabled = file != null && !working) {
            if (file == null) return@WideButton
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
        }
        WideOutlinedButton(tr(R.string.cancel), ui, enabled = !working) { onEvent(UiEvent.CancelDialog) }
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
        AdminMessage(error)
        if (host == null) {
            if (error == null) Text(tr(R.string.android_loading_host), style = MaterialTheme.typography.bodyMedium)
        } else {
            val current = host ?: return@ScreenScaffold
            ReadOnlyFact(
                label = tr(R.string.android_fact_listen),
                value = listenLabel(current.listen),
                detail = tr(R.string.android_listen_detail),
            )
            OutlinedTextField(
                value = apiOrigin,
                onValueChange = { apiOrigin = it },
                label = { Text(tr(R.string.android_api_address)) },
                singleLine = true,
                enabled = !working,
                supportingText = { Text(tr(R.string.android_api_address_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            ReadOnlyFact(
                label = tr(R.string.android_fact_data_dir),
                value = current.dataDir.ifBlank { "—" },
                detail = tr(R.string.android_data_dir_detail),
            )
            OutlinedTextField(
                value = backupDir,
                onValueChange = { backupDir = it },
                label = { Text(tr(R.string.android_fact_backup_dir)) },
                singleLine = true,
                enabled = !working,
                supportingText = { Text(tr(R.string.android_backup_dir_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            WideButton(stringResource(R.string.account_save), ui, enabled = apiOrigin.isNotBlank() && !working) {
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
            }
            Text(tr(R.string.android_version_value, "version" to current.version), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** `config.listen` 在 Android 上是 `:0`（内核分配）；停着时没有真实端口，不能把它当地址画出来。 */
@Composable
private fun listenLabel(raw: String): String =
    if (raw.isBlank() || raw.endsWith(":0")) tr(R.string.android_service_not_running) else raw

@Composable
private fun ReadOnlyFact(label: String, value: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
        Text(detail, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AdminMessage(message: UiText?) {
    if (message == null) return
    Text(
        message.text(),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}
