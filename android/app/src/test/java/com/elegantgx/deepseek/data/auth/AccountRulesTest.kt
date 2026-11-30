package com.elegantgx.deepseek.data.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 本地校验必须与服务端同一条规则：`internal/account.ValidateUsername` 与
 * `internal/auth.ValidatePassword`。这里错一条，用户就会看到「按钮亮了但服务端拒」。
 */
class AccountRulesTest {

    @Test
    fun `用户名只接受字母数字与点下划线短横`() {
        assertNull(AccountRules.usernameError("gx"))
        assertNull(AccountRules.usernameError("a.b_c-9"))
        assertEquals("用户名不能为空", AccountRules.usernameError(""))
        assertEquals("只能用字母、数字或 . _ -", AccountRules.usernameError("gx 1"))
        assertEquals("只能用字母、数字或 . _ -", AccountRules.usernameError("张三"))
        assertEquals("只能用字母、数字或 . _ -", AccountRules.usernameError("a@b"))
    }

    @Test
    fun `用户名最长 64 个字符`() {
        assertNull(AccountRules.usernameError("a".repeat(64)))
        assertEquals("用户名最多 64 个字符", AccountRules.usernameError("a".repeat(65)))
    }

    @Test
    fun `密码至少 8 位`() {
        assertNull(AccountRules.passwordError("12345678"))
        assertEquals("新密码至少 8 位", AccountRules.passwordError("1234567"))
        assertEquals("新密码至少 8 位", AccountRules.passwordError(""))
    }

    @Test
    fun `密码上限按 UTF-8 字节算`() {
        // 服务端 `len()` 是字节数：1024 个 ASCII 正好卡在上限，1025 就超了。
        assertNull(AccountRules.passwordError("a".repeat(1024)))
        assertEquals("新密码太长", AccountRules.passwordError("a".repeat(1025)))
        // 多字节字符按字节算，本地不能只数字符把它放过。
        assertEquals("新密码太长", AccountRules.passwordError("密".repeat(400)))
    }

    @Test
    fun `两次密码不一致`() {
        assertNull(AccountRules.confirmError("12345678", "12345678"))
        assertEquals("两次输入的新密码不一致", AccountRules.confirmError("12345678", "12345679"))
    }
}
