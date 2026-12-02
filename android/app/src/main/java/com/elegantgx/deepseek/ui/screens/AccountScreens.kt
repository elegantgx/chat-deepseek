package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsDivider
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 27–29 账号管理（稿子 `account-manage` / `account-username` / `account-password`）。
 *
 * 三屏都作用在**当前连接的服务器**上：本机改的是本机 `chat.db` 里的账户，远程改的是那台
 * 服务端的账户。所以这里只发 `/api/v1`，不碰 `ipc`——20/21 才是管理面。
 *
 * 27 是「大头像 + 两张卡 + 一句说明」；28/29 是单输入页：胶囊输入框 + 提示 + 52 高胶囊主按钮，
 * 与连接组的登录页共用同一套形态（`.pill-field` / `.pill-submit`）。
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
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 稿子 `.profile`：72 头像 + 用户名，整体居中，上留 24。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Avatar(initial = info.username)
                DsText(
                    text = info.username.ifBlank { tr(R.string.android_not_signed_in) },
                    style = DsType.welcome,
                    color = dsColors.text,
                    maxLines = 1,
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = stringResource(R.string.login_username),
                    icon = R.drawable.ds_user,
                    onClick = { onEvent(UiEvent.OpenUsername) },
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.login_password),
                    icon = R.drawable.ds_key,
                    onClick = { onEvent(UiEvent.OpenPassword) },
                )
            }

            Spacer(modifier = Modifier.height(30.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = tr(R.string.android_switch_user),
                    icon = R.drawable.ds_swap,
                    onClick = { onEvent(UiEvent.SwitchUser) },
                )
            }

            DsNote(text = tr(R.string.android_account_local_note))
        }
    }
}

/**
 * 首字母头像（稿子 `.avatar-lg`：品牌底 72 圆 + 白色首字母）。
 * 服务端有 `avatar` 字段，但这一轮不做上传，所以**不放假相机角标**（会变成不存在的动作）。
 */
@Composable
private fun Avatar(initial: String) {
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(dsColors.brand),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = initial.trim().firstOrNull()?.uppercase() ?: "?",
            style = DsType.status,
            color = dsColors.onBrand,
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
    // 输入框空着时不额外骂一句「不能为空」：禁用确认已经说明问题了。
    val message: UiText? = if (value.isEmpty()) error else invalid ?: error

    ScreenScaffold(title = stringResource(R.string.login_username), ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsPillField(
                value = value,
                onValueChange = {
                    value = it
                    error = null
                },
                enabled = !working,
                error = message != null,
            )
            // 稿子 `.form-error` / `.pill-hint`：都在输入框下 12、左缩进 4。
            if (message != null) {
                DsFormMessage(
                    text = message.text(),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    tone = DsMessageTone.Error,
                )
            } else {
                DsText(
                    text = tr(R.string.android_username_hint),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    style = DsType.fieldHint,
                    color = dsColors.text3,
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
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
                },
                enabled = invalid == null && changed && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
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
    // 只在用户动过新密码之后才提示，免得一进屏就红着。
    val message = when {
        next.isNotEmpty() && invalid != null -> invalid
        confirm.isNotEmpty() && mismatch != null -> mismatch
        else -> error
    }

    ScreenScaffold(title = stringResource(R.string.login_password), ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsPillField(
                value = current,
                onValueChange = { current = it; error = null },
                placeholder = stringResource(R.string.account_current_password),
                enabled = !working,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            Spacer(modifier = Modifier.height(12.dp))
            DsPillField(
                value = next,
                onValueChange = { next = it; error = null },
                placeholder = tr(R.string.android_new_password),
                enabled = !working,
                error = next.isNotEmpty() && invalid != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            Spacer(modifier = Modifier.height(12.dp))
            DsPillField(
                value = confirm,
                onValueChange = { confirm = it; error = null },
                placeholder = stringResource(R.string.account_confirm_password),
                enabled = !working,
                error = confirm.isNotEmpty() && mismatch != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            if (message != null) {
                DsFormMessage(
                    text = message.text(),
                    modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                    tone = DsMessageTone.Error,
                )
            }
            DsText(
                text = tr(R.string.android_password_note),
                modifier = Modifier.padding(start = 4.dp, top = 12.dp),
                style = DsType.fieldHint,
                color = dsColors.text3,
            )
            Spacer(modifier = Modifier.height(20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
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
                },
                enabled = ready && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
        }
    }
}
