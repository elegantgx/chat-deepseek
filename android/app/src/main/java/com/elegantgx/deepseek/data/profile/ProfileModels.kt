package com.elegantgx.deepseek.data.profile

import kotlinx.serialization.Serializable

/**
 * 档案与账号的落盘模型（`accounts.json`）。
 *
 * 结构按「一档多账号」定死（见 `docs/android-product.md` §3）：`profileId + accountId` 是复合键，
 * 每个账号一套独立凭据。眼下只用到「一个本机档案 → 一个账号」，但 schema 不将就，
 * 免得以后加账号要迁移。
 *
 * 四条硬约束直接体现在字段上：
 * - **LOCAL 不存 origin**：端口由 ipc 运行时决定，存下来只会过期；
 * - **没有密码字段**：只留 cookie，密码用完就扔；
 * - **凭据只存密文**（[SealedCredential.sealed]），明文 cookie 永不落盘；
 * - **过期时间跟着凭据走**，401 或过期即清理，不从 cookie 里反推。
 */
@Serializable
data class ProfileBook(
    val version: Int = VERSION,
    val profiles: List<ServerProfile> = emptyList(),
) {

    fun profile(id: String): ServerProfile? = profiles.firstOrNull { it.id == id }

    fun account(profileId: String, accountId: String): Account? =
        profile(profileId)?.accounts?.firstOrNull { it.id == accountId }

    companion object {
        /** 结构变更时 +1 并在 [ProfileStore] 里写迁移；现在只有 1。 */
        const val VERSION = 1
    }
}

@Serializable
data class ServerProfile(
    val id: String,
    val kind: Kind,
    val displayName: String,
    /** 仅 [Kind.REMOTE] 有值；[Kind.LOCAL] 恒为 null。 */
    val origin: String? = null,
    val accounts: List<Account> = emptyList(),
    val lastUsedAccountId: String? = null,
) {

    @Serializable
    enum class Kind { LOCAL, REMOTE }
}

/**
 * 一个账号。不重复存 `profileId`：它由所属 [ServerProfile] 决定，同一件事存两份迟早会不一致
 * （加密的 AAD 也是 `profileId + accountId` 现算的）。
 */
@Serializable
data class Account(
    val id: String,
    val username: String,
    val displayName: String = "",
    val credential: SealedCredential? = null,
    val lastUsedAt: Long = 0,
)

/**
 * 加密后的 HTTP 会话凭据。
 *
 * 密钥在 Android Keystore 里（`data/crypto/SecretBox`），密文里带 IV；AAD 用
 * `profileId + accountId`，所以把某个账号的密文挪到另一个账号下会解密失败，而不是悄悄生效。
 */
@Serializable
data class SealedCredential(
    /** base64(iv ‖ 密文)。 */
    val sealed: String,
    /** 服务端会话过期时间（毫秒），用于「还没请求就知道过期了」。 */
    val expiresAt: Long,
)
