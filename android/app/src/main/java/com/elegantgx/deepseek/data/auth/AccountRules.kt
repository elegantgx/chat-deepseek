package com.elegantgx.deepseek.data.auth

/**
 * 用户名与密码的本地校验，逐条对齐服务端（`internal/account.ValidateUsername`、
 * `internal/auth.ValidatePassword`）。
 *
 * 为什么本地还要再写一遍：服务端是最终判据，但表单需要「边输边禁用确认按钮」。
 * 每次按键都发请求既慢，又等于把服务端当输入校验器用。两边规则必须一致——
 * 本地放过、服务端拒绝的输入，用户看到的会是一句改不动的红字。
 *
 * 唯一的故意偏差：密码最短长度按**字符**算（服务端按 UTF-8 字节）。这只让本地更严，
 * 不会出现「服务端能过、本地拦住」之外的第三种情况；中文密码 8 个字本来也更合理。
 */
object AccountRules {

    const val MIN_PASSWORD_LENGTH = 8

    /** 与服务端一致，按 UTF-8 字节数算：超长输入会拖慢 Argon2。 */
    private const val MAX_PASSWORD_BYTES = 1024

    private const val MAX_USERNAME_LENGTH = 64

    private val USERNAME_CHARS = Regex("^[A-Za-z0-9._-]+$")

    /** 返回 null 表示合法；否则是给用户看的一句话。 */
    fun usernameError(value: String): String? = when {
        value.isEmpty() -> "用户名不能为空"
        value.length > MAX_USERNAME_LENGTH -> "用户名最多 64 个字符"
        !USERNAME_CHARS.matches(value) -> "只能用字母、数字或 . _ -"
        else -> null
    }

    fun passwordError(value: String): String? = when {
        value.length < MIN_PASSWORD_LENGTH -> "新密码至少 8 位"
        value.toByteArray(Charsets.UTF_8).size > MAX_PASSWORD_BYTES -> "新密码太长"
        else -> null
    }

    /** 两次输入是否一致；不一致时返回提示，null 表示一致。 */
    fun confirmError(password: String, confirm: String): String? =
        if (password == confirm) null else "两次输入的新密码不一致"
}
