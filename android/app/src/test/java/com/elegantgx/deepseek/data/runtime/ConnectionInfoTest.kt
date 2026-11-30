package com.elegantgx.deepseek.data.runtime

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 账户管理的权限判据必须只看组，不看用户名，也不看大小写。
 *
 * 这条判据只用于「把入口说清楚」：普通 User 不去撞 `account.*` 的 unauthenticated，
 * 界面直接告诉他只有 Admin/Owner 能管理账户。
 */
class ConnectionInfoTest {

    @Test
    fun `Owner 与 Admin 可以管理账户`() {
        assertTrue(ConnectionInfo(groups = listOf("User", "Owner")).canManageAccounts)
        assertTrue(ConnectionInfo(groups = listOf("user", "admin")).canManageAccounts)
    }

    @Test
    fun `普通 User 不能管理账户`() {
        assertFalse(ConnectionInfo(groups = listOf("User")).canManageAccounts)
        assertFalse(ConnectionInfo(groups = emptyList()).canManageAccounts)
    }
}
