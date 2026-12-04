package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsField
import com.elegantgx.deepseek.ui.components.DsGhostButton
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 连接 / 管理 / 设置三组共用的页面壳（2026-12-02 换装）。
 *
 * 稿子的 `server-*` / `settings` / `account-*` 都是同一种骨架：浅灰页底、56dp 返回栏
 * （34dp 圆形返回钮 + 居中标题）、内容区 18dp 左右留白。聊天页不用这个壳（它有 66dp 的
 * 抽屉顶栏）。返回按钮**总是有**（01 和聊天的两个根除外）：一屏能进就必须能出；
 * 「栈空了怎么办」由状态机的 `back()` 回答，不在这里猜。
 */
@Composable
fun ScreenScaffold(
    title: String,
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
    subtitle: String? = null,
    back: Boolean = true,
    topActions: @Composable RowScope.() -> Unit = {},
    /**
     * 是否把 `ui.error` 画在内容区最顶部（默认）。连接组把失败原因画在出问题的卡下面，
     * 传 false 由屏自己内联，避免同一句红字出现两次或落在离现场很远的地方。
     */
    showError: Boolean = true,
    /** 贴底的自适应页脚（34 的字号调节面板）；通栏由页脚自己决定，壳不再加内缩。 */
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(dsColors.groupBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DsDimens.settingsAppbar)
                    .padding(horizontal = DsDimens.settingsPadH),
            ) {
                if (back) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(34.dp)
                            .clip(DsShapes.pill)
                            .background(dsColors.chipFill)
                            .then(
                                Modifier.clickableNoIndication { onEvent(UiEvent.Back) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        DsIcon(
                            icon = R.drawable.ds_back,
                            contentDescription = stringResource(R.string.android_back),
                            size = 18.dp,
                            tint = dsColors.text,
                        )
                    }
                }
                // 标题只占两个 34dp 圆钮之间的中列（稿子 `.settings-appbar` 的 `34px 1fr 34px`）：
                // 不限制宽度时，长标题会压到左侧返回钮上（许可全文页的长组件名就是这么撞上去的）。
                // 左右各留 34 + 8 的槽，居中轴仍然是屏幕中心；放不下就省略号，不再盖住返回键。
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = DsDimens.settingsAppbarSlot + 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DsText(
                        text = title,
                        modifier = Modifier.fillMaxWidth(),
                        style = DsType.pageTitle,
                        color = dsColors.text,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        DsText(
                            text = subtitle,
                            modifier = Modifier.fillMaxWidth(),
                            style = DsType.rowSub,
                            color = dsColors.text3,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    content = topActions,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = DsDimens.settingsPadH)
                    .padding(top = 2.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showError) ErrorText(ui.error)
                content()
            }
            if (footer != null) {
                footer()
            }
        }
    }
}

/** 没有返回栏的页面（01 启动页）用这个，忙碌与红字的画法和其他屏一致。 */
@Composable
fun PlainScreen(
    ui: UiState,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(dsColors.bg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ErrorText(ui.error)
            content()
        }
    }
}

@Composable
fun ErrorText(error: UiText?) {
    if (error == null) return
    DsText(
        text = error.text(),
        style = DsType.caption,
        color = dsColors.danger,
    )
}

/** 整宽的主动作。忙碌时一律禁用：多按一次只会在门口排队，反而看不出发生了什么。 */
@Composable
fun WideButton(
    text: String,
    ui: UiState,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // 整宽动作在稿子里都带 `.btn-block`（胶囊形）。
    DsPrimaryButton(
        text = text,
        onClick = onClick,
        enabled = enabled && ui.busy == Busy.None,
        shape = DsShapes.pill,
    )
}

@Composable
fun WideOutlinedButton(
    text: String,
    ui: UiState,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    DsGhostButton(
        text = text,
        onClick = onClick,
        enabled = enabled && ui.busy == Busy.None,
    )
}

/** 一块带标题与说明的白卡（稿子 `.card`）：02 的服务器入口、「事实」块都用它。 */
@Composable
fun SectionCard(
    title: String,
    detail: String? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DsShapes.card)
            .background(dsColors.card)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DsText(text = title, style = DsType.row, color = dsColors.text)
        if (detail != null) {
            DsText(text = detail, style = DsType.caption, color = dsColors.text3)
        }
        content()
    }
}

/**
 * 用户名 / 密码。密码只进 `remember`，不进 saved state——它没有跨进程重建的价值，
 * 只有被写进 Bundle 的风险。
 */
@Composable
fun CredentialFields(
    username: String,
    onUsername: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    ui: UiState,
) {
    DsField(
        value = username,
        onValueChange = onUsername,
        label = stringResource(R.string.login_username),
        enabled = ui.busy == Busy.None,
    )
    DsField(
        value = password,
        onValueChange = onPassword,
        label = stringResource(R.string.login_password),
        password = true,
        enabled = ui.busy == Busy.None,
        keyboardType = KeyboardType.Password,
    )
}

/** 返回钮这种「圆底图标按钮」不需要 ripple（稿子没有圆形按压反馈），这里统一关掉。 */
internal fun Modifier.clickableNoIndication(onClick: () -> Unit): Modifier =
    then(
        Modifier
            .clickable(
                interactionSource = androidx.compose.foundation.interaction.MutableInteractionSource(),
                indication = null,
                onClick = onClick,
            ),
    )
