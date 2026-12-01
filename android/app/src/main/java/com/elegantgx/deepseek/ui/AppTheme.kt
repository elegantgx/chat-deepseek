package com.elegantgx.deepseek.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp

/**
 * 当前是否深色。`MaterialTheme.colorScheme` 分不出明暗，而正文代码块这类
 * 「不跟 Material 配色、照 Web 主题表」的地方需要这个判断。
 */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * 3a-1 的排版基准。
 *
 * Material3 默认 bodyLarge 是 16/24，比稿子的正文（16/26 但观感更轻）和设置行（15/22）
 * 都偏大；真机反馈整体字号偏大，这里统一降一档：正文 15/22、次级 13/18、顶栏 20/26、
 * 按钮 13/18。标题层级在 `render/MarkdownText.kt` 的 `HeadingStyle` 里单独收。
 */
private val AppTypography: Typography = Typography().let { base ->
    base.copy(
        bodyLarge = base.bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
        titleLarge = base.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp),
        labelLarge = base.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp),
    )
}

/**
 * 3a-1 的主题：配色仍是 Material 3 默认，但**外观与字号听服务端偏好**。
 *
 * 两件事必须真的生效，否则 34/35 就是两个假控件：
 * - `themePreference` 是 `light`/`dark` 时不再跟系统；`system`/未设置时跟系统。
 * - 自定义字号用 [LocalDensity] 的 `fontScale` 乘上去，所有 `sp` 一起变；
 *   「跟随系统」时倍数是 1（系统字号本来就由 `sp` 生效，不能乘两遍）。
 *
 * 真正的配色规范等照 `docs/android/mockups/` 落地时再写进这里（3a-2 起）。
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
    // 取的是**外层**密度：这个 Provider 之后 `LocalDensity.current` 才是乘过的，
    // 在同一层再读一次会把自己的结果再乘一遍。
    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(base.density, base.fontScale * fontScale),
        LocalDarkTheme provides dark,
    ) {
        MaterialTheme(
            colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
            typography = AppTypography,
            content = content,
        )
    }
}
