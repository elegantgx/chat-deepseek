package com.elegantgx.deepseek.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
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
import com.elegantgx.deepseek.ui.LocalDarkTheme
import com.elegantgx.deepseek.ui.components.DsChoiceRow
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.components.DsModalDialog
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 34–36 应用偏好（稿子 `font-size` / `appearance-dialog` / `language-dialog`）。
 *
 * 34 是整屏：上方聊天预览（右侧用户气泡 + 两段说明），下方是`ScreenScaffold` 页脚槽里的
 * 调节面板（跟随系统开关 + 五档滑块）——稿子这里是**贴底通栏**面板，滚动壳做不出通栏，
 * 所以按「页脚槽里的卡片」近似（左右各内缩 18、底部 12，见汇报里的偏差）。
 * 35/36 是 13 上盖的一层：`设置页 + 居中弹窗`，弹窗是稿子 `.modal` 的
 * 「图标/标题 + 单选列表 + 整行确认」，**没有取消行**（取消走遮罩/返回，与稿子一致）。
 *
 * 三者都写服务端 `preferences`：13 的每一行显示的就是服务端上的值，换设备/换端不会各说各话。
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

    ScreenScaffold(
        title = stringResource(R.string.android_font_size),
        ui = ui,
        onEvent = onEvent,
        footer = {
            FontSizePanel(
                follow = follow,
                step = index,
                count = steps.size,
                label = fontSizeLabel(steps[index], follow),
                enabled = !working,
                onToggleFollow = { checked ->
                    follow = checked
                    persist { it.withFontFollowSystem(checked) }
                },
                onStep = { index = it },
                onStepFinished = {
                    persist { it.withFontFollowSystem(false).withFontSizePercent(steps[index]) }
                },
            )
        },
    ) {
        // `.fontpreview`：上留 26；气泡与聊天页同一套边角语言（右对齐、22/16/6/22）。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 26.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .clip(DsShapes.bubble)
                        .background(dsColors.bubble)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    DsText(
                        text = tr(R.string.android_font_preview_title),
                        style = DsType.previewBubble,
                        color = dsColors.text,
                    )
                }
            }
            DsText(
                text = tr(R.string.android_font_preview_body1),
                modifier = Modifier.padding(top = 26.dp),
                style = DsType.previewText,
                color = dsColors.text,
            )
            DsText(
                text = tr(R.string.android_font_preview_body2),
                modifier = Modifier.padding(top = 26.dp),
                style = DsType.previewText,
                color = dsColors.text,
            )
        }

        if (error != null) {
            Spacer(modifier = Modifier.height(12.dp))
            DsFormMessage(text = error?.text(), tone = DsMessageTone.Error)
        }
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
 * 底部调节面板（稿子 `.fontpanel`）：card 底、上角 24、最小高 244，开关在上、滑块贴底。
 *
 * 稿子里它是**通栏且贴底**的；这里挂在 [ScreenScaffold] 的页脚槽上，只能拿到壳的 18dp
 * 左右留白，所以是一个内缩的卡片（汇报里记为偏差）。
 */
@Composable
private fun FontSizePanel(
    follow: Boolean,
    step: Int,
    count: Int,
    label: String,
    enabled: Boolean,
    onToggleFollow: (Boolean) -> Unit,
    onStep: (Int) -> Unit,
    onStepFinished: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 244.dp)
            .clip(DsShapes.sheet)
            .background(dsColors.card)
            .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DsText(
                text = tr(R.string.android_follow_system),
                modifier = Modifier.weight(1f),
                style = DsType.row,
                color = dsColors.text,
            )
            PreferenceSwitch(
                checked = follow,
                enabled = enabled,
                onChange = onToggleFollow,
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            FontSizeSliderLabels(step = step, count = count, label = label)
            // 轨道区高 44（触控面），轨道画在正中；24 的视觉间距由 4 + 半高一并算上。
            Spacer(modifier = Modifier.height(4.dp))
            FontSizeSliderTrack(
                step = step,
                count = count,
                enabled = !follow && enabled,
                onChange = onStep,
                onChangeFinished = onStepFinished,
            )
        }
    }
}

/**
 * 滑块上方的三个标签（`.slider-labels`）：左侧小 A、右侧大 A、当前档位名跟着滑块走。
 *
 * 档位名按当前档位比例水平居中在滑块正上方（稿子 `left: 25%` 是示例值），
 * 用一个与轨道等宽的 Box + 偏移放置，文字长度变化时也不换行。
 */
@Composable
private fun FontSizeSliderLabels(step: Int, count: Int, label: String) {
    val fraction = if (count > 1) step.toFloat() / (count - 1) else 0f
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp),
    ) {
        val width = maxWidth
        DsText(
            text = "A",
            modifier = Modifier.align(Alignment.BottomStart),
            style = DsType.caption,
            color = dsColors.text,
        )
        DsText(
            text = "A",
            modifier = Modifier.align(Alignment.BottomEnd),
            style = DsType.row,
            color = dsColors.text,
        )
        DsText(
            text = label,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(x = width * fraction - width / 2)
                .width(width),
            style = DsType.caption,
            color = dsColors.text2,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/**
 * 五档滑块（`.slider-track` + `.tick` + `.thumb`）：4 高轨道、5 个刻度、26 圆钮。
 *
 * 交互与 M3 `Slider` 一致（点哪跳哪、拖动跟手、松手才落库），只是外观按稿子重画；
 * 拖动结束才回调 `onChangeFinished`，避免每一帧都写一次服务端偏好。
 */
@Composable
private fun FontSizeSliderTrack(
    step: Int,
    count: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
    onChangeFinished: () -> Unit,
) {
    val fraction = if (count > 1) step.toFloat() / (count - 1) else 0f
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .then(
                if (!enabled) {
                    Modifier
                } else {
                    Modifier.pointerInput(count) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            fun jump(x: Float) {
                                val f = (x / size.width).coerceIn(0f, 1f)
                                onChange((f * (count - 1)).roundToInt())
                            }
                            jump(down.position.x)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                jump(change.position.x)
                                change.consume()
                                if (!change.pressed) break
                            }
                            onChangeFinished()
                        }
                    }
                },
            ),
    ) {
        val width = maxWidth
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(4.dp)
                .clip(DsShapes.pill)
                .background(dsColors.track),
        )
        repeat(count) { i ->
            val f = if (count > 1) i.toFloat() / (count - 1) else 0f
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = width * f - 0.75.dp)
                    .size(width = 1.5.dp, height = 12.dp)
                    .background(dsColors.tick),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = width * fraction - 13.dp)
                .size(26.dp)
                .then(if (LocalDarkTheme.current) Modifier else Modifier.shadow(2.dp, CircleShape))
                .clip(CircleShape)
                .background(dsColors.card),
        )
    }
}

/**
 * 稿子 `.switch`：51×31 胶囊、27 圆钮、开是 brand 绿、关是 line 灰。
 *
 * M3 的 `Switch` 是 52×32 且配色走 Material 主题，所以这里按 token 重画一个；
 * 只有 34 一屏用（组内一次性小件）。
 */
@Composable
private fun PreferenceSwitch(
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val knobX by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        label = "preference-switch-knob",
    )
    Box(
        modifier = Modifier
            .size(width = 51.dp, height = 31.dp)
            .clip(DsShapes.pill)
            .background(if (checked) dsColors.green else dsColors.line)
            .then(
                if (enabled) {
                    Modifier.clickableNoIndication { onChange(!checked) }
                } else {
                    Modifier
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobX, y = 2.dp)
                .size(27.dp)
                .then(if (LocalDarkTheme.current) Modifier else Modifier.shadow(2.dp, CircleShape))
                .clip(CircleShape)
                .background(dsColors.onBrand),
        )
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
        PreferenceChoiceDialog(
            title = stringResource(R.string.android_appearance),
            working = working,
            error = error,
            onConfirm = ::save,
            onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
        ) {
            DsChoiceRow(
                label = stringResource(R.string.android_follow_system),
                selected = choice == "system",
                onSelect = { choice = "system" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
            DsChoiceRow(
                label = stringResource(R.string.avatar_menu_settings_dialog_theme_select_light_option),
                selected = choice == "light",
                onSelect = { choice = "light" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
            DsChoiceRow(
                label = stringResource(R.string.avatar_menu_settings_dialog_theme_select_dark_option),
                selected = choice == "dark",
                onSelect = { choice = "dark" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
        }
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
        PreferenceChoiceDialog(
            title = stringResource(R.string.settings_locale_preference),
            icon = R.drawable.ds_globe_line,
            working = working,
            error = error,
            onConfirm = ::save,
            onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
        ) {
            DsChoiceRow(
                label = stringResource(R.string.android_follow_system),
                selected = choice == "system",
                onSelect = { choice = "system" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
            DsChoiceRow(
                label = stringResource(R.string.android_language_zh),
                selected = choice == "zh-CN",
                onSelect = { choice = "zh-CN" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
            DsChoiceRow(
                label = "English",
                selected = choice == "en-US",
                onSelect = { choice = "en-US" },
                enabled = !working,
                rowHeight = DsDimens.choiceRow,
                paddingH = 22.dp,
            )
        }
    }
}

/**
 * 35/36 的居中单选弹窗（稿子 `.modal` + `.modal-list`/`.modal-option`/`.modal-confirm`）：
 * 可选圆图标 + 标题 + 分隔线 + 选项列表 + 整行确认。
 *
 * 稿子没有「取消」行：取消走遮罩点击与系统返回（与 [DsConfirmDialog] 同一套语义，
 * 遮罩铺满全屏）。选项行用共享的 [DsChoiceRow]（52 高；稿子 56，差 4dp 属 Compose 侧取整）。
 * 只有 35/36 两屏用，是组内一次性弹窗，所以留在本文件。
 */
@Composable
private fun PreferenceChoiceDialog(
    title: String,
    working: Boolean,
    error: UiText?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    @DrawableRes icon: Int? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    DsModalDialog(
        onDismissRequest = onDismiss,
        dismissEnabled = !working,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(dsColors.scrim)
                .clickable(enabled = !working, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .width(DsDimens.modalWidth)
                    .clip(DsShapes.modal)
                    .background(dsColors.card)
                    .clickable(enabled = false, onClick = {}),
            ) {
                if (icon != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        DsIcon(icon = icon, contentDescription = null, size = 26.dp, tint = dsColors.text)
                    }
                }
                DsText(
                    text = title,
                    // 同 DsConfirmDialog：块级居中要 fillMaxWidth，否则 wrap 宽度的 textAlign 不生效。
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 20.dp,
                            end = 20.dp,
                            top = if (icon != null) 8.dp else 22.dp,
                        ),
                    style = DsType.modalTitle,
                    color = dsColors.text,
                    textAlign = TextAlign.Center,
                )
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    // `.modal-list` 的顶部分隔线。
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(dsColors.divider),
                    )
                    content()
                }
                if (error != null) {
                    DsFormMessage(
                        text = error.text(),
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                        tone = DsMessageTone.Error,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(dsColors.divider),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DsDimens.modalAction)
                        .clickable(enabled = !working, onClick = onConfirm),
                    contentAlignment = Alignment.Center,
                ) {
                    DsText(
                        text = stringResource(R.string.android_confirm),
                        style = DsType.modalAction,
                        color = if (working) dsColors.brand.copy(alpha = 0.4f) else dsColors.brand,
                    )
                }
            }
        }
    }
}
