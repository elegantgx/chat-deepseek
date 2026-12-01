package com.elegantgx.deepseek.data.text

import androidx.annotation.StringRes

/**
 * 数据层产出的**用户可见文案**：只描述「是哪句话」，不持有 Context，也不在这里取资源。
 *
 * 数据层（状态机、状态层、管理面、语音、归档错误）不能碰 `Context`，否则纯 JVM 单测就得
 * 起 Robolectric；但它们的失败信息又要显示给用户。所以约定：
 *
 * - 本地文案用 [Res]（资源 id + 占位符参数，参数与 `formatTemplate` 同一口径）；
 * - 服务端/外部已经给好的文案用 [Raw]（例如 `/api/v1` 的 `message`、ipc 的 `detail`），原样显示；
 * - 界面层负责把 [UiText] 变回字符串：`ui/i18n/UiTextText.kt` 里的 `resolve(Context)` /
 *   `@Composable text()`。
 *
 * 只有**用户会看到**的文案才包成 [UiText]；日志、内部断言、协议字段保持普通 String
 * （它们不进界面，也不需要翻译）。
 */
sealed interface UiText {

    /** 资源文案。[args] 用 `formatTemplate` 替换 `{name}`，与生成资源里的占位符一致。 */
    data class Res(
        @StringRes val id: Int,
        val args: List<Pair<String, Any?>> = emptyList(),
    ) : UiText

    /** 外部已经成文的文案（服务端 message、ipc detail），原样显示。 */
    data class Raw(val text: String) : UiText

    companion object {
        fun res(@StringRes id: Int, vararg args: Pair<String, Any?>): UiText = Res(id, args.toList())

        fun raw(text: String): UiText = Raw(text)
    }
}

/** 日志用：资源文案只记 id，避免把整句中文写进 logcat/诊断文件。 */
fun UiText.logText(): String = when (this) {
    is UiText.Res -> "res:${id}"
    is UiText.Raw -> text
}
