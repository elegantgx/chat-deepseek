package com.elegantgx.deepseek.ui.i18n

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/** `{name}` 占位符；与 Web `src/i18n/index.ts` 的 `/\{(\w+)\}/g` 同一口径。 */
private val PLACEHOLDER = Regex("""\{(\w+)\}""")

/**
 * 把模板里的 `{name}` 换成参数值（语义照 Web `createTranslate`）：只有 String / Number 才替换，
 * 缺参数或类型不认识时保留原文；只认 `{name}`，所以 `%` 与 `\` 不需要转义。纯函数，见单测。
 */
fun formatTemplate(template: String, vararg args: Pair<String, Any?>): String {
    if (args.isEmpty()) {
        return template
    }
    val values = args.toMap()
    return PLACEHOLDER.replace(template) { match ->
        when (val value = values[match.groupValues[1]]) {
            is String -> value
            is Number -> value.toString()
            else -> match.value
        }
    }
}

/** Composable 里取字符串并替换占位符；资源读取走 [stringResource]，配置变化会跟着重组。 */
@Composable
fun tr(@StringRes id: Int, vararg args: Pair<String, Any?>): String =
    formatTemplate(stringResource(id), *args)

/** 非 Composable 场景（回调用 [Context.getString]）的同一套替换。 */
fun Context.tr(@StringRes id: Int, vararg args: Pair<String, Any?>): String =
    formatTemplate(getString(id), *args)
