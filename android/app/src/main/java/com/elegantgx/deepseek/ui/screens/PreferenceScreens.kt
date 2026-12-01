package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 34–36 应用偏好。
 *
 * 34 是整屏（带预览），35/36 是 13 上盖一层对话框。三者都写服务端 `preferences`：
 * 13 的每一行显示的就是服务端上的值，换设备/换端不会各说各话。
 *
 * 语言会真实生效：`preferences.locale` 变化后由 `MainActivity` 落本地缓存并 `recreate()`，
 * 界面文案来自生成的 `strings_web.xml` 与手写的 `strings_android.xml`（见产品文档 §9）。
 * 36 弹窗开着时不重建——等确认把路由弹回 13 再换语言，否则确认框会跟着 Activity 一起消失。
 */

@Composable
fun FontSizeScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val steps = remember { Preferences.FONT_PERCENTS.sorted() }
    var follow by remember { mutableStateOf(info.preferences.fontFollowSystem) }
    var index by remember {
        mutableIntStateOf(
            steps.indexOf(info.preferences.fontSizePercent ?: 100).coerceAtLeast(0),
        )
    }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    fun persist(update: (Preferences) -> Preferences) {
        if (working) {
            return
        }
        working = true
        error = null
        scope.launch {
            try {
                runtime.updatePreferences(update)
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

    ScreenScaffold(title = stringResource(R.string.android_font_size), ui = ui, onEvent = onEvent) {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr(R.string.android_font_preview_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    tr(R.string.android_font_preview_body1),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    tr(R.string.android_font_preview_body2),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        SettingsGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr(R.string.android_follow_system), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = follow,
                    enabled = !working,
                    onCheckedChange = { checked ->
                        follow = checked
                        persist { it.withFontFollowSystem(checked) }
                    },
                )
            }
            SettingsDivider()
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("A", style = MaterialTheme.typography.bodySmall)
                    Text(
                        fontSizeLabel(steps[index], follow),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                    Text("A", style = MaterialTheme.typography.titleLarge)
                }
                Slider(
                    value = index.toFloat(),
                    onValueChange = { index = it.roundToInt() },
                    valueRange = 0f..(steps.size - 1).toFloat(),
                    steps = steps.size - 2,
                    enabled = !follow && !working,
                    onValueChangeFinished = {
                        persist {
                            it.withFontFollowSystem(false).withFontSizePercent(steps[index])
                        }
                    },
                )
            }
        }

        FormError(error)
        Text(
            tr(R.string.android_font_follow_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun fontSizeLabel(percent: Int, follow: Boolean): String {
    if (follow) {
        return stringResource(R.string.android_follow_system)
    }
    return when (percent) {
        85 -> tr(R.string.android_font_small)
        95 -> tr(R.string.android_font_smaller)
        110 -> tr(R.string.android_font_larger)
        125 -> tr(R.string.android_font_large)
        else -> tr(R.string.android_font_standard)
    }
}

/**
 * 35 外观。对话框里的选择**确认后才写**：稿子有「确认」按钮，选一下就生效会让
 * 「取消」变成一句空话。
 */
@Composable
fun AppearanceDialogScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf(info.preferences.themePreference ?: "system") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    fun save() {
        if (working) {
            return
        }
        working = true
        error = null
        scope.launch {
            try {
                runtime.updatePreferences { it.withThemePreference(choice) }
                onEvent(UiEvent.ConfirmDialog)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    error = e.failureText()
                    working = false
                }
            }
        }
    }

    SettingsScreen(ui, info, onEvent) {
        AlertDialog(
            onDismissRequest = { if (!working) onEvent(UiEvent.CancelDialog) },
            title = { Text(stringResource(R.string.android_appearance)) },
            text = {
                Column {
                    ChoiceRow(stringResource(R.string.android_follow_system), choice == "system") { choice = "system" }
                    ChoiceRow(stringResource(R.string.avatar_menu_settings_dialog_theme_select_light_option), choice == "light") { choice = "light" }
                    ChoiceRow(stringResource(R.string.avatar_menu_settings_dialog_theme_select_dark_option), choice == "dark") { choice = "dark" }
                    FormError(error)
                }
            },
            confirmButton = {
                TextButton(onClick = ::save, enabled = !working) { Text(stringResource(R.string.android_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(UiEvent.CancelDialog) }, enabled = !working) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** 36 语言。与 35 同一形状；「跟随系统」是删掉 `locale` 键，不是写一个哨兵值。 */
@Composable
fun LanguageDialogScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf(info.preferences.locale ?: "system") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    fun save() {
        if (working) {
            return
        }
        working = true
        error = null
        scope.launch {
            try {
                runtime.updatePreferences {
                    if (choice == "system") it.withoutLocale() else it.withLocale(choice)
                }
                onEvent(UiEvent.ConfirmDialog)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    error = e.failureText()
                    working = false
                }
            }
        }
    }

    SettingsScreen(ui, info, onEvent) {
        AlertDialog(
            onDismissRequest = { if (!working) onEvent(UiEvent.CancelDialog) },
            title = { Text(stringResource(R.string.settings_locale_preference)) },
            text = {
                Column {
                    ChoiceRow(stringResource(R.string.android_follow_system), choice == "system") { choice = "system" }
                    ChoiceRow(stringResource(R.string.android_language_zh), choice == "zh-CN") { choice = "zh-CN" }
                    ChoiceRow("English", choice == "en-US") { choice = "en-US" }
                    FormError(error)
                }
            },
            confirmButton = {
                TextButton(onClick = ::save, enabled = !working) { Text(stringResource(R.string.android_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(UiEvent.CancelDialog) }, enabled = !working) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
