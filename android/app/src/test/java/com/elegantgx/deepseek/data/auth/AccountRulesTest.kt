package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val CHARS = UiText.res(R.string.android_username_chars)
private val TOO_SHORT = UiText.res(R.string.account_password_too_short)
private val TOO_LONG = UiText.res(R.string.android_password_too_long)
private val MISMATCH = UiText.res(R.string.account_password_mismatch)

class AccountRulesTest {

    @Test
    fun `用户名只接受字母数字与点下划线短横`() {
        assertNull(AccountRules.usernameError("gx"))
        assertNull(AccountRules.usernameError("a.b_c-9"))
        assertEquals(UiText.res(R.string.android_username_empty), AccountRules.usernameError(""))
        assertEquals(CHARS, AccountRules.usernameError("gx 1"))
        assertEquals(CHARS, AccountRules.usernameError("张三"))
        assertEquals(CHARS, AccountRules.usernameError("a@b"))
    }

    @Test
    fun `用户名最长 64 个字符`() {
        assertNull(AccountRules.usernameError("a".repeat(64)))
        assertEquals(UiText.res(R.string.android_username_too_long), AccountRules.usernameError("a".repeat(65)))
    }

    @Test
    fun `密码至少 8 位`() {
        assertNull(AccountRules.passwordError("12345678"))
        assertEquals(TOO_SHORT, AccountRules.passwordError("1234567"))
        assertEquals(TOO_SHORT, AccountRules.passwordError(""))
    }

    @Test
    fun `密码上限按 UTF-8 字节算`() {
        assertNull(AccountRules.passwordError("a".repeat(1024)))
        assertEquals(TOO_LONG, AccountRules.passwordError("a".repeat(1025)))
        assertEquals(TOO_LONG, AccountRules.passwordError("密".repeat(400)))
    }

}
