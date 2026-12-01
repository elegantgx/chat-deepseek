package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr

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
        title = stringResource(R.string.android_settings),
        ui = ui,
        onEvent = onEvent,
        subtitle = info.serverLabel?.text() ?: stringResource(R.string.android_not_connected),
    ) {
        SettingsGroup(title = stringResource(R.string.android_server)) {
            SettingsRow(
                title = info.serverLabel?.text() ?: stringResource(R.string.android_not_connected),
                detail = serverDetail(info),
                onClick = { onEvent(UiEvent.OpenServerDetail) },
            )
        }

        SettingsGroup(title = stringResource(R.string.android_group_account)) {
            SettingsRow(
                title = stringResource(R.string.android_account_manage),
                onClick = { onEvent(UiEvent.OpenAccountManage) },
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.android_data_manage),
                onClick = { onEvent(UiEvent.OpenDataManage) },
            )
        }

        SettingsGroup(title = stringResource(R.string.android_group_app)) {
            SettingsRow(
                title = stringResource(R.string.settings_locale_preference),
                value = languageLabel(info.preferences.locale),
                onClick = { onEvent(UiEvent.OpenLanguage) },
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.android_appearance),
                value = themeLabel(info.preferences.themePreference),
                onClick = { onEvent(UiEvent.OpenAppearance) },
            )
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.android_font_size),
                value = fontLabel(info.preferences),
                onClick = { onEvent(UiEvent.OpenFontSize) },
            )
        }

        SettingsGroup(title = stringResource(R.string.setting_dialog_aside_about_option_label)) {
            SettingsRow(title = stringResource(R.string.android_version), value = BuildConfig.VERSION_NAME)
            SettingsDivider()
            SettingsRow(
                title = stringResource(R.string.android_open_source_licenses),
                onClick = { onEvent(UiEvent.OpenLicense) },
            )
        }

        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.logout),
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
            stringResource(R.string.content_caveat),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    dialog?.invoke()
}

@Composable
private fun serverDetail(info: ConnectionInfo): String? = when (val target = info.target) {
    is ServerTarget.Local -> tr(R.string.android_server_detail_local, "listen" to target.listen)
    is ServerTarget.Remote -> target.origin
    null -> null
}

/** 语言偏好不存在 = 跟随系统。 */
@Composable
private fun languageLabel(locale: String?): String = when (locale) {
    "zh-CN" -> tr(R.string.android_language_zh)
    "en-US" -> "English"
    else -> stringResource(R.string.android_follow_system)
}

@Composable
private fun themeLabel(theme: String?): String = when (theme) {
    "light" -> stringResource(R.string.avatar_menu_settings_dialog_theme_select_light_option)
    "dark" -> stringResource(R.string.avatar_menu_settings_dialog_theme_select_dark_option)
    else -> stringResource(R.string.avatar_menu_settings_dialog_theme_select_system_option)
}

@Composable
private fun fontLabel(preferences: Preferences): String {
    if (preferences.fontFollowSystem) {
        return stringResource(R.string.android_follow_system)
    }
    return when (preferences.fontSizePercent) {
        85 -> tr(R.string.android_font_small)
        95 -> tr(R.string.android_font_smaller)
        110 -> tr(R.string.android_font_larger)
        125 -> tr(R.string.android_font_large)
        else -> tr(R.string.android_font_standard)
    }
}
