package com.elegantgx.deepseek.data.text

/**
 * 带**用户文案**的异常：调用方（执行器/状态层）可以原样把 [text] 显示到界面上。
 *
 * 为什么不用 `IllegalArgumentException("中文")`：异常 message 是诊断信息（进日志），
 * 一旦被拿来当界面文案就再也换不了语言。这里把两者分开：`message` 给日志，
 * [text] 给用户。
 */
class UiTextException(
    val text: UiText,
    cause: Throwable? = null,
) : Exception(text.logText(), cause)

/** `require` 的 UiText 版本：条件不满足就抛 [UiTextException]。 */
inline fun requireUi(condition: Boolean, text: UiText) {
    if (!condition) {
        throw UiTextException(text)
    }
}
