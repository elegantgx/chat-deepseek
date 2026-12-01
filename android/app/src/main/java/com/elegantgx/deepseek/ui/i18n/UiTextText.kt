package com.elegantgx.deepseek.ui.i18n

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.elegantgx.deepseek.data.text.UiText

/**
 * 非 Composable 场景（snackbar、协程回调）把数据层的 [UiText] 变成当前语言的文字。
 *
 * 参数里允许再嵌 [UiText]（工具调用那种「搜索：{query}（N 个网页）」需要先取内层文案）：
 * 先递归取内层，再交给 `formatTemplate` 替换——`{name}` 的语义仍然只看 String/Number。
 */
fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Res -> context.tr(
        id,
        *resolveNestedArgs(args) { it.resolve(context) }.toTypedArray(),
    )
    is UiText.Raw -> text
}

/**
 * 参数里嵌套的 [UiText] 先取成字符串，再交给 `formatTemplate` 替换。
 *
 * 抽成纯函数（`resolveOne` 由调用方给）是为了能在 JVM 单测里钉住「嵌套参数只解析一层、
 * 其它类型原样保留」——工具调用那种 `搜索：{query}（N 个网页）` 就靠它。
 */
internal fun resolveNestedArgs(
    args: List<Pair<String, Any?>>,
    resolveOne: (UiText) -> String,
): List<Pair<String, Any?>> = args.map { (name, value) ->
    name to when (value) {
        is UiText -> resolveOne(value)
        else -> value
    }
}

/**
 * Composable 里取文案。走 `LocalContext.current` 而不是 `stringResource` 是为了支持
 * 嵌套 [UiText] 参数；语言切换会重建 Activity、换 Context，所以不存在「读到旧语言」。
 */
@Composable
fun UiText.text(): String = resolve(LocalContext.current)

/** 可空版本：没有文案时返回 null（表单红字这类「有才显示」的位置用）。 */
@Composable
fun UiText?.textOrNull(): String? = this?.text()

fun UiText?.resolveOrNull(context: Context): String? = this?.resolve(context)
