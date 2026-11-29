package com.elegantgx.deepseek.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * 3a-1 的临时主题：只求「能用」，配色一律用 Material 3 默认。
 *
 * 真正的视觉规范等照 `docs/android/mockups/` 落地时再写进这里（3a-2 起）。
 */
@Composable
fun DeepseekTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
