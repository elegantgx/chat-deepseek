package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 附件大小文案的判据。
 *
 * 只测纯函数 `formatFileSize`，不碰 Compose，也不需要设备——和 `ChatTextTest` 同一类
 * 「模型/规则 → 一行字」的测试。
 */
class AttachmentFormatTest {

    @Test
    fun `0 与负数都显示 0 B`() {
        assertEquals("0 B", formatFileSize(0))
        // 历史数据或接口缺字段时 size 可能是 0/负数，展示不能出现「-1 B」。
        assertEquals("0 B", formatFileSize(-1))
    }

    @Test
    fun `不足 1 KB 时直接给字节数`() {
        assertEquals("1 B", formatFileSize(1))
        assertEquals("512 B", formatFileSize(512))
        // 1 KB 的边界：1023 仍是字节，1024 才进位。
        assertEquals("1023 B", formatFileSize(1023))
    }

    @Test
    fun `KB 保留一位小数并去掉尾随 0`() {
        assertEquals("1 KB", formatFileSize(1024))
        // 1024 的整数倍：820 KB 的尾随 .0 要去掉。
        assertEquals("820 KB", formatFileSize(820L * 1024L))
        // 真有小数时保留一位。
        assertEquals("1.5 KB", formatFileSize(1536))
    }

    @Test
    fun `MB 保留一位小数并去掉尾随 0`() {
        // 1 MB 的边界：1048576 才进位。
        assertEquals("1 MB", formatFileSize(1024L * 1024L))
        // 1.8 MB：按 1024 进制算出来是 1.800000…，四舍五入到一位小数。
        assertEquals("1.8 MB", formatFileSize(1_887_437))
        assertEquals("12 MB", formatFileSize(12L * 1024L * 1024L))
    }
}
