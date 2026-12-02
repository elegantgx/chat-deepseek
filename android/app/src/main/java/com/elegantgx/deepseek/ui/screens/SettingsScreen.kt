package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.ui.components.DsSettingsDivider
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 13 设置（稿子 `settings.html`）。出口表里的八行在这里：服务器、账号管理、数据管理、
 * 语言、外观、字体大小、开源许可、退出登录。**没有**「关于我们」「检查更新」这类没有后端的按钮。
 *
 * 结构照稿：四组带标题的卡（服务器 / 账户 / 应用 / 关于）、一张独立卡（退出登录）、
 * 贴底页脚两行小字（走 [ScreenScaffold] 的 `footer` 槽，内容区滚动时页脚不动）。
 * 行左侧一律是稿子的手抄图标（`res/drawable/ds_*.xml`），右侧值与箭头交给共享的
 * [DsSettingsRow]；组间距用 [DsDimens.settingsGroupGap] / [DsDimens.settingsStandaloneGap]。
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
        footer = { SettingsFooter() },
    ) {
        // 单列自管组间距：壳固定按 12 排，而稿子的组间距是 24、独立卡 30。
        Column(verticalArrangement = Arrangement.spacedBy(DsDimens.settingsGroupGap)) {
            DsSettingsGroup(title = stringResource(R.string.android_server)) {
                DsSettingsRow(
                    title = info.serverLabel?.text() ?: stringResource(R.string.android_not_connected),
                    icon = R.drawable.ds_server,
                    onClick = { onEvent(UiEvent.OpenServerDetail) },
                )
            }

            DsSettingsGroup(title = stringResource(R.string.android_group_account)) {
                DsSettingsRow(
                    title = stringResource(R.string.android_account_manage),
                    icon = R.drawable.ds_user,
                    onClick = { onEvent(UiEvent.OpenAccountManage) },
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.android_data_manage),
                    icon = R.drawable.ds_data,
                    onClick = { onEvent(UiEvent.OpenDataManage) },
                )
            }

            DsSettingsGroup(title = stringResource(R.string.android_group_app)) {
                DsSettingsRow(
                    title = stringResource(R.string.settings_locale_preference),
                    icon = R.drawable.ds_globe,
                    value = languageLabel(info.preferences.locale),
                    onClick = { onEvent(UiEvent.OpenLanguage) },
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.android_appearance),
                    icon = R.drawable.ds_sun,
                    value = themeLabel(info.preferences.themePreference),
                    onClick = { onEvent(UiEvent.OpenAppearance) },
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.android_font_size),
                    leading = { FontSizeGlyph() },
                    onClick = { onEvent(UiEvent.OpenFontSize) },
                )
            }

            DsSettingsGroup(title = stringResource(R.string.setting_dialog_aside_about_option_label)) {
                DsSettingsRow(
                    title = stringResource(R.string.android_version),
                    icon = R.drawable.ds_info,
                    value = BuildConfig.VERSION_NAME,
                    monoValue = true,
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.android_open_source_licenses),
                    icon = R.drawable.ds_doc,
                    onClick = { onEvent(UiEvent.OpenLicense) },
                )
            }

            Column {
                // 独立卡与上一组之间是 30（不是 24），多出来的 6 由这一层补。
                Spacer(
                    modifier = Modifier.height(
                        DsDimens.settingsStandaloneGap - DsDimens.settingsGroupGap,
                    ),
                )
                DsSettingsGroup {
                    DsSettingsRow(
                        title = stringResource(R.string.logout),
                        icon = R.drawable.ds_logout,
                        // 稿子这行不是红字、也没有箭头（点开的是确认框，不换页）。
                        showChevron = false,
                        onClick = { onEvent(UiEvent.Logout) },
                    )
                }
            }
        }
    }
    dialog?.invoke()
}

/**
 * 「字体大小」行的 `.s-aa`：一大一小两个 A 同基线，靠字高体现「可调字号」。
 * 只有 13 这一行用，是装饰性 glyph，放在 `leading` 槽里。
 */
@Composable
private fun FontSizeGlyph() {
    Row(verticalAlignment = Alignment.Bottom) {
        DsText(
            text = "A",
            style = DsType.caption.copy(fontWeight = FontWeight.Medium),
            color = dsColors.text,
        )
        DsText(
            text = "A",
            style = DsType.row.copy(fontWeight = FontWeight.Medium),
            color = dsColors.text,
        )
    }
}

/** 页脚（稿子 `.settings-footer`）：版本号等宽一行 + AI 提示一行，居中、弱化色。 */
@Composable
private fun SettingsFooter() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DsText(
            text = "chat-deepseek ${BuildConfig.VERSION_NAME}",
            style = DsType.monoSmall,
            color = dsColors.caption,
            textAlign = TextAlign.Center,
        )
        DsText(
            text = stringResource(R.string.content_caveat),
            style = DsType.small,
            color = dsColors.caption,
            textAlign = TextAlign.Center,
        )
    }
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
