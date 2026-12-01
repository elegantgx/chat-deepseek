package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.history.ArchiveException
import com.elegantgx.deepseek.data.history.ArchiveLimitException
import com.elegantgx.deepseek.data.history.BackupException
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import com.elegantgx.deepseek.ui.i18n.text

/**
 * 设置这一组（13、27–36、47）共用的控件。
 *
 * 只做默认 UI：分组卡、可点行、表单、对话框。自绘 UI 时替换这里，页面里的事件与读到的
 * 字段都不动——这和 [ScreenScaffold] 是同一个理由。
 */

/** 一组带标题的设置卡；行之间由调用方插 [SettingsDivider]，这样「最后一行下面没有线」不用靠参数控制。 */
@Composable
fun SettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column { content() }
        }
    }
}

/**
 * 一行设置。[onClick] 为 null 时是纯展示行（版本号那种），画不出箭头。
 * [danger] 只改文字颜色，不另造一种按钮——删除最终还要过一次确认对话框。
 */
@Composable
fun SettingsRow(
    title: String,
    value: String? = null,
    detail: String? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val row = Modifier
        .fillMaxWidth()
        .then(
            if (onClick != null) {
                Modifier.clickable(enabled = enabled, onClick = onClick)
            } else {
                Modifier
            },
        )
        .padding(horizontal = 16.dp, vertical = 14.dp)
    Row(
        modifier = row,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    danger -> MaterialTheme.colorScheme.error
                    enabled -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (value != null) {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onClick != null) {
            Text(
                "›",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun SettingsDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** 表单里的单行输入。密码一律用 [PasswordVisualTransformation]，且不放进 saved state。 */
@Composable
fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
    hint: String? = null,
    placeholder: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (placeholder != null) ({ Text(placeholder) }) else null,
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        supportingText = if (hint != null) ({ Text(hint) }) else null,
        modifier = modifier.fillMaxWidth(),
    )
}

/** 同屏红字。与 [ScreenScaffold] 顶部的 `ui.error` 分开：那一条是状态机的，这一条是本次操作的。 */
@Composable
fun FormError(message: UiText?) {
    if (message == null) {
        return
    }
    Text(
        message.text(),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** 同屏绿字/灰字：保存成功这类「不需要用户处理」的反馈。 */
@Composable
fun FormNotice(message: UiText?) {
    if (message == null) {
        return
    }
    Text(
        message.text(),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** 一个单选项。[onSelect] 只改本地选择，确认前不写服务端。 */
@Composable
fun ChoiceRow(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * 确认对话框。32/33 的稿子是「在数据管理页上盖一层」，调用方把本页内容画在下面即可。
 *
 * [working] 期间两个按钮都禁用：确认已经提交了，再点一次只会发第二遍。
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    working: Boolean = false,
    error: UiText? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(body, style = MaterialTheme.typography.bodyMedium)
                FormError(error)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !working) {
                val color = if (danger) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
                Text(confirmText, color = color)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !working) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * 会话过期只认服务端的 `unauthorized`。
 *
 * 401 不都是会话过期：改密码的旧密码错是 `invalid_credentials`，验 Key 时上游拒的是
 * Key 本身。把它们一起送去登录页，用户输错一次旧密码就得重新登录。
 */
internal fun ApiException.isSessionExpired(): Boolean = status == 401 && code == "unauthorized"

/**
 * 给用户看的一句话。数据层已经带上 [UiText] 的（归档、校验、语音等）直接用；
 * 服务端的 400/409 自带文案（Web 端直接显示）包成 [UiText.Raw] 原样透出；
 * 网络错误与归档错误在本地判、用资源文案。不需要 Context：这里只构造，取值在界面层。
 */
internal fun Throwable.failureText(): UiText = when {
    this is BackupException -> error.message
    this is ArchiveException || this is ArchiveLimitException ->
        UiText.res(R.string.android_archive_invalid)
    this is UiTextException -> text
    this is ApiException && uiText != null -> uiText
    this is ApiException && isNetwork -> UiText.res(R.string.android_network_failed)
    this is ApiException -> message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: UiText.res(R.string.android_operation_failed)
    else -> message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: UiText.res(R.string.android_operation_failed)
}
