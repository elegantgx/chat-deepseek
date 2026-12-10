package com.elegantgx.deepseek.data.crypto

import java.security.MessageDigest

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
