package com.elegantgx.deepseek.ui.i18n

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

/** `{name}` 占位符；与 Web `src/i18n/index.ts` 的 `/\{(\w+)\}/g` 同一口径。 */
private val PLACEHOLDER = Regex("""\{(\w+)\}""")

/**
 * 把模板里的 `{name}` 换成参数值，语义照 Web 的 `createTranslate`：
 *
 * - 只有 String / Number 才替换，**缺参数或类型不认识时保留占位符原文**；
 * - 同一个占位符出现几次就换几次；
 * - 只认 `{name}`，不碰 `%s`、引号、换行——所以 `%` 与 `\` 不会被二次格式化，
 *   文案里出现这些字符不需要额外转义。
 *
 * 是纯函数（不碰 Android），单测见 `FormatTemplateTest`。生成的字符串资源都标了
 * `formatted="false"`，替换全走这里，不走 `Resources.getString(id, args)`。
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
