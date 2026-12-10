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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 连接 / 管理 / 设置三组共用的页面壳：浅灰页底、56dp 返回栏（34dp 圆钮 + 居中标题）、
 * 内容区 18dp 留白。返回钮总是有（01 与聊天的两个根除外）；栈空由状态机的 back() 处理。
 */
@Composable
fun ScreenScaffold(
    title: String,
    ui: UiState,
    onEvent: (UiEvent) -> Unit,
    subtitle: String? = null,
    back: Boolean = true,
    topActions: @Composable RowScope.() -> Unit = {},
    /** 是否把 `ui.error` 画在内容区顶部；连接组传 false，把原因内联到出问题的卡下面。 */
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
                // 标题只占两个 34dp 圆钮之间的中列：不限宽时长标题会压到返回钮上；放不下就省略号。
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
                if (showError) DsFormMessage(text = ui.error?.text())
                content()
            }
            if (footer != null) {
                footer()
            }
        }
    }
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
