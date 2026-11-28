package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.StoredCookies
import com.elegantgx.deepseek.data.auth.StoredHost
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile

/**
 * 凭据加密的真机检查：Keystore 与 GCM 在 JVM 单测里跑不起来，只能在这里验。
 *
 * 验四件在真机上才成立的事：IV 确实每次随机、解回原文、AAD 换了必须解不开、
 * 密文改一位必须解不开；再走一遍 `ProfileStore + CredentialStore` 的真实落盘。
 *
 * 用独立的 `selfcheck` 档案，跑完删掉，不污染真实账号。
 */
internal object CredentialCheck {

    private const val PROFILE = "selfcheck"
    private const val ACCOUNT = "a1"

    fun run(profiles: ProfileStore, secretBox: SecretBox, log: (String) -> Unit) {
        try {
            val aad = "$PROFILE:$ACCOUNT".toByteArray()
            val plaintext = "selfcheck-cookie-占位-0123456789".toByteArray()

            val first = secretBox.seal(plaintext, aad)
            val second = secretBox.seal(plaintext, aad)
            require(!first.contentEquals(second)) { "两次加密结果相同——IV 被复用，GCM 的致命错误" }
            log("C1 同明文两次加密结果不同（Keystore 随机 IV）${first.size} / ${second.size} 字节")

            require(secretBox.open(first, aad).contentEquals(plaintext)) { "解密结果与原文不一致" }
            log("C2 解密回原文一致")

            val wrongAad = runCatching { secretBox.open(first, "$PROFILE:a2".toByteArray()) }
            require(wrongAad.isFailure) { "换了 AAD 仍能解开——绑定失效" }
            log("C3 换 AAD 解不开（${wrongAad.exceptionOrNull()?.javaClass?.simpleName}）")

            val tampered = first.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
            val tamperResult = runCatching { secretBox.open(tampered, aad) }
            require(tamperResult.isFailure) { "密文被改仍然解得开——完整性校验没生效" }
            log("C4 改动密文一位后解不开（${tamperResult.exceptionOrNull()?.javaClass?.simpleName}）")

            seed(profiles)
            val cookies = StoredCookies(
                hosts = listOf(StoredHost("127.0.0.1", listOf("chat_deepseek_session=selfcheck; Path=/"))),
            )
            val store = CredentialStore(profiles, secretBox)
            store.save(PROFILE, ACCOUNT, cookies, expiresAt = System.currentTimeMillis() + 60_000)

            require(store.load(PROFILE, ACCOUNT) == cookies) { "加密落盘再读回，内容不一致" }
            log("C5 凭据加密落盘后原样读回（CredentialStore → accounts.json → 解码）")
            log("凭据检查通过")
        } catch (e: Throwable) {
            log("✗ 凭据检查失败：${e.javaClass.simpleName}: ${e.message}")
        } finally {
            cleanup(profiles)
        }
    }

    private fun seed(profiles: ProfileStore) {
        profiles.update { book ->
            if (book.profile(PROFILE) != null) {
                book
            } else {
                book.copy(
                    profiles = book.profiles + ServerProfile(
                        id = PROFILE,
                        kind = ServerProfile.Kind.LOCAL,
                        displayName = "自检",
                        accounts = listOf(Account(id = ACCOUNT, username = "selfcheck")),
                    ),
                )
            }
        }
    }

    private fun cleanup(profiles: ProfileStore) {
        runCatching {
            profiles.update { book ->
                book.copy(profiles = book.profiles.filterNot { it.id == PROFILE })
            }
        }
    }
}
