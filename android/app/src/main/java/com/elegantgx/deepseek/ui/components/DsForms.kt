package com.elegantgx.deepseek.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 连接 / 管理 / 设置三组共用的表单与控制件（2026-12-02 换装时从 `screens/SettingsWidgets.kt`
 * 提出来）。**只从 token 取尺寸/颜色；屏里不许再自造同类控件。**
 *
 * 尺寸对照 `docs/android/mockups/mockup.css`：
 * `.btn`（44 高、12 圆角）、`.btn-primary`（48）、`.field`（48、12 圆角、fill 底、13.5 等宽）、
 * `.pill-field`（56、28 圆角）、`.modal`（300 宽、20 圆角、底部 52 的按钮行）、
 * `.settings-appbar`（56）、`.settings-row`（52/64）、`.settings-card`（16 圆角）。
 */

// ---------- 按钮 ----------

/** 主按钮：48 高、12 圆角、brand 底白字（稿子 `.btn-primary`）。 */
@Composable
fun DsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: androidx.compose.ui.unit.Dp = DsDimens.buttonPrimary,
    shape: androidx.compose.ui.graphics.Shape = DsShapes.button,
    textStyle: androidx.compose.ui.text.TextStyle = DsType.buttonPrimary,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(if (enabled) dsColors.brand else dsColors.brand.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = textStyle,
            color = dsColors.onBrand,
        )
    }
}

/** 次要按钮：44 高、fill 底（稿子 `.btn-secondary`）。 */
@Composable
fun DsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.button)
            .clip(DsShapes.button)
            .background(dsColors.fill)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = DsType.button,
            color = if (enabled) dsColors.text else dsColors.text3,
        )
    }
}

/** 描边按钮：44 高、1px 边框（稿子 `.btn-ghost`）。 */
@Composable
fun DsGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.button)
            .clip(DsShapes.button)
            .border(1.dp, dsColors.border, DsShapes.button)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = DsType.button,
            color = if (enabled) dsColors.text else dsColors.text3,
        )
    }
}

/** 危险描边按钮：44 高、danger 半透明描边（稿子 `.btn-danger`）。 */
@Composable
fun DsDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.button)
            .clip(DsShapes.button)
            .border(1.dp, dsColors.danger.copy(alpha = 0.4f), DsShapes.button)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = DsType.button,
            color = if (enabled) dsColors.danger else dsColors.danger.copy(alpha = 0.4f),
        )
    }
}

// ---------- 输入 ----------

/**
 * 表单输入：48 高、12 圆角、fill 底；label 在框上方（13/18 text3），hint/error 在框下方。
 * 密码一律用 [PasswordVisualTransformation]，由调用方决定是否放进 saved state。
 */
@Composable
fun DsField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String? = null,
    placeholder: String? = null,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (label != null) {
            DsText(
                text = label,
                modifier = Modifier.padding(bottom = 8.dp),
                style = DsType.fieldLabel,
                color = dsColors.text3,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(DsDimens.field)
                .clip(DsShapes.button)
                .background(dsColors.fill)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                readOnly = readOnly,
                singleLine = true,
                textStyle = DsType.field.copy(
                    color = if (readOnly) dsColors.text3 else dsColors.text,
                ),
                cursorBrush = SolidColor(dsColors.brand),
                visualTransformation = if (password) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty() && placeholder != null) {
                            DsText(
                                text = placeholder,
                                style = DsType.fieldPlaceholder,
                                color = dsColors.caption,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        if (error != null) {
            DsText(
                text = error,
                modifier = Modifier.padding(top = 8.dp),
                style = DsType.fieldHint,
                color = dsColors.danger,
            )
        } else if (hint != null) {
            DsText(
                text = hint,
                modifier = Modifier.padding(top = 8.dp),
                style = DsType.fieldHint,
                color = dsColors.text3,
            )
        }
    }
}

/** 胶囊输入：56 高、28 圆角、fill2 底（稿子 `.pill-field`，登录/单输入页用）。 */
@Composable
fun DsPillField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String? = null,
    enabled: Boolean = true,
    error: Boolean = false,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.pillField)
            .clip(DsShapes.pill)
            .then(
                if (error) {
                    Modifier.background(dsColors.danger.copy(alpha = 0.08f))
                } else {
                    Modifier.background(dsColors.fill2)
                },
            )
            .then(if (error) Modifier.border(1.5.dp, dsColors.danger, DsShapes.pill) else Modifier)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = DsType.row.copy(color = dsColors.text),
            cursorBrush = SolidColor(dsColors.brand),
            visualTransformation = if (password) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder != null) {
                        DsText(
                            text = placeholder,
                            style = DsType.row,
                            color = dsColors.caption,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

// ---------- 弹窗 ----------

/**
 * 居中确认弹窗（稿子 `.modal`）：300 宽、20 圆角、标题 17/600、正文 14/21、
 * 底部 52 高的两钮、中间 1px 分隔线。[danger] 只改确认按钮颜色。
 */
@Composable
fun DsConfirmDialog(
    title: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    body: String? = null,
    dismissText: String = stringResource(R.string.cancel),
    danger: Boolean = false,
    working: Boolean = false,
    confirmEnabled: Boolean = true,
    error: String? = null,
    /** 标题与按钮之间的自定义内容（例如重命名框的输入框）。 */
    content: (@Composable () -> Unit)? = null,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (!working) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
        ),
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
                DsText(
                    text = title,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp),
                    style = DsType.modalTitle,
                    color = dsColors.text,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                if (body != null) {
                    DsText(
                        text = body,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 20.dp),
                        style = DsType.modalBody,
                        color = dsColors.text2,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                } else {
                    Spacer(Modifier.height(20.dp))
                }
                if (content != null) {
                    Box(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp)) {
                        content()
                    }
                }
                if (error != null) {
                    DsText(
                        text = error,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                        style = DsType.caption,
                        color = dsColors.danger,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(dsColors.borderSoft),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(DsDimens.modalAction)
                            .clickable(enabled = !working, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        DsText(
                            text = dismissText,
                            style = DsType.modalAction,
                            color = dsColors.text2,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(DsDimens.modalAction)
                            .background(dsColors.borderSoft),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(DsDimens.modalAction)
                            .clickable(enabled = !working && confirmEnabled, onClick = onConfirm),
                        contentAlignment = Alignment.Center,
                    ) {
                        DsText(
                            text = confirmText,
                            style = DsType.modalAction,
                            color = if (danger) dsColors.danger else dsColors.brand,
                        )
                    }
                }
            }
        }
    }
}

// ---------- 设置卡 / 行 / 分隔线 ----------

/** 一组带标题的设置卡：组标题 14/20 text3，卡 16 圆角、card 底（稿子 `.settings-group`）。 */
@Composable
fun DsSettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column {
        if (title != null) {
            DsText(
                text = title,
                modifier = Modifier.padding(start = 17.dp, bottom = 8.dp),
                style = DsType.sectionCaption,
                color = dsColors.text3,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(DsShapes.card)
                .background(dsColors.card),
        ) {
            content()
        }
    }
}

/**
 * 一行设置（稿子 `.settings-row`）：52 高（[doubleLine] 时 64）、左右 17、图标 22、
 * 标题 17/22、副标题 12/16 text3、右侧值 16/20 text3、chevron 18 caption。
 * [onClick] 为 null 时不画 chevron、不接收点击（纯展示行）。
 */
@Composable
fun DsSettingsRow(
    title: String,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    /** 非矢量图标槽（例如 13 字号行的「小 A 大 A」）；与 [icon] 二选一。 */
    leading: (@Composable () -> Unit)? = null,
    value: String? = null,
    monoValue: Boolean = false,
    valueMaxWidth: androidx.compose.ui.unit.Dp = if (monoValue) 180.dp else 168.dp,
    danger: Boolean = false,
    enabled: Boolean = true,
    /** 有动作但不画 chevron 的行（添加账户、新建备份、恢复/删除）；稿子里它们没有箭头。 */
    showChevron: Boolean = true,
    doubleLine: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (doubleLine) DsDimens.settingsRowDouble else DsDimens.settingsRow)
            .then(
                if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier,
            )
            .padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leading != null) {
            Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                leading()
            }
        } else if (icon != null) {
            DsIcon(
                icon = icon,
                contentDescription = null,
                size = 22.dp,
                tint = when {
                    danger -> dsColors.danger
                    enabled -> dsColors.text
                    else -> dsColors.text3
                },
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            DsText(
                text = title,
                style = DsType.row,
                color = when {
                    danger -> dsColors.danger
                    enabled -> dsColors.text
                    else -> dsColors.text3
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                DsText(
                    text = subtitle,
                    modifier = Modifier.padding(top = 1.dp),
                    style = DsType.rowSub,
                    color = dsColors.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (value != null) {
            DsText(
                text = value,
                modifier = Modifier.widthIn(max = valueMaxWidth),
                style = if (monoValue) DsType.monoSmall else DsType.rowValue,
                color = dsColors.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null && showChevron) {
            DsIcon(
                icon = R.drawable.ds_chevron_right,
                contentDescription = null,
                size = 18.dp,
                tint = dsColors.caption,
            )
        }
    }
}

/** 设置卡里的分隔线：1px、左右 17 内缩（最后一行下面不画）。 */
@Composable
fun DsSettingsDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 17.dp)
            .height(1.dp)
            .background(dsColors.borderSoft),
    )
}

// ---------- 单选 / 状态胶囊 ----------

/**
 * 单选标记：22dp 圆环，未选 2dp ring，选中是 6dp 的 brand 环（内孔 10）。
 * 设置行的 `trailing = { DsRadioMark(selected) }` 与 [DsChoiceRow] 必须用这同一份视觉。
 */
@Composable
fun DsRadioMark(selected: Boolean, enabled: Boolean = true) {
    Box(
        modifier = Modifier
            .size(22.dp)
            .border(
                width = if (selected) 6.dp else 2.dp,
                color = when {
                    !enabled -> dsColors.ring.copy(alpha = 0.5f)
                    selected -> dsColors.brand
                    else -> dsColors.ring
                },
                shape = CircleShape,
            ),
    )
}

/** 单选项：22 圆环 + 标题（稿子的 `.radio`）。需要图标/双行的单选行走 [DsSettingsRow] + [DsRadioMark]。 */
@Composable
fun DsChoiceRow(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(DsDimens.settingsRow)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(horizontal = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DsRadioMark(selected = selected, enabled = enabled)
        DsText(
            text = label,
            style = DsType.row,
            color = if (selected) dsColors.text else dsColors.text2,
        )
    }
}

/** 状态胶囊（稿子 `.pill`）：24 高、12sp；[tone] 决定底色/字色。 */
@Composable
fun DsPill(
    text: String,
    modifier: Modifier = Modifier,
    tone: DsPillTone = DsPillTone.Neutral,
) {
    val (bg, fg) = when (tone) {
        DsPillTone.Brand -> dsColors.brandSoft to dsColors.brand
        DsPillTone.Neutral -> dsColors.fill to dsColors.text2
        DsPillTone.Success -> dsColors.green.copy(alpha = 0.12f) to dsColors.green
        DsPillTone.Danger -> dsColors.danger.copy(alpha = 0.10f) to dsColors.danger
    }
    Box(
        modifier = modifier
            .height(DsDimens.pill)
            .clip(DsShapes.pill)
            .background(bg)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        DsText(text = text, style = DsType.pill, color = fg)
    }
}

enum class DsPillTone { Brand, Neutral, Success, Danger }

// ---------- 小工具 ----------

/** 同屏提示（操作级）：红色错误、绿色成功、灰色说明。 */
@Composable
fun DsFormMessage(
    text: String?,
    modifier: Modifier = Modifier,
    tone: DsMessageTone = DsMessageTone.Error,
) {
    if (text == null) return
    DsText(
        text = text,
        modifier = modifier.fillMaxWidth(),
        style = DsType.caption,
        color = when (tone) {
            DsMessageTone.Error -> dsColors.danger
            DsMessageTone.Success -> dsColors.greenInk
            DsMessageTone.Note -> dsColors.text3
        },
    )
}

enum class DsMessageTone { Error, Success, Note }

/** 默认的「等待 / 空」提示：小号 caption 灰字，居中或左对齐由调用方决定。 */
@Composable
fun DsPlaceholder(text: String, modifier: Modifier = Modifier) {
    DsText(
        text = text,
        modifier = modifier,
        style = DsType.caption,
        color = dsColors.text3,
    )
}

/**
 * 表单白卡（稿子 `.form-card`）：16 圆角、card 底、16 内边距，内部字段间距由调用方控制。
 * 用在 14/16/26 这类「字段 + 提交」的页面；带标题的说明卡用 `screens/ScreenScaffold.kt` 的 SectionCard。
 */
@Composable
fun DsFormCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(DsShapes.card)
            .background(dsColors.card)
            .padding(16.dp),
        content = content,
    )
}

/**
 * 说明行（稿子 `.loop-note`）：12/18、text3、左缩进 17、上边距 24。
 * [tone]：Note 普通说明、Danger 失败原因（危险色）、Success 通过（绿色 + 16dp 对勾）。
 */
@Composable
fun DsNote(
    text: String,
    modifier: Modifier = Modifier,
    tone: DsMessageTone = DsMessageTone.Note,
) {
    val color = when (tone) {
        DsMessageTone.Error -> dsColors.danger
        DsMessageTone.Success -> dsColors.greenInk
        DsMessageTone.Note -> dsColors.text3
    }
    Row(
        modifier = modifier.padding(start = 17.dp, top = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (tone == DsMessageTone.Success) {
            DsIcon(
                icon = R.drawable.ds_check,
                contentDescription = null,
                size = 16.dp,
                tint = dsColors.greenInk,
            )
        }
        DsText(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = DsType.small,
            color = color,
        )
    }
}

/** 计数/状态徽标（稿子 `.badge`）：20 高、8 圆角、brand-soft 底、brand 字 11/20 Medium。 */
@Composable
fun DsBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .height(20.dp)
            .clip(DsShapes.badge)
            .background(dsColors.brandSoft)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        DsText(text = text, style = DsType.badge, color = dsColors.brand)
    }
}
