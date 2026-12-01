package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.auth.AccountRules
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 27–29 账号管理。
 *
 * 三屏都作用在**当前连接的服务器**上：本机改的是本机 `chat.db` 里的账户，远程改的是那台
 * 服务端的账户。所以这里只发 `/api/v1`，不碰 `ipc`——20/21 才是管理面。
 */

@Composable
fun AccountManageScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
) {
    ScreenScaffold(
        title = tr(R.string.android_account_manage),
        ui = ui,
        onEvent = onEvent,
        subtitle = info.serverLabel?.text(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Avatar(initial = info.username)
            Text(
                info.username.ifBlank { tr(R.string.android_not_signed_in) },
                style = MaterialTheme.typography.titleMedium,
            )
        }

        SettingsGroup {
            SettingsRow(title = stringResource(R.string.login_username), onClick = { onEvent(UiEvent.OpenUsername) })
            SettingsDivider()
            SettingsRow(title = stringResource(R.string.login_password), onClick = { onEvent(UiEvent.OpenPassword) })
        }

        SettingsGroup {
            SettingsRow(title = tr(R.string.android_switch_user), onClick = { onEvent(UiEvent.SwitchUser) })
        }

        Text(
            tr(R.string.android_account_local_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 首字母头像。服务端有 `avatar` 字段，但这一轮不做上传，所以只画首字母，不放假相机按钮。 */
@Composable
private fun Avatar(initial: String) {
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial.trim().firstOrNull()?.uppercase() ?: "?",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
fun AccountUsernameScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var value by rememberSaveable { mutableStateOf(info.username) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    val trimmed = value.trim()
    val invalid = AccountRules.usernameError(trimmed)
    val changed = trimmed != info.username

    ScreenScaffold(title = stringResource(R.string.login_username), ui = ui, onEvent = onEvent) {
        FormField(
            value = value,
            onValueChange = {
                value = it
                error = null
            },
            label = stringResource(R.string.login_username),
            enabled = !working,
            hint = tr(R.string.android_username_hint),
        )
        // 输入框空着时不额外骂一句「不能为空」：禁用确认已经说明问题了。
        FormError(if (value.isEmpty()) error else invalid ?: error)
        WideButton(
            text = tr(R.string.android_confirm),
            ui = ui,
            enabled = invalid == null && changed && !working,
        ) {
            working = true
            error = null
            scope.launch {
                try {
                    runtime.changeUsername(trimmed)
                    onEvent(UiEvent.SubmitUsername)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e is ApiException && e.isSessionExpired()) {
                        onEvent(UiEvent.AuthExpired)
                    } else {
                        error = e.failureText()
                    }
                } finally {
                    working = false
                }
            }
        }
    }
}

@Composable
fun AccountPasswordScreen(
    ui: UiState,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // 密码只进 remember，不进 saved state：它没有跨进程重建的价值，只有被写进 Bundle 的风险。
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    val invalid = AccountRules.passwordError(next)
    val mismatch = AccountRules.confirmError(next, confirm)
    val ready = current.isNotEmpty() &&
        invalid == null &&
        confirm.isNotEmpty() &&
        mismatch == null

    ScreenScaffold(title = stringResource(R.string.login_password), ui = ui, onEvent = onEvent) {
        FormField(
            value = current,
            onValueChange = { current = it; error = null },
            label = stringResource(R.string.account_current_password),
            enabled = !working,
            password = true,
            keyboardType = KeyboardType.Password,
        )
        FormField(
            value = next,
            onValueChange = { next = it; error = null },
            label = tr(R.string.android_new_password),
            enabled = !working,
            hint = tr(R.string.android_password_min_hint),
            password = true,
            keyboardType = KeyboardType.Password,
        )
        FormField(
            value = confirm,
            onValueChange = { confirm = it; error = null },
            label = stringResource(R.string.account_confirm_password),
            enabled = !working,
            password = true,
            keyboardType = KeyboardType.Password,
        )
        // 只在用户动过新密码之后才提示，免得一进屏就红着。
        FormError(
            when {
                next.isNotEmpty() && invalid != null -> invalid
                confirm.isNotEmpty() && mismatch != null -> mismatch
                else -> error
            },
        )
        Text(
            tr(R.string.android_password_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        WideButton(text = tr(R.string.android_confirm), ui = ui, enabled = ready && !working) {
            working = true
            error = null
            scope.launch {
                try {
                    runtime.changePassword(current, next)
                    onEvent(UiEvent.SubmitPassword)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e is ApiException && e.isSessionExpired()) {
                        onEvent(UiEvent.AuthExpired)
                    } else {
                        error = e.failureText()
                    }
                } finally {
                    working = false
                }
            }
        }
    }
}
