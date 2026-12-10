package com.elegantgx.deepseek.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.elegantgx.deepseek.ui.theme.DsColors
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.LocalDsColors

/**
 * 当前是否深色。`MaterialTheme.colorScheme` 分不出明暗，而正文代码块、Mermaid 这类
 * 「不跟自有 token、照 Web 主题表」的地方需要这个判断。
 */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * 过渡期 M3 默认排版：只给还在用 M3 组件的地方兜底（取值比 M3 默认降一档，对齐稿子字号）。
 */
private val FallbackTypography: Typography = Typography().let { base ->
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
        titleLarge = base.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
        labelLarge = base.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
}

/**
 * 应用主题：自有设计系统是事实源（[LocalDsColors] / [DsType] / [DsShapes] / [DsDimens]）。
 *
 * `MaterialTheme` 只给仍在用 M3 组件的地方兜底（ModalBottomSheet / Scaffold / Snackbar 等），
 * 不映射自有 token，也不作为设计 API。`themePreference` 为 light/dark 时不跟系统；
 * 自定义字号乘进 [LocalDensity] 的 fontScale，「跟随系统」时倍数为 1。
 */
@Composable
fun DeepseekTheme(
    theme: String? = null,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val colors = if (dark) DsColors.Dark else DsColors.Light
    // 状态栏/导航栏图标本来就是系统绘制的；我们只负责把「浅色图标」还是「深色图标」
    // 告诉系统。之前没设，所以浅色模式下时间/信号/电池仍是白色，压在浅底上几乎看不见。
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    // 取的是**外层**密度：这个 Provider 之后 `LocalDensity.current` 才是乘过的，
    // 在同一层再读一次会把自己的结果再乘一遍。
    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(base.density, base.fontScale * fontScale),
    ) {
        // 过渡期兜底，见文件头注释；换装后的屏不读它。
        MaterialTheme(
            colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
            typography = FallbackTypography,
        ) {
            CompositionLocalProvider(
                LocalDarkTheme provides dark,
                LocalDsColors provides colors,
                LocalContentColor provides colors.text,
                LocalTextStyle provides DsType.body,
                LocalIndication provides ripple(color = colors.text.copy(alpha = 0.10f)),
                LocalTextSelectionColors provides TextSelectionColors(
                    handleColor = colors.brand,
                    backgroundColor = colors.brand.copy(alpha = 0.20f),
                ),
                content = content,
            )
        }
    }
}

/** Compose 的 View.context 可能是 ContextThemeWrapper，逐层找到 Activity。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
