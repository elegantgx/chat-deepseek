package com.elegantgx.deepseek.data.history

import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 归档大小预检：常量必须与 Go 服务端一致（`maxImportSize` 256 MiB / `MaxSessionSize` 16 MiB）。
 * 纯函数单测不造几百 MiB 数据，只喂 (路径, 大小)。
 */
class ArchiveSizeLimitTest {

    private val mib = 1L shl 20

    @Test
    fun `单会话超过 16MiB 报 SessionTooLarge`() {
        assertEquals(
            BackupError.SessionTooLarge,
            sizeLimitError(listOf("chat_sessions/a.json" to 16 * mib + 1)),
        )
    }

    @Test
    fun `会话条目总和超过 256MiB 报 TooLarge`() {
        // 每条都在单会话上限内，靠条数把总量推到 256MiB 以上。
        val entries = (0 until 17).map { index -> "chat_sessions/$index.json" to 16 * mib }
        assertEquals(BackupError.TooLarge, sizeLimitError(entries))
    }

    @Test
    fun `刚好等于上限不算超`() {
        assertNull(sizeLimitError(listOf("chat_sessions/a.json" to 16 * mib)))
    }

    @Test
    fun `非会话条目不计入上限`() {
        assertNull(
            sizeLimitError(
                listOf(
                    "chat_sessions/a.json" to 1,
                    "user.json" to 300 * mib,
                    "chat_sessions/a_files/f1_图.png" to 300 * mib,
                    "manifest.json" to 300 * mib,
                ),
            ),
        )
    }

    @Test
    fun `checkArchiveFormat 在解压前就拒绝超大单会话`() {
        // 16MiB + 1 的零字节：ZIP 用 STORE，写起来也就 16MB 内存，但足够触发单会话上限。
        val archive = ByteArrayOutputStream().also { output ->
            ZipWriter(output).apply {
                write(MANIFEST_PATH, manifestJson())
                write(sessionPath("s1"), ByteArray((16 * mib + 1).toInt()))
                finish()
            }
        }.toByteArray()

        val failure = runBlocking {
            runCatching { checkArchiveFormat(ByteArrayZipSource(archive)) }.exceptionOrNull()
        }

        assertTrue(failure is BackupException, failure.toString())
        assertEquals(BackupError.SessionTooLarge, (failure as BackupException).error)
    }
}
