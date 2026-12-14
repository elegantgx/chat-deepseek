package com.elegantgx.deepseek.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 自有设计系统的共享原语：只从 `ui/theme` 的 token 取颜色/字号/尺寸，不读 `MaterialTheme`；
 * 行为（点击、ripple、滚动、文本选择）交给 Compose/系统。
 */

@Composable
fun DsText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = DsType.body,
    color: Color = dsColors.text,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(
            color = color,
            textAlign = textAlign ?: style.textAlign,
        ),
        maxLines = maxLines,
        overflow = overflow,
    )
}

@Composable
fun DsIcon(
    @DrawableRes icon: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = dsColors.text,
) {
    Image(
        painter = painterResource(icon),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
fun DsIconButton(
    onClick: () -> Unit,
    @DrawableRes icon: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonSize: Dp = DsDimens.iconButton,
    iconSize: Dp = 24.dp,
    tint: Color = dsColors.text,
) {
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsIcon(
            icon = icon,
            contentDescription = contentDescription,
            size = iconSize,
            tint = if (enabled) tint else tint.copy(alpha = 0.38f),
        )
    }
}

/**
 * 聊天顶栏：62dp，左侧抽屉、中间单行标题、右侧动作；比稿子的 66dp 略低。
 * 返回类页面用另一套 56dp 的返回栏，不和这里混。
 */
@Composable
fun DsTopBar(
    title: String,
    onMenu: () -> Unit,
    menuContentDescription: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(DsDimens.appbarHeight)
            .padding(start = 10.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DsIconButton(
            onClick = onMenu,
            icon = R.drawable.ds_menu,
            contentDescription = menuContentDescription,
            iconSize = 24.dp,
        )
        DsText(
            text = title,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            style = DsType.topBar,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = actions,
        )
    }
}

/**
 * 底部抽屉：24dp 顶角、32% 遮罩，内容自己定高度。
 * 默认 card 表面（39/42 共用）；费用估算需要「浅灰底 + 白卡片」的分层，所以底色可覆盖。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DsSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp? = null,
    containerColor: Color = dsColors.card,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = modifier,
        shape = DsShapes.sheet,
        containerColor = containerColor,
        contentColor = dsColors.text,
        tonalElevation = 0.dp,
        scrimColor = dsColors.scrim,
        dragHandle = null,
    ) {
        Box(
            modifier = if (height != null) {
                Modifier
                    .fillMaxWidth()
                    .height(height)
            } else {
                Modifier.fillMaxWidth()
            },
        ) {
            content()
        }
    }
}

/** 抽屉头：标题居中、右上 32dp 圆形 ✕；39/42 同一水平线（居中轴 31dp）。 */
@Composable
fun DsSheetHeader(
    title: String,
    onClose: () -> Unit,
    closeContentDescription: String,
) {
    // 稿子 `.src-head`：高 56、padding-top 6，标题在剩余 50dp 里居中（轴在 31dp）；
    // ✕ 是绝对定位的 32dp 圆，top 15、right 16，所以它和标题同轴，但只离屏幕右缘 16dp。
    // 以前把 48dp 的「给 ✕ 让位」内边距同时当成了 ✕ 的右边距，✕ 就偏进了 32dp。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(DsDimens.sheetHead)
            .padding(top = 6.dp),
    ) {
        DsText(
            text = title,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 48.dp),
            style = DsType.sheetTitle,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 16.dp)
                .size(DsDimens.sheetClose)
                .clip(CircleShape)
                .background(dsColors.fill)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            DsIcon(
                icon = R.drawable.ds_close,
                contentDescription = closeContentDescription,
                size = 14.dp,
                tint = dsColors.text2,
            )
        }
    }
}

/** 来源条：三个叠 6dp 的圆标 + 「N 个网页」，点开 42 总览。 */
@Composable
fun DsSourceBar(
    label: String,
    iconUrls: List<String?>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(DsDimens.sourceBar)
            .clip(DsShapes.pill)
            .border(1.dp, dsColors.border, DsShapes.pill)
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SourceDots(iconUrls)
        DsText(text = label, style = DsType.caption, color = dsColors.text2)
    }
}

@Composable
private fun SourceDots(iconUrls: List<String?>) {
    val urls = iconUrls.take(3)
    // 来源条只在实际有站点时被调用；空列表保留原来的三个默认圆点。
    val dots = if (urls.isEmpty()) List(3) { null } else urls
    val colors = listOf(dsColors.brandLine, dsColors.fill3, dsColors.dotMute)
    Box(
        modifier = Modifier
            .width(DsDimens.sourceDot + 10.dp * (dots.size - 1))
            .height(DsDimens.sourceDot),
    ) {
        dots.forEachIndexed { index, url ->
            Box(
                modifier = Modifier
                    .offset(x = (10 * index).dp)
                    .size(DsDimens.sourceDot)
                    .clip(CircleShape)
                    .background(colors[index % colors.size])
                    .border(1.5.dp, dsColors.bg, CircleShape),
            ) {
                SiteIcon(
                    url = url,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape),
                    fallback = {},
                )
            }
        }
    }
}

/** 输入卡的开关胶囊（深度思考 / 智能搜索）：34dp、18 圆角、开启时品牌淡底。 */
@Composable
fun DsChipToggle(
    label: String,
    @DrawableRes icon: Int,
    on: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(DsDimens.toggleHeight)
            .clip(DsShapes.pill)
            .background(if (on) dsColors.brandSoft else Color.Transparent)
            .border(
                1.dp,
                if (on) dsColors.brandLine else dsColors.border,
                DsShapes.pill,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = DsDimens.togglePadH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DsIcon(
            icon = icon,
            contentDescription = null,
            size = DsDimens.toggleIcon,
            tint = if (on) dsColors.brand else dsColors.text,
        )
        DsText(
            text = label,
            style = DsType.caption.copy(fontWeight = FontWeight.Medium),
            color = if (on) dsColors.brand else dsColors.text,
            maxLines = 1,
        )
    }
}

/** 28dp 的圆形发送/停止钮；流式中换成同尺寸方块的停止。 */
@Composable
fun DsSendButton(
    streaming: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val active = enabled
    Box(
        modifier = modifier
            .requiredSize(DsDimens.toolButton)
            .clip(CircleShape)
            .background(if (active) dsColors.brand else dsColors.brand.copy(alpha = 0.4f))
            .clickable(enabled = active, onClick = if (streaming) onStop else onSend),
        contentAlignment = Alignment.Center,
    ) {
        DsIcon(
            icon = if (streaming) R.drawable.ds_stop else R.drawable.ds_send,
            contentDescription = contentDescription,
            size = DsDimens.sendIcon,
            tint = dsColors.onBrand,
        )
    }
}

/** 输入卡右侧的「+」：展开来源时换成实心 ×；图标外径贴着发送圆。 */
@Composable
fun DsAddButton(
    open: Boolean,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .requiredSize(DsDimens.toolButton)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DsIcon(
            icon = if (open) R.drawable.ds_close_circle else R.drawable.ds_add_circle,
            contentDescription = contentDescription,
            size = DsDimens.addIcon,
            tint = dsColors.text.copy(alpha = if (enabled) 0.9f else 0.38f),
        )
    }
}

/** 输入卡下方的三块附件来源瓷砖：图标在上、文字在下，76dp 高、18 圆角。 */
@Composable
fun DsAttachmentTile(
    label: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(DsDimens.attachTileHeight)
            .clip(DsShapes.attachFile)
            .background(dsColors.fill)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        DsIcon(icon = icon, contentDescription = null, size = 24.dp)
        DsText(
            text = label,
            modifier = Modifier.padding(top = 8.dp),
            style = DsType.button,
            color = dsColors.text,
        )
    }
}

/** 等待首字的三个点；稿子只规定了「三个点」，节奏按 Web 的呼吸感。 */
@Composable
fun DsWaitDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "wait-dots")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "wait-dot-alpha",
    )
    Row(
        modifier = modifier.height(22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(3) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(dsColors.text3),
            )
        }
    }
}

/** 32dp outlined 小按钮：续写、设置里的小动作都用它（稿子 `.continue-btn`）。 */
@Composable
fun DsSmallOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(DsShapes.pill)
            .border(1.dp, dsColors.border, DsShapes.pill)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        DsText(
            text = text,
            style = DsType.caption.copy(fontWeight = FontWeight.Medium),
            color = if (enabled) dsColors.text else dsColors.text3,
        )
    }
}

/** 上传态的静态圆弧（稿子不假装在动）；进度感由文案承担。 */
@Composable
fun DsSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    color: Color = Color.White,
) {
    // 静态弧看不出「在转」：给 900ms 一圈的匀速旋转。旋转只失效绘制，不触发重组。
    val transition = rememberInfiniteTransition(label = "ds-spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ds-spinner-angle",
    )
    androidx.compose.foundation.Canvas(modifier.size(size).rotate(angle)) {
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 270f,
            useCenter = false,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            ),
        )
    }
}
