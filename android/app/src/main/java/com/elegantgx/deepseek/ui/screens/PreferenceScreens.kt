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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.settings.Preferences
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 34–36 应用偏好。
 *
 * 34 是整屏（带预览），35/36 是 13 上盖一层对话框。三者都写服务端 `preferences`：
 * 13 的每一行显示的就是服务端上的值，换设备/换端不会各说各话。
 *
 * **语言目前只写不生效**：界面文案还是硬编码中文，`i18n` 要等照设计稿重做界面那一轮
 * 从 `src/i18n` 生成 `strings.xml`（见产品文档 §9）。13 的行会跟着变，这是真的；
 * 但界面语言不会变，这一点在完成 i18n 前不要对外说「支持英文」。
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
    var error by remember { mutableStateOf<String?>(null) }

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

    ScreenScaffold(title = "字体大小", ui = ui, onEvent = onEvent) {
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("预览文字大小", style = MaterialTheme.typography.titleMedium)
                Text(
                    "你可以拖动滑块来调整字体大小。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "调整后，聊天和输入框的字号会一起变化。",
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
                Text("跟随系统", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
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
            "跟随系统时不使用这里的档位；关掉后按档位缩放界面字号。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun fontSizeLabel(percent: Int, follow: Boolean): String {
    if (follow) {
        return "跟随系统"
    }
    return when (percent) {
        85 -> "小"
        95 -> "较小"
        110 -> "较大"
        125 -> "大"
        else -> "标准"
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
    var error by remember { mutableStateOf<String?>(null) }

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
            title = { Text("外观") },
            text = {
                Column {
                    ChoiceRow("跟随系统", choice == "system") { choice = "system" }
                    ChoiceRow("浅色", choice == "light") { choice = "light" }
                    ChoiceRow("深色", choice == "dark") { choice = "dark" }
                    FormError(error)
                }
            },
            confirmButton = {
                TextButton(onClick = ::save, enabled = !working) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(UiEvent.CancelDialog) }, enabled = !working) {
                    Text("取消")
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
    var error by remember { mutableStateOf<String?>(null) }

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
            title = { Text("语言") },
            text = {
                Column {
                    ChoiceRow("跟随系统", choice == "system") { choice = "system" }
                    ChoiceRow("中文", choice == "zh-CN") { choice = "zh-CN" }
                    ChoiceRow("English", choice == "en-US") { choice = "en-US" }
                    FormError(error)
                }
            },
            confirmButton = {
                TextButton(onClick = ::save, enabled = !working) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { onEvent(UiEvent.CancelDialog) }, enabled = !working) {
                    Text("取消")
                }
            },
        )
    }
}
