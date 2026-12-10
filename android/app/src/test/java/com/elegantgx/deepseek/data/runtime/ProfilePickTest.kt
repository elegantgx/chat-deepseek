package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileBook
import com.elegantgx.deepseek.data.profile.SealedCredential
import com.elegantgx.deepseek.data.profile.ServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilePickTest {

    @Test
    fun 最近用过的那台优先_哪怕它已经登出() {
        val local = profile(
            id = "local",
            kind = ServerProfile.Kind.LOCAL,
            lastUsedAt = 300,
            credential = null,
        )
        val remote = profile(
            id = "remote:trixie",
            kind = ServerProfile.Kind.REMOTE,
            origin = "https://trixie.example.com",
            lastUsedAt = 200,
            credential = SealedCredential("sealed", Long.MAX_VALUE),
        )

        val picked = pickLastUsed(ProfileBook(profiles = listOf(remote, local)))

        assertEquals("local", picked?.profile?.id)
        assertFalse(picked!!.account.hasLiveCredential())
    }

    @Test
    fun `本机恢复优先用 lastUsedAccountId，失效再退回最近登录`() {
        val profile = ServerProfile(
            id = "local",
            kind = ServerProfile.Kind.LOCAL,
            displayName = "本机",
            accounts = listOf(
                Account(id = "u1", username = "owner", lastUsedAt = 100),
                Account(id = "u2", username = "bob", lastUsedAt = 300),
            ),
            lastUsedAccountId = "u1",
        )
        assertEquals("u1", profile.lastUsedAccount()?.id)

        val fallback = profile.copy(lastUsedAccountId = "gone")
        assertEquals("u2", fallback.lastUsedAccount()?.id)
    }

    @Test
    fun 没有账号时没有候选() {
        assertNull(pickLastUsed(ProfileBook()))
        assertNull(
            pickLastUsed(
                ProfileBook(profiles = listOf(ServerProfile("empty", ServerProfile.Kind.LOCAL, "本机"))),
            ),
        )
    }

    @Test
    fun 过期凭据不算在线凭据() {
        val expired = Account(
            id = "owner",
            username = "owner",
            credential = SealedCredential("sealed", 1_000),
            lastUsedAt = 1,
        )
        assertFalse(expired.hasLiveCredential(now = 2_000))
        assertTrue(expired.hasLiveCredential(now = 500))
        assertFalse(Account(id = "owner", username = "owner").hasLiveCredential())
    }

    private fun profile(
        id: String,
        kind: ServerProfile.Kind,
        origin: String? = null,
        lastUsedAt: Long,
        credential: SealedCredential?,
    ): ServerProfile = ServerProfile(
        id = id,
        kind = kind,
        displayName = id,
        origin = origin,
        accounts = listOf(
            Account(id = "owner", username = "owner", credential = credential, lastUsedAt = lastUsedAt),
        ),
    )
}
