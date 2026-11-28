package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.data.crypto.FakeSecretBox
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileBook
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 守的是「凭据这一层的失败必须都归一成未登录」：过期、AAD 不符、密文被改、
 * 以及「清掉一个账号不能碰到另一个账号」。
 *
 * 加密本身是假的（[FakeSecretBox]），真 Keystore 的行为由真机自检覆盖。
 */
class CredentialStoreTest {

    private val dir: File = Files.createTempDirectory("credential-store").toFile()
    private val profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
    private var clock = 1_700_000_000_000L
    private val store = CredentialStore(profiles, FakeSecretBox(), now = { clock })

    @AfterTest
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun `保存后能原样读回`() {
        seed()
        val cookies = cookies("chat_deepseek_session=abc")

        store.save(PROFILE, A1, cookies, expiresAt = clock + DAY)

        assertEquals(cookies, store.load(PROFILE, A1))
    }

    @Test
    fun `过期凭据读不出来，并且被清掉`() {
        seed()
        store.save(PROFILE, A1, cookies("chat_deepseek_session=abc"), expiresAt = clock - 1)

        assertNull(store.load(PROFILE, A1))
        assertNull(credentialOf(A1), "过期凭据不能留在盘上，否则每次启动都白试一次解密")
    }

    @Test
    fun `密文挪到另一个账号下解不开`() {
        seed()
        store.save(PROFILE, A1, cookies("chat_deepseek_session=abc"), expiresAt = clock + DAY)
        val stolen = credentialOf(A1)!!
        // 模拟「把 a1 的密文手工挪到 a2」
        profiles.update { book ->
            book.copy(
                profiles = book.profiles.map { profile ->
                    profile.copy(
                        accounts = profile.accounts.map {
                            if (it.id == A2) it.copy(credential = stolen) else it
                        },
                    )
                },
            )
        }

        assertNull(store.load(PROFILE, A2), "AAD 含 accountId，换了账号必须解不开")
    }

    @Test
    fun `密文被改动后读不出来`() {
        seed()
        store.save(PROFILE, A1, cookies("chat_deepseek_session=abc"), expiresAt = clock + DAY)
        val sealed = credentialOf(A1)!!.sealed
        val bytes = Base64.getDecoder().decode(sealed).also { it[it.lastIndex] = (it.last() + 1).toByte() }
        profiles.update { book ->
            book.copy(
                profiles = book.profiles.map { profile ->
                    profile.copy(
                        accounts = profile.accounts.map {
                            if (it.id == A1) {
                                it.copy(credential = credentialOf(A1)!!.copy(sealed = Base64.getEncoder().encodeToString(bytes)))
                            } else {
                                it
                            }
                        },
                    )
                },
            )
        }

        assertNull(store.load(PROFILE, A1))
    }

    @Test
    fun `清除只删凭据，账号与用户名留着`() {
        seed()
        store.save(PROFILE, A1, cookies("chat_deepseek_session=abc"), expiresAt = clock + DAY)

        store.clear(PROFILE, A1)

        assertNull(store.load(PROFILE, A1))
        val account = profiles.load().account(PROFILE, A1)
        assertNotNull(account, "401 之后不应删账号")
        assertEquals("owner", account.username)
    }

    @Test
    fun `清掉一个账号不影响另一个账号`() {
        seed()
        store.save(PROFILE, A1, cookies("chat_deepseek_session=abc"), expiresAt = clock + DAY)
        store.save(PROFILE, A2, cookies("chat_deepseek_session=def"), expiresAt = clock + DAY)

        store.clear(PROFILE, A1)

        assertNull(store.load(PROFILE, A1))
        assertEquals(cookies("chat_deepseek_session=def"), store.load(PROFILE, A2))
    }

    private fun credentialOf(accountId: String) =
        profiles.load().account(PROFILE, accountId)?.credential

    private fun cookies(header: String) = StoredCookies(
        hosts = listOf(StoredHost(host = "127.0.0.1", setCookie = listOf("$header; Path=/; HttpOnly"))),
    )

    private fun seed() {
        profiles.save(
            ProfileBook(
                profiles = listOf(
                    ServerProfile(
                        id = PROFILE,
                        kind = ServerProfile.Kind.LOCAL,
                        displayName = "本机",
                        accounts = listOf(
                            Account(id = A1, username = "owner"),
                            Account(id = A2, username = "second"),
                        ),
                    ),
                ),
            ),
        )
    }

    private companion object {
        const val PROFILE = "local"
        const val A1 = "a1"
        const val A2 = "a2"
        const val DAY = 24L * 60 * 60 * 1000
    }
}
