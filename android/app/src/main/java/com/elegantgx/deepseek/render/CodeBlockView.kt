package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elegantgx.deepseek.ui.LocalDarkTheme
import kotlinx.coroutines.delay

/**
 * 代码块：语言角标 + 复制按钮 + 高亮正文，对齐 Web 端 `CodeBlock.tsx` 的形态。
 *
 * 背景、圆角、字号与配色都照 Web 抄（`src/app/theme.css` 的 `markdown-code-block` 变量与
 * `src/components/markdown/highlight.css` 的 Prism 主题），token → 颜色的映射见下方两张表。
 * 语言不支持（TypeScript/Rust/PHP 等 Prism4j 没有语法包）时正文按纯文本画，角标照旧显示。
 */
@Composable
internal fun CodeBlockView(
    code: String,
    language: String?,
    modifier: Modifier = Modifier,
    /**
     * 流式排版期间关掉高亮。
     *
     * 流式每 250ms 会把**整段**代码重新分词；代码越长，总工作量按 O(n²) 增长，
     * 而这一档只需要让人看清结构。外壳（背景、角标、复制）保留，定稿后再上色。
     */
    highlight: Boolean = true,
) {
    val dark = LocalDarkTheme.current
    val palette = if (dark) DarkPalette else LightPalette
    val fallback = MaterialTheme.colorScheme.onSurface
    // 分词在组合里做一次即可：定稿后内容不再变，翻上翻下只是重组。
    val tokens = remember(code, language, highlight) {
        if (highlight) CodeHighlighter.highlight(code, language) else null
    }
    val body = remember(code, tokens, palette, fallback) {
        buildCodeBody(code, tokens, palette, fallback)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.banner)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = language.orEmpty(),
                modifier = Modifier.padding(start = 8.dp),
                style = BannerStyle,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            CopyButton(code)
        }
        Text(
            text = body,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            style = CodeStyle,
            // 未被 token 覆盖的文字用正文色；token 自己的颜色在 SpanStyle 里。
            color = fallback,
        )
    }
}

@Composable
private fun CopyButton(code: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Text(
        text = if (copied) stringResource(R.string.copied) else stringResource(R.string.copy),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                clipboard.setText(AnnotatedString(code))
                copied = true
            }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        style = BannerStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun buildCodeBody(
    code: String,
    tokens: List<CodeToken>?,
    palette: CodePalette,
    fallback: Color,
): AnnotatedString = buildAnnotatedString {
    append(code)
    // 区间来自 [CodeHighlighter]：已保证有序、不重叠、不越过原文。
    tokens.orEmpty().forEach { token ->
        if (token.start < token.end) {
            addStyle(palette.spanStyle(token.tags, fallback), token.start, token.end)
        }
    }
}

private val BannerStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 12.sp,
    lineHeight = 18.sp,
)

private val CodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 22.sp,
)

/** 一个 token 类别的样式：颜色可空（只有粗体/斜体的类别），粗斜体按外层→内层叠加。 */
private data class TokenStyle(
    val color: Color? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
)

private class CodePalette(
    val background: Color,
    val banner: Color,
    private val tokens: Map<String, TokenStyle>,
) {
    fun spanStyle(tags: List<String>, fallback: Color): SpanStyle {
        var color = fallback
        var bold = false
        var italic = false
        for (tag in tags) {
            val style = tokens[tag] ?: continue
            style.color?.let { color = it }
            bold = bold || style.bold
            italic = italic || style.italic
        }
        return SpanStyle(
            color = color,
            fontWeight = if (bold) FontWeight.Bold else null,
            fontStyle = if (italic) FontStyle.Italic else null,
        )
    }
}

private fun MutableMap<String, TokenStyle>.group(style: TokenStyle, vararg tags: String) {
    tags.forEach { put(it, style) }
}

/**
 * 浅色：Web 的 One Light（`highlight.css` 的 `body.light` 段），
 * 背景取 `--dsw-static-neutral-bluish-50`。
 */
private val LightPalette = CodePalette(
    background = Color(0xFFF9FAFB),
    banner = Color(0xFFF9FAFB),
    tokens = buildMap {
        group(TokenStyle(Color(0xFF9FA1A9), italic = true), "comment", "prolog", "cdata")
        group(TokenStyle(Color(0xFF383A42)), "doctype", "punctuation", "entity")
        group(
            TokenStyle(Color(0xFFB76B01)),
            "attr-name", "class-name", "boolean", "constant", "number", "atrule",
        )
        group(TokenStyle(Color(0xFFA626A4)), "keyword")
        group(
            TokenStyle(Color(0xFFE45649)),
            "property", "tag", "symbol", "deleted", "important",
        )
        group(
            TokenStyle(Color(0xFF50A14F)),
            "selector", "string", "char", "builtin", "inserted", "regex", "attr-value",
        )
        group(TokenStyle(Color(0xFF4078F2)), "variable", "operator", "function")
        group(TokenStyle(Color(0xFF0184BC)), "url")
        group(TokenStyle(bold = true), "bold")
        group(TokenStyle(italic = true), "italic")
    },
)

/**
 * 深色：Web 的 Night Owl（`highlight.css` 的 `body.dark` 段），
 * 背景取 `--dsw-static-neutral-bluish-900`，角标条取 850。
 */
private val DarkPalette = CodePalette(
    background = Color(0xFF1B1B1C),
    banner = Color(0xFF2C2C2E),
    tokens = buildMap {
        group(TokenStyle(Color(0xFF8DA1B9)), "comment", "prolog", "doctype", "cdata")
        group(TokenStyle(Color(0xFFE3EAF2)), "punctuation")
        group(TokenStyle(Color(0xFF66CCCC)), "tag")
        group(TokenStyle(Color(0xFFE6D37A)), "attr-name", "boolean", "number", "constant")
        group(
            TokenStyle(Color(0xFF6CB8E6)),
            "class-name", "key", "parameter", "property", "property-access", "variable",
        )
        group(TokenStyle(Color(0xFF91D076)), "attr-value", "inserted", "color", "string")
        group(TokenStyle(Color(0xFFF4ADF4)), "builtin", "regex", "package", "keyword-array")
        group(TokenStyle(Color(0xFFC699E3)), "function")
        group(
            TokenStyle(Color(0xFFE9AE7E)),
            "keyword", "operator", "atrule", "combinator", "selector", "unit",
            "pseudo-class", "pseudo-element", "rule",
        )
        group(TokenStyle(Color(0xFFCD6660)), "deleted")
        group(TokenStyle(Color(0xFFCD6660), bold = true), "important")
        group(TokenStyle(Color(0xFF6CB8E6), bold = true), "this", "keyword-this")
        group(TokenStyle(bold = true), "bold")
        group(TokenStyle(italic = true), "italic")
    },
)
