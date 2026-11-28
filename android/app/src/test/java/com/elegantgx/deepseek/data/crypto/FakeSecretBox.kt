package com.elegantgx.deepseek.data.crypto

import java.security.MessageDigest

/**
 * JVM 单测用的假实现：可逆、绑 AAD、改动任一位就解不开。
 *
 * **只在 test 源集里**：产品代码不放假实现，免得哪天被误用成真的。
 * 它不假装安全，只提供上层需要的语义（AAD 绑定 + 篡改必失败），真加密由真机自检覆盖。
 */
internal class FakeSecretBox : SecretBox {

    override fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray =
        byteArrayOf(MARK) + digest(aad) + digest(plaintext) + plaintext

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size > DIGEST * 2 && sealed[0] == MARK) { "密文格式不对" }
        require(sealed.copyOfRange(1, 1 + DIGEST).contentEquals(digest(aad))) { "AAD 不匹配" }
        val plaintext = sealed.copyOfRange(1 + DIGEST * 2, sealed.size)
        require(sealed.copyOfRange(1 + DIGEST, 1 + DIGEST * 2).contentEquals(digest(plaintext))) {
            "密文被改动"
        }
        return plaintext
    }

    private fun digest(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    companion object {
        const val MARK: Byte = 0x7F
        const val DIGEST = 32
    }
}
