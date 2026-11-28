package com.elegantgx.deepseek.data.profile

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 只测档案本的读写语义，不碰 Android 框架，所以在 JVM 上跑。
 *
 * 这些用例守的是三件容易在真机上「悄悄出事」的事：写盘要么完整要么没有、坏文件不能吞掉、
 * 多账号结构往返不丢字段。
 */
class ProfileStoreTest {

    private val dir: File = Files.createTempDirectory("profile-store").toFile()
    private val file = File(dir, ProfileStore.FILE_NAME)
    private val store = ProfileStore(file)

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun `文件不存在时读到空档案本`() {
        assertEquals(ProfileBook(), store.load())
    }

    @Test
    fun `多账号往返不丢字段`() {
        store.save(book())

        // 整个 data class 相等：少一个字段（含 credential、lastUsedAt）都会失败。
        assertEquals(book(), store.load())
    }

    @Test
    fun `LOCAL 的 origin 保持空，REMOTE 保留 origin`() {
        store.save(
            book().copy(
                profiles = book().profiles + ServerProfile(
                    id = "remote",
                    kind = ServerProfile.Kind.REMOTE,
                    displayName = "自建",
                    origin = "https://chat.example.com",
                ),
            ),
        )

        val loaded = store.load()
        assertNull(loaded.profile("local")!!.origin)
        assertEquals("https://chat.example.com", loaded.profile("remote")!!.origin)
    }

    @Test
    fun `坏文件被改名留证并回到空档案本`() {
        file.writeText("{ 这不是 JSON")

        assertEquals(ProfileBook(), store.load())
        assertFalse(file.exists(), "损坏文件应被挪走，不能留在原地被下次保存覆盖")

        val backups = dir.listFiles().orEmpty().filter { it.name.startsWith("${ProfileStore.FILE_NAME}.corrupt-") }
        assertEquals(1, backups.size)
        assertEquals("{ 这不是 JSON", backups.single().readText(), "留证要保留原始内容")
    }

    @Test
    fun `保存后不留临时文件`() {
        store.save(book())
        assertFalse(File(dir, "${ProfileStore.FILE_NAME}.tmp").exists())
    }

    @Test
    fun `未知字段不影响读取`() {
        // 以后给档案本加字段时，旧版本 App 读到新文件不能把账号全清掉。
        file.writeText("""{"version":1,"profiles":[],"futureField":{"nested":1}}""")

        assertEquals(ProfileBook(), store.load())
    }

    @Test
    fun `update 在旧内容上叠加，不丢已有账号`() {
        store.save(book())

        store.update { current ->
            current.copy(
                profiles = current.profiles.map { profile ->
                    profile.copy(accounts = profile.accounts + Account(id = "a3", username = "third"))
                },
            )
        }

        assertEquals(3, store.load().profile("local")!!.accounts.size)
    }

    @Test
    fun `过期时间随凭据一起往返`() {
        store.save(book())

        val credential = store.load().account("local", "a1")!!.credential!!
        assertTrue(credential.expiresAt > 0)
        assertEquals("c2VhbGVk", credential.sealed)
    }

    private fun book(): ProfileBook = ProfileBook(
        profiles = listOf(
            ServerProfile(
                id = "local",
                kind = ServerProfile.Kind.LOCAL,
                displayName = "本机",
                accounts = listOf(
                    Account(
                        id = "a1",
                        username = "owner",
                        credential = SealedCredential(sealed = "c2VhbGVk", expiresAt = 1_700_000_000_000),
                        lastUsedAt = 1_700_000_000_000,
                    ),
                    Account(id = "a2", username = "second"),
                ),
                lastUsedAccountId = "a1",
            ),
        ),
    )
}
