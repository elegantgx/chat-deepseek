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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.displayOrigin
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.connection.label
import com.elegantgx.deepseek.data.runtime.ConnectionInfo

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
                Text("正在启动…", style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    PlainScreen(ui) {
        Text("chat-deepseek", style = MaterialTheme.typography.headlineLarge)
        Text(
            if (ui.firstUse) {
                "在这台手机上跑一个自己的服务器，或者连上你已经有的那一台。"
            } else {
                "选择要连接的服务器。"
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        WideButton("选择服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun PickerScreen(ui: UiState, info: ConnectionInfo, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("服务器", ui, onEvent, subtitle = currentServer(info)) {
        SectionCard(
            title = "本机",
            detail = "在这台手机上运行服务，数据只留在本机。",
        ) {
            WideButton("连接本机", ui) { onEvent(UiEvent.PickLocal) }
        }
        SectionCard(
            title = "远程",
            detail = "连接你自己部署的服务器（https），只登录与聊天。",
        ) {
            WideButton("连接远程", ui) { onEvent(UiEvent.PickRemote) }
        }
        if (ui.localRunning) {
            Text("本机服务正在运行。", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun ServerUninitScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("本机还没初始化", ui, onEvent, subtitle = "需要先建数据目录和数据库") {
        Text("初始化会在这台手机上建好数据目录与数据库，之后创建本机账户。", style = MaterialTheme.typography.bodyMedium)
        WideButton("初始化", ui) { onEvent(UiEvent.InitLocal) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun ServerPreparingScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 忙碌条由壳画；这一屏本身只说明「不要走开」。
    ScreenScaffold("正在初始化", ui, onEvent) {
        Text("正在建数据目录与数据库，完成后会直接进入创建账户。", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ServerFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("本机启动失败", ui, onEvent) {
        Text(
            ui.error ?: "本机的服务进程没有起来。",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        WideButton("重试", ui) { onEvent(UiEvent.RetryInit) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun AccountCreateScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    ScreenScaffold("创建本机账户", ui, onEvent, subtitle = "这是这台服务器的第一个账户") {
        Text("账户只存在本机，密码不会上传到任何地方。", style = MaterialTheme.typography.bodyMedium)
        CredentialFields(user, { user = it }, pass, { pass = it }, ui)
        // 07 就是这一屏的字段错误渲染：按钮禁用，而不是按下去才说不行。
        WideButton("创建", ui, enabled = filled) { onEvent(UiEvent.SubmitAccount(user, pass)) }
    }
}

@Composable
fun ServerReadyScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 08 不停留：落上来就自动进 09，这里只是那一刻的样子。
    ScreenScaffold("准备完成", ui, onEvent, back = false) {
        Text("账户已创建，正在启动服务…", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ServerStoppedScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold("本机服务已停止", ui, onEvent, subtitle = currentServer(info)) {
        Text("服务停着，数据都还在。启动后就能继续聊天。", style = MaterialTheme.typography.bodyMedium)
        FactsColumn(serverFacts(info))
        WideButton("启动服务", ui) { onEvent(UiEvent.StartService) }
        // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
        WideOutlinedButton("本机账户", ui) { onEvent(UiEvent.OpenServerAccounts) }
        WideOutlinedButton("本机备份", ui) { onEvent(UiEvent.OpenBackups) }
        WideOutlinedButton("主机参数", ui) { onEvent(UiEvent.OpenHost) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun ServerLocalScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold("本机服务运行中", ui, onEvent, subtitle = currentServer(info)) {
        FactsColumn(serverFacts(info))
        WideButton("重启", ui) { onEvent(UiEvent.RestartService) }
        WideOutlinedButton("停止服务", ui) { onEvent(UiEvent.StopService) }
        // 09/10 上的三个本机管理入口：出口表里有，界面不能缺，否则 20–26 点不进去。
        WideOutlinedButton("本机账户", ui) { onEvent(UiEvent.OpenServerAccounts) }
        WideOutlinedButton("本机备份", ui) { onEvent(UiEvent.OpenBackups) }
        WideOutlinedButton("主机参数", ui) { onEvent(UiEvent.OpenHost) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun HealthzScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    var origin by rememberSaveable { mutableStateOf(ui.server.displayOrigin().orEmpty()) }
    ScreenScaffold(
        "测试连接",
        ui,
        onEvent,
        subtitle = "填服务器地址，先确认能连上再登录",
    ) {
        OutlinedTextField(
            value = origin,
            onValueChange = { origin = it },
            label = { Text("服务器地址") },
            placeholder = { Text("https://chat.example.com") },
            singleLine = true,
            enabled = ui.busy == Busy.None,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        // 15 就是这一屏的错误渲染：红字在上面，地址框原地改，再测一次。
        WideButton("测试连接", ui, enabled = origin.isNotBlank()) {
            onEvent(UiEvent.SubmitOrigin(origin))
        }
    }
}

@Composable
fun HealthzOkScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("连接成功", ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text("这个地址有服务在应答，接下来用账户登录。", style = MaterialTheme.typography.bodyMedium)
        WideButton("登录", ui) { onEvent(UiEvent.SubmitLogin("", "")) }
    }
}

@Composable
fun RemoteLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    LoginBody(ui, onEvent, server = ui.server.displayOrigin() ?: "远程服务器")
}

@Composable
fun LocalLoginScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    // 46 与 16 的唯一区别：这里写「内置后端」，不出现地址。
    LoginBody(ui, onEvent, server = "内置后端")
}

@Composable
private fun LoginBody(ui: UiState, onEvent: (UiEvent) -> Unit, server: String) {
    var user by rememberSaveable { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    val filled = user.isNotBlank() && pass.isNotEmpty()
    ScreenScaffold("登录", ui, onEvent, subtitle = server) {
        CredentialFields(user, { user = it }, pass, { pass = it }, ui)
        // 17 是这一屏的错误渲染：红字由壳画，字段留着让用户改。
        WideButton("登录并进入聊天", ui, enabled = filled) {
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
    ScreenScaffold("远程服务器", ui, onEvent, subtitle = currentServer(info)) {
        FactsColumn(
            listOf(
                "地址" to (info.target?.baseUrl ?: ui.server.displayOrigin() ?: "-"),
                "账号" to (info.username.ifBlank { "-" }),
                "API Key" to if (info.hasApiKey) "已配置" else "未配置",
            ),
        )
        WideButton("断开", ui) { onEvent(UiEvent.Disconnect) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun RemoteOfflineScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("远程已断开", ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text("连接已经断开，登录凭据还在；重新连接不需要再输密码。", style = MaterialTheme.typography.bodyMedium)
        WideButton("连接", ui) { onEvent(UiEvent.Connect) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun RemoteFailedScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold("连接失败", ui, onEvent, subtitle = ui.server.displayOrigin()) {
        Text(
            ui.error ?: "连不上这台服务器。检查网络与地址，或换一台服务器。",
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
        WideButton("重连", ui) { onEvent(UiEvent.Reconnect) }
        WideOutlinedButton("切换或添加服务器", ui) { onEvent(UiEvent.OpenPicker) }
    }
}

@Composable
fun LogoutDialog(ui: UiState, onEvent: (UiEvent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onEvent(UiEvent.CancelDialog) },
        title = { Text("退出登录") },
        text = { Text("只删除这台设备上的登录凭据；账户、会话与附件都不动。") },
        confirmButton = {
            TextButton(onClick = { onEvent(UiEvent.ConfirmLogout) }) { Text("退出登录") }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(UiEvent.CancelDialog) }) { Text("取消") }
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
        Text("这一屏还没接（${route.label()}）。", style = MaterialTheme.typography.bodyMedium)
    }
}

private fun currentServer(info: ConnectionInfo): String? =
    info.serverLabel.takeIf { it.isNotBlank() }?.let { "当前：$it" }

private fun serverFacts(info: ConnectionInfo): List<Pair<String, String>> = listOf(
    "服务器" to info.serverLabel.ifBlank { "本机" },
    "地址" to (info.target?.baseUrl ?: "未启动"),
    "账号" to info.username.ifBlank { "-" },
)

@Composable
private fun FactsColumn(facts: List<Pair<String, String>>) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((key, value) in facts) {
            Text(
                "$key：$value",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}
