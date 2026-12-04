package com.elegantgx.deepseek.ui.components

import android.view.ContextThemeWrapper
import android.view.ViewParent
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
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

/**
 * 主按钮：48 高、12 圆角、brand 底白字（稿子 `.btn-primary`）。
 *
 * 整宽按钮在稿子里是 `.btn-block`（胶囊）：调用方传 `shape = DsShapes.pill`；
 * 状态卡里的并排按钮不带 `.btn-block`，保持 12 圆角。禁用态照 `.btn-primary.is-disabled`：
 * 品牌底压到 45% 透明度（整钮一起变淡，不是只换底色）。
 */
@Composable
fun DsPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DsDimens.buttonPrimary,
    shape: Shape = DsShapes.button,
    textStyle: androidx.compose.ui.text.TextStyle = DsType.buttonPrimary,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(if (enabled) dsColors.brand else dsColors.brand.copy(alpha = 0.45f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = textStyle,
            color = if (enabled) dsColors.onBrand else dsColors.onBrand.copy(alpha = 0.45f),
        )
    }
}

/** 次要按钮：44 高、fill 底（稿子 `.btn-secondary`）。禁用态是 `.btn.is-disabled`：fill 底 + ink-3 字。 */
@Composable
fun DsSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DsDimens.button,
    shape: Shape = DsShapes.button,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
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

/** 描边按钮：44 高、1px 边框（稿子 `.btn-ghost`）。整宽时由调用方传胶囊形与 46 高。 */
@Composable
fun DsGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = DsDimens.button,
    shape: Shape = DsShapes.button,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .border(1.dp, dsColors.border, shape)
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
    height: Dp = DsDimens.button,
    shape: Shape = DsShapes.button,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .border(1.dp, dsColors.danger.copy(alpha = 0.4f), shape)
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
    /** 框内右侧的附加内容（例如连接中的转圈）；不占输入文字的位置。 */
    trailing: (@Composable () -> Unit)? = null,
    /** 连接中：用品牌色描边把「正在处理」画在框本身上，而不是另起一行。 */
    highlight: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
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
                // 稿子 `.field.is-error`：1.5px 危险色内描边（不是把底色改成红色）。
                // 连接中则用品牌色描边，让「正在处理」长在输入框轮廓上。
                .then(
                    when {
                        error != null -> Modifier.border(1.5.dp, dsColors.danger, DsShapes.button)
                        highlight -> Modifier.border(1.5.dp, dsColors.brand, DsShapes.button)
                        else -> Modifier
                    },
                )
                // 点框内任意位置（左右留白、上下留白也算）都应该进入输入态：
                // 输入框本身只占文字那一块，剩下的区域交给这一层把焦点要回来。
                .then(
                    if (enabled && !readOnly) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) { focusRequester.requestFocus() }
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = value,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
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
                if (trailing != null) trailing()
            }
        }
        // 15 的错误渲染是「普通说明 + 红色原因」两行都在，不是二选一。
        if (hint != null) {
            DsText(
                text = hint,
                modifier = Modifier.padding(top = 8.dp),
                style = DsType.fieldHint,
                color = dsColors.text3,
            )
        }
        if (error != null) {
            DsText(
                text = error,
                modifier = Modifier.padding(top = 8.dp),
                style = DsType.fieldHint,
                color = dsColors.danger,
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
    val focusRequester = remember { FocusRequester() }
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.pillField)
            .clip(DsShapes.pill)
            // 稿子 `.pill-field.is-error`：底色仍是 fill-2，只加一圈 1.5px 危险色描边。
            .background(dsColors.fill2)
            .then(if (error) Modifier.border(1.5.dp, dsColors.danger, DsShapes.pill) else Modifier)
            // 同 [DsField]：胶囊里的空白区域也要能把焦点要回来，不能只点得中文字/光标。
            .then(
                if (enabled) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                    ) { focusRequester.requestFocus() }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            // 密码点不再单独缩字号：11sp 的文本样式会把光标也一起变小、顶到行上沿
            //（真机上「密码框光标偏上」）。光标位置正确优先，点的大小保持输入字号。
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
 * 居中弹窗的窗口层（稿子的 `.scrim` + `.modal`）。35/36/47 与所有确认框都走这里。
 *
 * 两件事必须在这一层做掉，否则弹窗一定不像稿子：
 * - 平台 `Dialog` 会按主题的 `backgroundDimAmount` 再压一层暗（系统默认 0.6），
 *   与稿子 `.scrim` 的 32% 叠起来会把下面那页压成近黑。窗口主题 [R.style.DsDialogWindowTheme]
 *   把窗口暗度设成 0（在窗口创建时就生效，不会先闪一帧暗底），遮罩只留调用方画的那一层。
 * - 默认 `decorFitsSystemWindows = true` 会把内容缩到系统栏以内，遮罩盖不住状态栏；
 *   稿子的遮罩是整屏的，所以关掉它，并把窗口显式铺满。
 *
 * 窗口本身拿不到 `Dialog` 对象，但 Compose 的 `DialogLayout` 实现了 [DialogWindowProvider]，
 * 从内容 view 往上找一层就能拿到它持有的窗口。
 */
@Composable
fun DsModalDialog(
    onDismissRequest: () -> Unit,
    dismissEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // Dialog 的窗口主题取自创建它的 Context：换成一个带 backgroundDimAmount = 0 的窗口主题。
    val dialogContext = remember(context) {
        ContextThemeWrapper(context, R.style.DsDialogWindowTheme)
    }
    CompositionLocalProvider(LocalContext provides dialogContext) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { if (dismissEnabled) onDismissRequest() },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val view = LocalView.current
            LaunchedEffect(view) {
                var parent: ViewParent? = view.parent
                while (parent != null) {
                    if (parent is DialogWindowProvider) {
                        // 兜底再清一次暗度（窗口主题已经给了 0），并把窗口铺满：
                        // 高度默认是 WRAP_CONTENT，靠内容撑，某些系统版本会留一条没压暗的底边。
                        parent.window.apply {
                            setDimAmount(0f)
                            setLayout(
                                WindowManager.LayoutParams.MATCH_PARENT,
                                WindowManager.LayoutParams.MATCH_PARENT,
                            )
                        }
                        break
                    }
                    parent = parent.parent
                }
            }
            content()
        }
    }
}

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
                DsText(
                    text = title,
                    // 必须 fillMaxWidth：`DsText` 默认按内容宽度排版，只写 textAlign=Center 时
                    // 文本块还是从左边开始（稿子 `.modal-title` 的 `text-align: center` 是块级居中）。
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 22.dp),
                    style = DsType.modalTitle,
                    color = dsColors.text,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                if (body != null) {
                    DsText(
                        text = body,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 20.dp),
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                        style = DsType.caption,
                        color = dsColors.danger,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(dsColors.divider),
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
                            .background(dsColors.divider),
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
    /** 稿子 `.settings-row.is-muted`：整行弱化（22 行「新建备份」在服务运行时）。 */
    muted: Boolean = false,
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
                    muted || !enabled -> dsColors.caption
                    else -> dsColors.text
                },
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            DsText(
                text = title,
                style = DsType.row,
                color = when {
                    danger -> dsColors.danger
                    muted || !enabled -> dsColors.caption
                    else -> dsColors.text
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
                // 稿子 `.s-value.is-mono` 是 12.5 等宽（不是 12 的小号等宽）。
                style = if (monoValue) DsType.mono else DsType.rowValue,
                color = if (muted) dsColors.caption else dsColors.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null && showChevron) {
            DsIcon(
                icon = R.drawable.ds_chevron_line,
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
    // 稿子 `.radio`：22 外径、1.5 描边；选中换成 2 的品牌色描边，中间另有 10 的品牌色圆点
    //（不是把描边加粗成实心环——那样孔会小一圈，和稿子的间距不一样）。
    val outline = when {
        !enabled -> dsColors.ring.copy(alpha = 0.5f)
        selected -> dsColors.brand
        else -> dsColors.ring
    }
    Box(
        modifier = Modifier
            .size(22.dp)
            .border(width = if (selected) 2.dp else 1.5.dp, color = outline, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dsColors.brand.copy(alpha = if (enabled) 1f else 0.5f)),
            )
        }
    }
}

/** 单选项：22 圆环 + 标题（稿子的 `.radio`）。需要图标/双行的单选行走 [DsSettingsRow] + [DsRadioMark]。 */
@Composable
fun DsChoiceRow(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
    enabled: Boolean = true,
    rowHeight: Dp = DsDimens.settingsRow,
    paddingH: Dp = 17.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect)
            .padding(horizontal = paddingH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DsRadioMark(selected = selected, enabled = enabled)
        DsText(
            text = label,
            style = DsType.row,
            // 稿子 `.modal-option` 的选项字一律是 --text（选中只靠左侧圆环区分）。
            color = dsColors.text,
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
        DsPillTone.Neutral -> dsColors.fill to dsColors.text3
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
    /** 与上一块的距离：壳的内容列已给 12，默认再补 12 = 稿子的 24；卡内调用传 24。 */
    topPadding: Dp = 12.dp,
) {
    val color = when (tone) {
        DsMessageTone.Error -> dsColors.danger
        DsMessageTone.Success -> dsColors.greenInk
        DsMessageTone.Note -> dsColors.text3
    }
    Row(
        modifier = modifier.padding(start = 17.dp, top = topPadding),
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

// ---------- 初始化步骤卡 / 准备事项 ----------

/** 初始化步骤的状态；四态与稿子 `.step.is-*` 一一对应。进行中（Current）画转圈，不是数字。 */
enum class DsStepState { Done, Current, Pending, Failed }

data class DsStep(val label: String, val state: DsStepState)

/**
 * 稿子 `.settings-card.steps-card` 的静态版：白卡 16 圆角、上下 10 内边距；每行 56 高，
 * 左侧 22 圆标（完成绿底对勾 / 进行中绿描边转圈 / 待办灰描边数字 / 失败红底叉），
 * 圆标之间 2×34 的竖线。状态变化时圆标交叉淡入、绿色竖线平滑长过去。
 */
@Composable
fun DsStepsCard(steps: List<DsStep>, modifier: Modifier = Modifier) {
    val lineFractions = steps.indices.map { index ->
        animateFloatAsState(
            targetValue = if (steps[index].state == DsStepState.Done) 1f else 0f,
            animationSpec = tween(durationMillis = 360),
            label = "step-line-$index",
        ).value
    }
    StepsCardContent(steps = steps, lineFractions = lineFractions, modifier = modifier)
}

/**
 * 04 的「按进度播放」版：`progress` 以「步骤数」为单位（0f..labels.size）连续推进，
 * 绿色竖线随进度平滑长到下一步，到整数时当前步变对钩、下一步开始转圈。
 * 调用方用 `Animatable` 匀速推进，所以是连续的移动，不是一格一格跳。
 */
@Composable
fun DsStepsProgressCard(
    labels: List<String>,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val steps = labels.mapIndexed { index, label ->
        DsStep(
            label = label,
            state = when {
                progress >= index + 1 -> DsStepState.Done
                progress >= index -> DsStepState.Current
                else -> DsStepState.Pending
            },
        )
    }
    val lineFractions = labels.indices.map { index ->
        (progress - index).coerceIn(0f, 1f)
    }
    StepsCardContent(steps = steps, lineFractions = lineFractions, modifier = modifier)
}

@Composable
private fun StepsCardContent(
    steps: List<DsStep>,
    lineFractions: List<Float>,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(DsShapes.card)
            .background(dsColors.card)
            .padding(vertical = 10.dp),
    ) {
        steps.forEachIndexed { index, step ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DsDimens.stepRow),
            ) {
                if (index < steps.lastIndex) {
                    // 灰色底线 + 绿色进度线：绿色那段从顶部往下长，视觉上就是「移动到下一步」。
                    Box(
                        modifier = Modifier
                            .offset(x = 27.dp, y = 39.dp)
                            .size(width = 2.dp, height = 34.dp)
                            .background(dsColors.line),
                    )
                    val fraction = lineFractions.getOrElse(index) { 0f }
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .offset(x = 27.dp, y = 39.dp)
                                .size(width = 2.dp, height = 34.dp * fraction)
                                .background(dsColors.green),
                        )
                    }
                }
                Row(
                    // 必须撑满整行再居中：只按内容高度的话 Row 贴在 Box 顶部，
                    // 圆标会比按 56 高算出来的竖线起点高 17dp（真机上就是「竖线完全错位」）。
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DsDimens.stepRow)
                        .padding(horizontal = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    StepMark(index = index, state = step.state)
                    DsText(
                        text = step.label,
                        style = DsType.row,
                        color = when (step.state) {
                            DsStepState.Failed -> dsColors.danger
                            DsStepState.Pending -> dsColors.text3
                            else -> dsColors.text
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepMark(index: Int, state: DsStepState) {
    // 圆标的底色/描边和内容都做平滑过渡：转圈 → 对钩不是硬切。
    val markBackground by animateColorAsState(
        targetValue = when (state) {
            DsStepState.Done -> dsColors.green
            DsStepState.Failed -> dsColors.danger
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 220),
        label = "step-mark-bg-$index",
    )
    val markBorder by animateColorAsState(
        targetValue = when (state) {
            DsStepState.Current -> dsColors.green
            DsStepState.Pending -> dsColors.pendingLine
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 220),
        label = "step-mark-border-$index",
    )
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(markBackground)
            .border(width = 1.5.dp, color = markBorder, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = state,
            animationSpec = tween(durationMillis = 200),
            label = "step-mark-$index",
        ) { current ->
            when (current) {
                DsStepState.Done -> DsIcon(
                    icon = R.drawable.ds_check,
                    contentDescription = null,
                    size = 12.dp,
                    tint = dsColors.onBrand,
                )
                DsStepState.Failed -> DsIcon(
                    icon = R.drawable.ds_x,
                    contentDescription = null,
                    size = 12.dp,
                    tint = dsColors.onBrand,
                )
                DsStepState.Current -> DsSpinner(size = 13.dp, color = dsColors.green)
                DsStepState.Pending -> DsText(
                    text = (index + 1).toString(),
                    style = DsType.small.copy(lineHeight = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = dsColors.caption,
                )
            }
        }
    }
}

/**
 * 稿子 `.prep-row`（14 的「需要准备」）：52 高、左右 16、5dp 灰点 + 16/22 正文。
 * 不是可点的设置行，所以不使用 [DsSettingsRow]。
 */
@Composable
fun DsPrepRow(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(DsDimens.prepRow)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dsColors.dotMute),
        )
        DsText(
            text = text,
            style = DsType.row.copy(fontSize = 16.sp, lineHeight = 22.sp),
            color = dsColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
