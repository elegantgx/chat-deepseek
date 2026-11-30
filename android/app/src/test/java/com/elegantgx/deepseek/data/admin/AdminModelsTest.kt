package com.elegantgx.deepseek.data.admin

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 管理面投影的纯解析/格式化：不碰 ipc，也不碰 Compose。
 *
 * 这些断言看着琐碎，但它们对应界面上最容易「看起来对、其实错」的三处：
 * 角色取错（Admin 被画成成员）、时间带上了时区尾巴、体积按十进制进位。
 */
class AdminModelsTest {

    @Test
    fun `角色取最高权限，顺序与大小写都不影响`() {
        assertEquals(
            AccountRole.OWNER,
            LocalAccount(groups = listOf("User", "Owner")).role,
        )
        assertEquals(
            AccountRole.ADMIN,
            LocalAccount(groups = listOf("admin", "User")).role,
        )
        assertEquals(AccountRole.USER, LocalAccount(groups = listOf("User")).role)
        assertEquals(AccountRole.USER, LocalAccount(groups = emptyList()).role)
    }

    @Test
    fun `备份时间按本地日历格式显示`() {
        val entry = BackupEntry(mtime = "2026-11-26T02:14:00+08:00")
        assertEquals("2026-11-26 02:14", entry.timeLabel())
    }

    @Test
    fun `时间缺失或坏掉时原样显示，不丢成空白`() {
        assertEquals("—", BackupEntry(mtime = "").timeLabel())
        assertEquals("not-a-time", BackupEntry(mtime = "not-a-time").timeLabel())
    }

    @Test
    fun `账户创建时间只到日`() {
        assertEquals(
            "2026-11-02",
            LocalAccount(createdAt = "2026-11-02T09:14:00+08:00").createdLabel(),
        )
    }

    @Test
    fun `体积按 1024 进位`() {
        assertEquals("48.2 MB", sizeLabel(50_529_024))
        assertEquals("512.0 KB", sizeLabel(524_288))
        assertEquals("1.0 KB", sizeLabel(1024))
        assertEquals("512 B", sizeLabel(512))
    }
}
