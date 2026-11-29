package com.elegantgx.deepseek.data.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「附件失效」这一类 400 的识别，对应 `errors.ts` 的 `getFileErrorCode` / `extractFileIds`。
 *
 * 这里的正则是抄上游报错原文的：服务端只给 message 文本，没有结构化错误码，
 * 写宽了会把别的 400 当成可自愈，写窄了用户只能手动重新选文件。
 */
class FileErrorsTest {

    @Test
    fun `三种失效文案都能认出来`() {
        assertEquals(
            "fileIdMissing",
            fileErrorCode(api(400, "file_ids do not exist or are not created under your account")),
        )
        assertEquals("fileDataMissing", fileErrorCode(api(400, "file data not found for file_id: file-api-1")))
        assertEquals(
            "invalidFileId",
            fileErrorCode(api(400, "messages.1.content.0.source.file_id: invalid file_id")),
        )
    }

    @Test
    fun `非 400 与其它 400 不当作附件失效`() {
        assertNull(fileErrorCode(api(500, "file data not found for file_id")))
        assertNull(fileErrorCode(api(400, "invalid_request")))
        assertNull(fileErrorCode(api(429, "rate limited")))
    }

    @Test
    fun `从报错里抠出服务端文件 id`() {
        val message = "file file-api-abc-123 not found; also file-api-abc-123 and file-api-zzz"
        assertEquals(setOf("file-api-abc-123", "file-api-zzz"), extractFileIds(message))
        assertTrue(extractFileIds("没有 id").isEmpty())
    }

    @Test
    fun `只有网络与 5xx、429 值得重试`() {
        assertTrue(isRetryableUploadError(api(0, "连不上服务器")))
        assertTrue(isRetryableUploadError(api(429, "rate limited")))
        assertTrue(isRetryableUploadError(api(503, "server busy")))
        assertFalse(isRetryableUploadError(api(400, "file_too_large")))
        assertFalse(isRetryableUploadError(api(413, "too large")))
    }

    private fun api(status: Int, message: String) = ApiException(status, "code", message)
}
