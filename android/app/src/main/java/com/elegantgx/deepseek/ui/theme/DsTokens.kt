package com.elegantgx.deepseek.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 自有设计系统的原始 token，**唯一事实源**是 `docs/android/mockups/mockup.css`。
 *
 * 这里刻意只放稿子里出现的色值，不映射 Material3 的语义角色（primary/surfaceVariant…）：
 * 稿子用的是 `--bg`/`--text-2`/`--brand-soft` 这类原始 token，M3 的槽位对不齐，
 * 硬映射会得到「颜色对了但控件还是 Material 味」的第二套事实源。
 *
 * 明暗两套同名 token 由 [DeepseekTheme][com.elegantgx.deepseek.ui.DeepseekTheme] 切换；
 * 需要区分明暗的地方读 `LocalDarkTheme`（代码块、Mermaid 仍照 Web 的主题表）。
 */
@Immutable
data class DsColors(
    val bg: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val caption: Color,
    val brand: Color,
    val brandSoft: Color,
    val brandLine: Color,
    val border: Color,
    val borderSoft: Color,
    /** 弹窗/选项卡里的 1px 分隔线：稿子 `.modal-actions`/`.modal-list` 的 rgba(0,0,0,.08)。 */
    val divider: Color,
    val danger: Color,
    val green: Color,
    val fill: Color,
    val fill2: Color,
    val fill3: Color,
    val chipFill: Color,
    val line: Color,
    val ring: Color,
    val track: Color,
    val tick: Color,
    val dotMute: Color,
    val greenInk: Color,
    val pendingLine: Color,
    val groupBg: Color,
    val card: Color,
    val bubble: Color,
    /** 品牌色底上的字（发送钮、主按钮）。 */
    val onBrand: Color,
    /** 弹层遮罩：稿子 `.scrim` = rgba(0,0,0,.32)。 */
    val scrim: Color,
    /** 大图查看器固定黑底，不跟明暗主题。 */
    val viewerBg: Color,
    /** 40/41 录音浮层：白色提示、白色波形、取消态的珊瑚红。 */
    val holdHint: Color,
    val holdWave: Color,
    val cancelHint: Color,
    val cancelWave: Color,
) {
    companion object {
        /** 浅色：`mockup.css` 的 `:root`。 */
        val Light = DsColors(
            bg = Color(0xFFFFFFFF),
            text = Color(0xFF0F1115),
            text2 = Color(0xFF61666B),
            text3 = Color(0xFF81858C),
            caption = Color(0xFFADB2B8),
            brand = Color(0xFF3964FE),
            brandSoft = Color(0xFFEDF3FE),
            brandLine = Color(0xFFB7C8FE),
            border = Color(0x1A000000),
            borderSoft = Color(0x0A000000),
            divider = Color(0x14000000),
            danger = Color(0xFFEC1313),
            green = Color(0xFF22C55E),
            fill = Color(0xFFF1F2F4),
            fill2 = Color(0xFFF5F5F5),
            fill3 = Color(0xFFECEEF1),
            chipFill = Color(0xFFEDEDEF),
            line = Color(0xFFE3E3E8),
            ring = Color(0xFFC6C6CC),
            track = Color(0xFFE0E0E5),
            tick = Color(0xFFD2D2D8),
            dotMute = Color(0xFFC2C2C7),
            greenInk = Color(0xFF15803D),
            pendingLine = Color(0xFFD8D8DD),
            groupBg = Color(0xFFF7F8FA),
            card = Color(0xFFFFFFFF),
            bubble = Color(0xFFEDF3FE),
            onBrand = Color.White,
            scrim = Color(0x52000000),
            viewerBg = Color.Black,
            holdHint = Color(0xFAFFFFFF),
            holdWave = Color(0xE0FFFFFF),
            cancelHint = Color(0xFFED7170),
            cancelWave = Color(0xF2EA5A56),
        )

        /** 深色：`mockup.css` 的 `prefers-color-scheme: dark` 覆盖表。 */
        val Dark = DsColors(
            bg = Color(0xFF151517),
            text = Color(0xFFF9FAFB),
            text2 = Color(0xFFCFD3D6),
            text3 = Color(0xFFADB2B8),
            caption = Color(0xFF81858C),
            brand = Color(0xFF5686FE),
            brandSoft = Color(0xFF283142),
            brandLine = Color(0xFF34415B),
            border = Color(0x1FFFFFFF),
            borderSoft = Color(0x0FFFFFFF),
            // 稿子在暗色块里没有覆盖这条线，仍是硬编码的黑 8%（在深色卡上是更暗的一线）。
            divider = Color(0x14000000),
            danger = Color(0xFFF25A5A),
            green = Color(0xFF22C55E),
            fill = Color(0xFF353638),
            fill2 = Color(0xFF353638),
            fill3 = Color(0xFF3A3B3F),
            chipFill = Color(0xFF3A3B3F),
            line = Color(0xFF3D3E42),
            ring = Color(0xFF55585F),
            track = Color(0xFF3A3B3F),
            tick = Color(0xFF55585F),
            dotMute = Color(0xFF5A5D63),
            greenInk = Color(0xFF4ED17E),
            pendingLine = Color(0xFF3D3E42),
            groupBg = Color(0xFF151517),
            card = Color(0xFF2C2C2E),
            bubble = Color(0xFF283142),
            onBrand = Color.White,
            scrim = Color(0x52000000),
            viewerBg = Color.Black,
            holdHint = Color(0xEBFFFFFF),
            holdWave = Color(0xD9FFFFFF),
            cancelHint = Color(0xFFF0908E),
            cancelWave = Color(0xE6EF7D7A),
        )
    }
}

val LocalDsColors = staticCompositionLocalOf { DsColors.Light }

/** 当前主题的 token；比 `LocalDsColors.current` 少一层噪声。 */
val dsColors: DsColors
    @Composable @ReadOnlyComposable
    get() = LocalDsColors.current

/**
 * 排版按**用途**命名，对应稿子的 CSS 上下文（正文 16/26、列表行 17/22、说明 13/18…），
 * 不用 M3 的 display/headline/title 角色——那套角色和稿子的层级对不上。
 */
object DsType {
    val status = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
    val welcome = TextStyle(
        fontSize = 22.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = (-0.22).sp,
    )
    val pageTitle = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val sheetTitle = pageTitle
    val topBar = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 16.sp, lineHeight = 26.sp)
    val bubble = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
    val row = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val rowMedium = row.copy(fontWeight = FontWeight.Medium)
    val menu = TextStyle(fontSize = 15.5.sp, lineHeight = 22.sp)
    val button = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val buttonPrimary = button.copy(fontWeight = FontWeight.SemiBold)
    val section = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val caption = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val small = TextStyle(fontSize = 12.sp, lineHeight = 18.sp)
    val micro = TextStyle(fontSize = 11.sp, lineHeight = 15.sp)
    val thinking = TextStyle(fontSize = 14.sp, lineHeight = 22.sp)
    val select = TextStyle(fontSize = 15.sp, lineHeight = 23.sp)
    val sourceTitle = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val sourceSnippet = TextStyle(fontSize = 13.sp, lineHeight = 19.sp)
    val sourceName = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val sourceDate = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val badge = TextStyle(fontSize = 11.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    /** 表单输入（稿子 .field）：等宽 13.5；label/hint 用 13/12 的灰字。 */
    val field = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace)
    val fieldLabel = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val fieldHint = TextStyle(fontSize = 12.sp, lineHeight = 18.sp)
    val fieldPlaceholder = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    /** 设置行右侧的值 16/20、行副标题 12/16、组标题 14/20。 */
    val rowValue = TextStyle(fontSize = 16.sp, lineHeight = 20.sp)
    val rowSub = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val sectionCaption = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    /** 居中确认弹窗（稿子 .modal）：标题 17/24 SemiBold、正文 14/21、底部按钮 17/22 Medium。 */
    val modalTitle = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val modalBody = TextStyle(fontSize = 14.sp, lineHeight = 21.sp)
    val modalAction = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    /**
     * 许可全文这种「长段、要能读」的正文：14/21。
     *
     * 不复用 [modalBody]：那个的语义是弹窗里的一句说明，改弹窗行高会碰到所有确认框；
     * 也不复用 [body]（16/26）：整页英文法条 16sp 太散，扫起来累。
     */
    val legal = TextStyle(fontSize = 14.sp, lineHeight = 21.sp)
    /** 状态胶囊（稿子 .pill）：12sp。 */
    val pill = TextStyle(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
    /** 登录/单输入页的主按钮字：17/22 Medium（稿子 .pill-submit）。 */
    val buttonLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
    /** 登录页大标题：25/32 SemiBold、-0.25 字距（稿子 `.auth-title`）。 */
    val authTitle = TextStyle(
        fontSize = 25.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
    )
    /** 27 的头像下用户名：20/26 SemiBold（稿子 `.profile-name`）。 */
    val profileName = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    /** 34 的预览说明：17/28（稿子 `.fontpreview .preview-text`）。 */
    val previewText = TextStyle(fontSize = 17.sp, lineHeight = 28.sp)
    /** 34 的预览气泡：17/24（与聊天用户气泡同字号）。 */
    val previewBubble = TextStyle(fontSize = 17.sp, lineHeight = 24.sp)
    /** 02 卡片头右侧的「运行中 / 已连接」：12/16（稿子 `.opt-status`）。 */
    val optionStatus = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    /** 16/46 服务器条里的地址：等宽 15/20（稿子 `.login-server-name`）。 */
    val loginServerName = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace)
    /** 16/46 服务器条右侧的状态：12.5/16（稿子 `.login-server-status`）。 */
    val loginStatus = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp)
    val cite = TextStyle(
        fontSize = 10.sp,
        lineHeight = 10.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = FontFamily.Monospace,
    )
    val mono = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontFamily = FontFamily.Monospace,
    )
    val monoSmall = mono.copy(fontSize = 12.sp)
    val code = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontFamily = FontFamily.Monospace)
}

/** 稿子里的圆角，按组件命名；不从 M3 的 extraSmall…extraLarge 推。 */
object DsShapes {
    /** 用户气泡：22 / 16 / 6 / 22（左下、右下是尖角侧）。 */
    val bubble = RoundedCornerShape(
        topStart = 22.dp,
        topEnd = 16.dp,
        bottomEnd = 6.dp,
        bottomStart = 22.dp,
    )
    /** 底部抽屉：顶角 24。 */
    val sheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val menu = RoundedCornerShape(16.dp)
    val modal = RoundedCornerShape(20.dp)
    val card = RoundedCornerShape(16.dp)
    val row = RoundedCornerShape(14.dp)
    val button = RoundedCornerShape(12.dp)
    val pill = RoundedCornerShape(999.dp)
    val composer = RoundedCornerShape(24.dp)
    /** 正文引用角标：稿子 `.cite` 的 15dp 小徽标，圆角 4。 */
    val cite = RoundedCornerShape(4.dp)
    /** 计数徽标（稿子 `.badge`）：20 高、圆角 8。 */
    val badge = RoundedCornerShape(8.dp)
    val attachImage = RoundedCornerShape(10.dp)
    val attachFile = RoundedCornerShape(18.dp)
    val attachSent = RoundedCornerShape(14.dp)
    val iconBlock = RoundedCornerShape(12.dp)
    val closeCircle = RoundedCornerShape(999.dp)
}

/** 稿子里的关键尺寸；写在这里，不散落到各屏。 */
object DsDimens {
    val appbarHeight = 62.dp
    val iconButton = 44.dp

    val chatHorizontal = 24.dp
    val chatBottom = 10.dp
    val messageGap = 24.dp
    val bubbleMaxInset = 68.dp
    val bubblePadH = 16.dp
    val bubblePadV = 10.dp
    val attachmentGap = 8.dp

    val thinkingRow = 34.dp
    val thinkingIcon = 16.dp
    val thinkingWindow = 110.dp
    val thinkingFade = 10.dp

    val sourceBar = 30.dp
    val sourceDot = 16.dp

    // 正文引用角标（稿子 .cite）：15 高、最小 15 宽、左右 3 内边距、抬到基线之上 5。
    val citeBadgeHeight = 15.dp
    val citeBadgeMinWidth = 15.dp
    val citeBadgePadH = 3.dp
    val citeBadgeMargin = 2.dp
    val citeBadgeRaise = 5.dp

    val actionButton = 28.dp
    val actionIcon = 16.dp
    val actionGap = 10.dp
    val branchButtonW = 22.dp
    val branchButtonH = 24.dp
    val branchIcon = 14.dp
    val scrollBottom = 36.dp

    val composerDockH = 16.dp
    val composerDockBottom = 6.dp
    val composerPadH = 12.dp
    val composerPadV = 6.dp
    val inputLineMin = 42.dp
    val inputPadH = 16.dp
    val inputPadTop = 12.dp
    val toggleHeight = 34.dp
    val togglePadH = 12.dp
    val toggleGap = 10.dp
    val toggleIcon = 14.dp
    val toolButton = 28.dp
    val sendMargin = 14.dp
    val sendIcon = 14.dp
    val addIcon = 30.dp
    val caveatTop = 6.dp

    val sheetHead = 56.dp
    val sheetClose = 32.dp
    val selectSheetHeight = 540.dp
    val sourceSheetHeight = 474.dp

    val drawerWidth = 310.dp
    val drawerSearch = 52.dp
    val sessionRow = 50.dp
    val drawerBottom = 68.dp

    val settingsAppbar = 56.dp
    /** 返回栏左右两个 34dp 槽（稿子 `.settings-appbar` 的 `34px 1fr 34px` 网格）。 */
    val settingsAppbarSlot = 34.dp

    // 连接/管理/设置三组共用控制件：按钮 44/48、表单 48、胶囊输入 56、状态胶囊 24。
    val button = 44.dp
    val buttonPrimary = 48.dp
    val field = 48.dp
    val pillField = 56.dp
    val pill = 24.dp
    /** 登录/单输入页的主按钮与胶囊提交：52 高。 */
    val buttonLarge = 52.dp
    val settingsRow = 52.dp
    val settingsRowDouble = 64.dp
    val settingsPadH = 18.dp
    /** 02 服务器卡的动作按钮：46 高（稿子 `.server-option .opt-actions .btn`）。 */
    val serverOptionAction = 46.dp
    /** 居中单选弹窗里的选项行：56 高（稿子 `.modal-option`）。 */
    val choiceRow = 56.dp
    /** 初始化步骤行：56 高（稿子 `.step`）。 */
    val stepRow = 56.dp
    /** 14 的「需要准备」行：52 高（稿子 `.prep-row`）。 */
    val prepRow = 52.dp
    /** 设置组之间的间距 24、独立卡（退出登录等）30。 */
    val settingsGroupGap = 24.dp
    val settingsStandaloneGap = 30.dp

    val menuWidth = 220.dp
    val menuItem = 52.dp
    val modalWidth = 300.dp
    val modalAction = 52.dp

    val draftImageW = 72.dp
    val draftImageH = 64.dp
    val draftFileW = 178.dp
    val draftFileH = 64.dp
    val draftIconBlock = 44.dp
    val sentImageW = 60.dp
    val sentImageH = 54.dp
    val sentFileW = 150.dp
    val sentFileH = 54.dp
    val sentIconBlock = 37.dp
    val removeBadge = 20.dp
    val attachTileHeight = 76.dp
}

/**
 * 40/41 按住说话的整屏渐变。稿子按 844dp 高度逐像素采样，
 * Compose 用同一组色标做 `Brush.verticalGradient`，不另调色。
 */
object DsGradients {
    val holdLight = listOf(
        0f to Color(0x00FFFFFF),
        0.5f to Color(0x00FFFFFF),
        0.6f to Color(0xB8E4EEFC),
        0.68f to Color(0xF5D2E2FA),
        0.76f to Color(0xFFBDD2F9),
        0.83f to Color(0xFF84ADF7),
        0.9f to Color(0xFF77A3F6),
        0.96f to Color(0xFF76A2F5),
        1f to Color(0xFF76A2F5),
    )
    val holdDark = listOf(
        0f to Color(0x00151517),
        0.52f to Color(0x00151517),
        0.62f to Color(0xB31A2130),
        0.69f to Color(0xF51E283C),
        0.76f to Color(0xFF1E2A44),
        0.83f to Color(0xFF22304F),
        0.9f to Color(0xFF263859),
        0.96f to Color(0xFF2A3F68),
        1f to Color(0xFF2A3F68),
    )
    val cancelLight = listOf(
        0f to Color(0x00FFFFFF),
        0.5f to Color(0x00FFFFFF),
        0.58f to Color(0x99FCF7F6),
        0.68f to Color(0xF2FAEFEE),
        0.76f to Color(0xFFF9E7E5),
        0.83f to Color(0xFFF5D3D3),
        0.9f to Color(0xFFF5C3C2),
        0.96f to Color(0xFFF3B4B4),
        1f to Color(0xFFF3B4B4),
    )
    val cancelDark = listOf(
        0f to Color(0x00151517),
        0.52f to Color(0x00151517),
        0.62f to Color(0xB3261A1C),
        0.69f to Color(0xF5322023),
        0.76f to Color(0xFF3A2225),
        0.83f to Color(0xFF48272B),
        0.9f to Color(0xFF552D31),
        0.96f to Color(0xFF5C3135),
        1f to Color(0xFF5C3135),
    )
}
