package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.displayOrigin
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.connection.label
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 连接链（01–10、14/44、16/46、18/19/45、47）的**默认 UI**。
 *
 * 一屏一个函数，按钮就是出口表里那一行；没有任何「为了好点」而多出来的入口。
 * 自绘时逐个替换，事件名与读到的字段都不变。
 */

@Composable
fun LaunchScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 冷启动期间还不知道该去哪一屏：这里画一个中性的等待态，而不是猜一屏再跳走。
    if (ui.busy == Busy.Bootstrapping) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator()
                Text(tr(R.string.android_launch_loading), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    PlainScreen(ui) {
        Text("chat-deepseek", style = MaterialTheme.typography.headlineLarge)
        Text(
            if (ui.firstUse) {
                tr(R.string.android_launch_first_use)
            } else {
                tr(R.string.android_launch_pick)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        WideButton(tr(R.string.android_choose_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun PickerScreen(ui: UiState, info: ConnectionInfo, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_server), ui, onEvent, subtitle = currentServer(info)) {
        SectionCard(
            title = tr(R.string.android_local),
            detail = tr(R.string.android_local_detail),
        ) {
            WideButton(tr(R.string.android_connect_local), ui) { onEvent(UiEvent.PickLocal) }
        }
        SectionCard(
            title = tr(R.string.android_remote),
            detail = tr(R.string.android_remote_detail),
        ) {
            WideButton(tr(R.string.android_connect_remote), ui) { onEvent(UiEvent.PickRemote) }
        }
        if (ui.localRunning) {
            Text(tr(R.string.android_local_service_running), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ServerUninitScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(
        tr(R.string.android_local_not_initialized),
        ui,
        onEvent,
        subtitle = tr(R.string.android_local_init_needed),
    ) {
        Text(tr(R.string.android_local_init_body), style = MaterialTheme.typography.bodyMedium)
        WideButton(tr(R.string.android_initialize), ui) { onEvent(UiEvent.InitLocal) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun ServerPreparingScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 忙碌条由壳画；这一屏本身只说明「不要走开」。
    ScreenScaffold(tr(R.string.android_initializing), ui, onEvent) {
        Text(tr(R.string.android_local_init_progress), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ServerFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_local_start_failed), ui, onEvent) {
        Text(
            ui.error?.text() ?: tr(R.string.android_local_process_not_started),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        WideButton(tr(R.string.retry), ui) { onEvent(UiEvent.RetryInit) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun AccountCreateScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    ScreenScaffold(
        tr(R.string.android_create_local_account),
        ui,
        onEvent,
        subtitle = tr(R.string.android_first_account_hint),
    ) {
        Text(tr(R.string.android_local_account_only), style = MaterialTheme.typography.bodyMedium)
        CredentialFields(user, { user = it }, pass, { pass = it }, ui)
        // 07 就是这一屏的字段错误渲染：按钮禁用，而不是按下去才说不行。
        WideButton(tr(R.string.android_create), ui, enabled = filled) {
            onEvent(UiEvent.SubmitAccount(user, pass))
        }
    }
}

@Composable
fun ServerReadyScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 08 不停留：落上来就自动进 09，这里只是那一刻的样子。
    ScreenScaffold(tr(R.string.android_setup_complete), ui, onEvent, back = false) {
        Text(tr(R.string.android_account_created_starting), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ServerStoppedScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_local_service_stopped), ui, onEvent, subtitle = currentServer(info)) {
        Text(tr(R.string.android_local_service_stopped_body), style = MaterialTheme.typography.bodyMedium)
        FactsColumn(serverFacts(info))
        WideButton(tr(R.string.android_start_service), ui) { onEvent(UiEvent.StartService) }
        // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
        WideOutlinedButton(tr(R.string.android_local_accounts), ui) { onEvent(UiEvent.OpenServerAccounts) }
        WideOutlinedButton(tr(R.string.android_local_backups), ui) { onEvent(UiEvent.OpenBackups) }
        WideOutlinedButton(tr(R.string.android_host_settings), ui) { onEvent(UiEvent.OpenHost) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun ServerLocalScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_local_service_running_title), ui, onEvent, subtitle = currentServer(info)) {
        FactsColumn(serverFacts(info))
        WideButton(tr(R.string.android_restart), ui) { onEvent(UiEvent.RestartService) }
        WideOutlinedButton(tr(R.string.android_stop_service), ui) { onEvent(UiEvent.StopService) }
        // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
        WideOutlinedButton(tr(R.string.android_local_accounts), ui) { onEvent(UiEvent.OpenServerAccounts) }
        WideOutlinedButton(tr(R.string.android_local_backups), ui) { onEvent(UiEvent.OpenBackups) }
        WideOutlinedButton(tr(R.string.android_host_settings), ui) { onEvent(UiEvent.OpenHost) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun HealthzScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var origin by rememberSaveable { mutableStateOf(ui.server.displayOrigin().orEmpty()) }
    ScreenScaffold(
        tr(R.string.android_test_connection),
        ui,
        onEvent,
        subtitle = tr(R.string.android_healthz_subtitle),
    ) {
        OutlinedTextField(
            value = origin,
            onValueChange = { origin = it },
            label = { Text(tr(R.string.android_server_address)) },
            placeholder = { Text("https://chat.example.com") },
            singleLine = true,
            enabled = ui.busy == Busy.None,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        // 15 就是这一屏的错误渲染：红字在上面，地址框原地改，再测一次。
        WideButton(tr(R.string.android_test_connection), ui, enabled = origin.isNotBlank()) {
            onEvent(UiEvent.SubmitOrigin(origin))
        }
    }
}

@Composable
fun HealthzOkScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_connect_success), ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text(tr(R.string.android_healthz_ok_body), style = MaterialTheme.typography.bodyMedium)
        WideButton(tr(R.string.login_action), ui) { onEvent(UiEvent.SubmitLogin("", "")) }
    }
}

@Composable
fun RemoteLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    LoginBody(ui, onEvent, server = ui.server.displayOrigin() ?: tr(R.string.android_remote_server))
}

@Composable
fun LocalLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 46 与 16 的唯一区别：这里写「内置后端」，不出现地址。
    LoginBody(ui, onEvent, server = tr(R.string.android_builtin_backend))
}

@Composable
private fun LoginBody(ui: UiState, onEvent: (UiEvent) -> Unit, server: String) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    ScreenScaffold(tr(R.string.login_action), ui, onEvent, subtitle = server) {
        CredentialFields(user, { user = it }, pass, { pass = it }, ui)
        // 17 是这一屏的错误渲染：红字由壳画，字段留着让用户改。
        WideButton(tr(R.string.android_sign_in_and_chat), ui, enabled = filled) {
            onEvent(UiEvent.SubmitLogin(user, pass))
        }
    }
}

@Composable
fun RemoteDetailScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(tr(R.string.android_remote_server), ui, onEvent, subtitle = currentServer(info)) {
        FactsColumn(
            listOf(
                tr(R.string.android_fact_address) to (info.target?.baseUrl ?: ui.server.displayOrigin() ?: "-"),
                tr(R.string.android_fact_account) to (info.username.ifBlank { "-" }),
                "API Key" to if (info.hasApiKey) tr(R.string.android_configured) else tr(R.string.android_not_configured),
            ),
        )
        WideButton(tr(R.string.android_disconnect), ui) { onEvent(UiEvent.Disconnect) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun RemoteOfflineScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_remote_offline), ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text(tr(R.string.android_remote_offline_body), style = MaterialTheme.typography.bodyMedium)
        WideButton(tr(R.string.android_connect), ui) { onEvent(UiEvent.Connect) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun RemoteFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(tr(R.string.android_connect_failed), ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text(
            ui.error?.text() ?: tr(R.string.android_remote_failed_body),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        WideButton(tr(R.string.android_reconnect), ui) { onEvent(UiEvent.Reconnect) }
        WideOutlinedButton(tr(R.string.android_switch_or_add_server), ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun LogoutDialog(ui: UiState, onEvent: (UiEvent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onEvent(UiEvent.CancelDialog) },
        title = { Text(tr(R.string.logout)) },
        text = { Text(tr(R.string.android_logout_body)) },
        confirmButton = {
            TextButton(onClick = { onEvent(UiEvent.ConfirmLogout) }) { Text(tr(R.string.logout)) }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(UiEvent.CancelDialog) }) { Text(tr(R.string.cancel)) }
        },
    )
}

/**
 * 还没接的页面。**只有从界面上点不到的路由才会落在这里**：接了哪屏就从
 * [com.elegantgx.deepseek.ui.AppRoot] 里拿走一条分支。它存在的意义是不让
 * 「点了没反应」变成默认行为——真落进来了，至少能一眼看出是哪一屏没做。
 *
 * 2026-12-02 起 45 个路由都有界面，**没有任何路由会落在这里**；保留它是给以后新增路由
 * 留一个「先能进、再补界面」的过渡位（`AppRoot` 的 when 没有 else，新路由不加分支编不过）。
 */
@Composable
fun TodoScreen(route: Route, ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(route.label(), ui, onEvent) {
        Text(tr(R.string.android_todo_unimplemented, "route" to route.label()), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun currentServer(info: ConnectionInfo): String? =
    info.serverLabel?.let {
        tr(R.string.android_current_server, "server" to it.text())
    }

@Composable
private fun serverFacts(info: ConnectionInfo): List<Pair<String, String>> = listOf(
    tr(R.string.android_server) to (info.serverLabel?.text() ?: tr(R.string.android_local)),
    tr(R.string.android_fact_address) to (info.target?.baseUrl ?: tr(R.string.android_not_started)),
    tr(R.string.android_fact_account) to info.username.ifBlank { "-" },
)

@Composable
private fun FactsColumn(facts: List<Pair<String, String>>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((key, value) in facts) {
            Text(
                tr(R.string.android_fact_format, "label" to key, "value" to value),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}
