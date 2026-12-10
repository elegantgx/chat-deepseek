package com.elegantgx.deepseek.ui.i18n

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.elegantgx.deepseek.data.text.UiText

/**
 * 非 Composable 场景（snackbar、协程回调）把数据层的 [UiText] 变成当前语言的文字；
 * 参数里允许再嵌 [UiText]（先递归取内层，再交给 `formatTemplate` 替换）。
 */
fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Res -> context.tr(
        id,
        *resolveNestedArgs(args) { it.resolve(context) }.toTypedArray(),
    )
    is UiText.Raw -> text
}

/**
 * 嵌套的 [UiText] 参数先取成字符串；抽成纯函数是为了让 JVM 单测钉住「只解析一层、其它原样」。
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
