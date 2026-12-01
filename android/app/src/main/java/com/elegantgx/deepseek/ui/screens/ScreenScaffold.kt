package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 全部页面共用的壳：顶栏（返回 + 标题 + 右侧动作）、忙碌条、同屏红字。
 *
 * **这是默认 UI，不是最终视觉**。判据只有一条：每个控件都必须真的接上状态机或数据层，
 * 宁可少一个按钮，也不放一个按下去什么都不发生的按钮。自绘 UI 时换的是这层皮，
 * 页面里的 `onEvent(...)` 与读到的数据都不动。
 *
 * 返回按钮**总是有**（01 和聊天的两个根除外）：一屏能进就必须能出。
 * 「栈空了怎么办」由状态机的 `back()` 回答，不在这里猜。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
    subtitle: String? = null,
    back: Boolean = true,
    topActions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        if (subtitle != null) {
                            Text(subtitle, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                },
                navigationIcon = {
                    if (back) {
                        TextButton(onClick = { onEvent(UiEvent.Back) }) { Text(stringResource(R.string.android_back)) }
                    }
                },
                actions = topActions,
            )
        },
    ) { inset ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inset)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BusyRow(ui.busy)
            ErrorText(ui.error)
            content()
        }
    }
}

/** 没有顶栏的页面（01 启动页）用这个，保证忙碌与红字的画法和其他屏一致。 */
@Composable
fun PlainScreen(
    ui: UiState,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BusyRow(ui.busy)
        ErrorText(ui.error)
        content()
    }
}

@Composable
fun BusyRow(busy: Busy) {
    if (busy == Busy.None) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(busyLabel(busy), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun busyLabel(busy: Busy): String = when (busy) {
    Busy.None -> ""
    Busy.Bootstrapping -> tr(R.string.android_busy_bootstrapping)
    Busy.Probing -> tr(R.string.android_busy_probing)
    Busy.Initializing -> tr(R.string.android_busy_initializing)
    Busy.CreatingAccount -> tr(R.string.android_busy_creating_account)
    Busy.Starting -> tr(R.string.android_busy_starting)
    Busy.Stopping -> tr(R.string.android_busy_stopping)
    Busy.Restarting -> tr(R.string.android_busy_restarting)
    Busy.LoggingIn -> tr(R.string.android_busy_logging_in)
    Busy.Connecting -> tr(R.string.android_busy_connecting)
}

@Composable
fun ErrorText(error: UiText?) {
    if (error == null) return
    Text(
        text = error.text(),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** 整宽的主动作。忙碌时一律禁用：多按一次只会在门口排队，反而看不出发生了什么。 */
@Composable
fun WideButton(
    text: String,
    ui: UiState,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled && ui.busy == Busy.None,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(text) }
}

@Composable
fun WideOutlinedButton(
    text: String,
    ui: UiState,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled && ui.busy == Busy.None,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(text) }
}

/** 一块带标题与说明的卡片，02 的两种服务器入口用它，也用来摆「事实」。 */
@Composable
fun SectionCard(
    title: String,
    detail: String? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}

/**
 * 用户名 / 密码。密码只进 `remember`，不进 saved state——它没有跨进程重建的价值，
 * 只有被写进 Bundle 的风险。
 */
@Composable
fun CredentialFields(
    username: String,
    onUsername: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    ui: UiState,
) {
    OutlinedTextField(
        value = username,
        onValueChange = onUsername,
        label = { Text(stringResource(R.string.login_username)) },
        singleLine = true,
        enabled = ui.busy == Busy.None,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password,
        onValueChange = onPassword,
        label = { Text(stringResource(R.string.login_password)) },
        singleLine = true,
        enabled = ui.busy == Busy.None,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}
