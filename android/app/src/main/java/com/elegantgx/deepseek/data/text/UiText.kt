package com.elegantgx.deepseek.data.text

import androidx.annotation.StringRes

/**
 * 数据层产出的**用户可见文案**：只描述「是哪句话」，不持有 Context。
 *
 * 数据层不能碰 Context（否则纯 JVM 单测得起 Robolectric），但失败信息又要显示给用户：
 * 本地文案用 [Res]（资源 id + 占位符），外部已给好的用 [Raw]（`/api/v1` message、ipc detail），
 * 由界面层 `resolve(Context)` / `text()` 变回字符串。日志与协议字段保持普通 String。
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
