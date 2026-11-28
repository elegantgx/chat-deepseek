package com.elegantgx.deepseek.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore 里的 AES-256-GCM。密钥不可导出，只在本机、只在本 App 的进程里可用。
 *
 * 为什么不用 `androidx.security:security-crypto`：那个库 2025 年整体废弃了
 * （`EncryptedSharedPreferences`/`EncryptedFile`/`MasterKey` 全标 deprecated，1.1.0 停止支持，
 * 官方没有 drop-in 替代）。为什么不用 Tink：这个场景只有一个 key、一种算法、一份 65 字节的
 * 凭据，用不上它的 keyset 管理与算法协商，却要多背 1 MB 与一份 keyset 的生命周期。
 *
 * IV 复用是 GCM 最致命的错误（同一 IV 下两段密文能反推出明文异或），这里靠机制堵死：
 * [KeyGenParameterSpec.Builder.setRandomizedEncryptionRequired] 为 true 时，Keystore
 * **拒绝**调用方在加密时指定 IV，必须由它生成随机 IV——所以 [seal] 故意不传 GCMParameterSpec。
 */
class KeystoreSecretBox(
    private val alias: String = DEFAULT_ALIAS,
) : SecretBox {

    // lazy 默认线程安全：并发首用时只会造一次 key。
    private val key: SecretKey by lazy { loadOrCreateKey() }

    override fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        // cipher.iv 由 Keystore 生成；不自己造 IV，也不允许调用方指定。
        val iv = cipher.iv
        require(iv.size in MIN_IV_SIZE..MAX_IV_SIZE) { "Keystore 返回的 IV 长度异常：${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(HEADER_SIZE + iv.size + ciphertext.size).also { out ->
            out[0] = FORMAT_VERSION
            out[1] = iv.size.toByte()
            iv.copyInto(out, HEADER_SIZE)
            ciphertext.copyInto(out, HEADER_SIZE + iv.size)
        }
    }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size > HEADER_SIZE) { "密文太短" }
        require(sealed[0] == FORMAT_VERSION) { "未知的密文格式版本 ${sealed[0]}" }
        val ivSize = sealed[1].toInt()
        require(ivSize in MIN_IV_SIZE..MAX_IV_SIZE && sealed.size > HEADER_SIZE + ivSize) {
            "IV 长度异常：$ivSize"
        }
        val iv = sealed.copyOfRange(HEADER_SIZE, HEADER_SIZE + ivSize)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed, HEADER_SIZE + ivSize, sealed.size - HEADER_SIZE - ivSize)
    }

    private fun loadOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    // 显式写出来：这是「IV 不可能被复用」的机制保证，不是默认值碰运气。
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "chat-deepseek-credentials"

        /** 没有 IV 的版本可升：换算法时靠它识别旧密文。 */
        const val TRANSFORMATION = "AES/GCM/NoPadding"

        /** [sealed] 的布局：版本(1) ‖ IV 长度(1) ‖ IV ‖ 密文。 */
        const val FORMAT_VERSION: Byte = 1
        const val HEADER_SIZE = 2
        const val TAG_BITS = 128
        const val MIN_IV_SIZE = 12
        const val MAX_IV_SIZE = 16
    }
}
