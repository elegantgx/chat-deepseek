package com.elegantgx.deepseek.data.crypto

/**
 * 「加密一段字节，并把它绑到一段 AAD 上」。
 *
 * 抽成接口的唯一理由是**可测性**：Android Keystore 只能在真机上跑，JVM 单测用
 * `src/test` 里的假实现顶替，上层（凭据读写）照样能得到覆盖。产品代码里不放假实现，
 * 免得哪天被误用成真的。
 *
 * AAD 是硬要求的：同一份明文挪到别的账号下，用别的 AAD 就必须解不开，而不是悄悄解开。
 */
interface SecretBox {

    fun seal(plaintext: ByteArray, aad: ByteArray): ByteArray

    /** AAD 不匹配、密文被改、密钥丢失都会抛异常；调用方一律按「没有凭据」处理。 */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray
}
