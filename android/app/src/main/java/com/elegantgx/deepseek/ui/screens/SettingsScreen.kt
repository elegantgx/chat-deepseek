package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.settings.Preferences

/**
 * 13 设置。出口表里的八行在这里：服务器、账号管理、数据管理、语言、外观、字体大小、
 * 开源许可、退出登录。**没有**「关于我们」「检查更新」这类没有后端的按钮。
 *
 * [dialog] 给 35/36 用：那两屏是「设置页上盖一层」，内容不另画一遍。
 */
@Composable
fun SettingsScreen(
    ui: UiState,
    info: ConnectionInfo,
    onEvent: (UiEvent) -> Unit,
    dialog: (@Composable () -> Unit)? = null,
) {
    ScreenScaffold(
        title = "设置",
        ui = ui,
        onEvent = onEvent,
        subtitle = info.serverLabel.ifBlank { "未连接" },
    ) {
        SettingsGroup(title = "服务器") {
            SettingsRow(
                title = info.serverLabel.ifBlank { "未连接" },
                detail = serverDetail(info),
                onClick = { onEvent(UiEvent.OpenServerDetail) },
            )
        }

        SettingsGroup(title = "账户") {
            SettingsRow(
                title = "账号管理",
                onClick = { onEvent(UiEvent.OpenAccountManage) },
            )
            SettingsDivider()
            SettingsRow(
                title = "数据管理",
                onClick = { onEvent(UiEvent.OpenDataManage) },
            )
        }

        SettingsGroup(title = "应用") {
            SettingsRow(
                title = "语言",
                value = languageLabel(info.preferences.locale),
                onClick = { onEvent(UiEvent.OpenLanguage) },
            )
            SettingsDivider()
            SettingsRow(
                title = "外观",
                value = themeLabel(info.preferences.themePreference),
                onClick = { onEvent(UiEvent.OpenAppearance) },
            )
            SettingsDivider()
            SettingsRow(
                title = "字体大小",
                value = fontLabel(info.preferences),
                onClick = { onEvent(UiEvent.OpenFontSize) },
            )
        }

        SettingsGroup(title = "关于") {
            SettingsRow(title = "版本", value = BuildConfig.VERSION_NAME)
            SettingsDivider()
            SettingsRow(title = "开源许可", onClick = { onEvent(UiEvent.OpenLicense) })
        }

        SettingsGroup {
            SettingsRow(
                title = "退出登录",
                danger = true,
                onClick = { onEvent(UiEvent.Logout) },
            )
        }

        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "chat-deepseek ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "内容由 AI 生成，请仔细甄别",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    dialog?.invoke()
}

private fun serverDetail(info: ConnectionInfo): String? = when (val target = info.target) {
    is ServerTarget.Local -> "本机 ${target.listen}"
    is ServerTarget.Remote -> target.origin
    null -> null
}

/** 语言偏好不存在 = 跟随系统（与 Web 的 `initialLocale` 同一个语义）。 */
private fun languageLabel(locale: String?): String = when (locale) {
    "zh-CN" -> "中文"
    "en-US" -> "English"
    else -> "跟随系统"
}

private fun themeLabel(theme: String?): String = when (theme) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "跟随系统"
}

private fun fontLabel(preferences: Preferences): String {
    if (preferences.fontFollowSystem) {
        return "跟随系统"
    }
    return when (preferences.fontSizePercent) {
        85 -> "小"
        95 -> "较小"
        110 -> "较大"
        125 -> "大"
        else -> "标准"
    }
}
