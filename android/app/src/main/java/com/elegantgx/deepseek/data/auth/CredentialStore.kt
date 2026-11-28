package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.SealedCredential
import kotlinx.serialization.json.Json
import java.util.Base64

/**
 * 账号凭据的读写：把 [StoredCookies] 加密后挂到 `accounts.json` 里那个账号上。
 *
 * AAD 固定为 `profileId:accountId`：**把密文挪到另一个账号下必须解不开**，而不是悄悄生效。
 * 这里所有失败都归一到「没有凭据」——解不开、过期、坏 base64 都等同于未登录，
 * 让上层只有一条路径（要求重新登录），不必区分十种加密错误。
 */
class CredentialStore(
    private val profiles: ProfileStore,
    private val secretBox: SecretBox,
    private val now: () -> Long = System::currentTimeMillis,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    /** 没有凭据、已过期、或解不开 → null（并顺手清掉坏数据）。 */
    fun load(profileId: String, accountId: String): StoredCookies? {
        val credential = profiles.load().account(profileId, accountId)?.credential ?: return null
        if (credential.expiresAt <= now()) {
            clear(profileId, accountId)
            return null
        }
        val cookies = runCatching {
            val sealed = Base64.getDecoder().decode(credential.sealed)
            val plain = secretBox.open(sealed, aad(profileId, accountId))
            json.decodeFromString(StoredCookies.serializer(), plain.toString(Charsets.UTF_8))
        }.getOrNull()
        if (cookies == null) {
            // Keystore key 被清（换机、清数据、指纹变更）或密文被改都会走到这里：
            // 留着坏凭据只会让每次启动都白试一次解密。
            clear(profileId, accountId)
        }
        return cookies
    }

    /**
     * 登录成功后写入。[expiresAt] 用服务端返回的会话过期时间，而不是从 cookie 里猜。
     */
    fun save(profileId: String, accountId: String, cookies: StoredCookies, expiresAt: Long) {
        val plain = json.encodeToString(StoredCookies.serializer(), cookies).toByteArray(Charsets.UTF_8)
        val sealed = Base64.getEncoder().encodeToString(secretBox.seal(plain, aad(profileId, accountId)))
        update(profileId, accountId) {
            it.copy(credential = SealedCredential(sealed = sealed, expiresAt = expiresAt), lastUsedAt = now())
        }
    }

    /** 退出或 401：删凭据，**保留账号与用户名**（文档要求：不删账号、不静默降级）。 */
    fun clear(profileId: String, accountId: String) {
        update(profileId, accountId) { it.copy(credential = null) }
    }

    private fun update(profileId: String, accountId: String, change: (com.elegantgx.deepseek.data.profile.Account) -> com.elegantgx.deepseek.data.profile.Account) {
        profiles.update { book ->
            book.copy(
                profiles = book.profiles.map { profile ->
                    if (profile.id != profileId) {
                        profile
                    } else {
                        profile.copy(
                            accounts = profile.accounts.map { account ->
                                if (account.id == accountId) change(account) else account
                            },
                        )
                    }
                },
            )
        }
    }

    private fun aad(profileId: String, accountId: String): ByteArray =
        "$profileId:$accountId".toByteArray(Charsets.UTF_8)
}
