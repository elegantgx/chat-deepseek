package com.elegantgx.deepseek.data.net

/**
 * 「附件 file_id 失效」这一类 400 的识别，对应 `src/services/api/errors.ts` 的
 * `getFileErrorCode` / `extractFileIds` / `isRetryableApiError`。
 *
 * 服务端代理模式下，上游报错里点名的可能是 DeepSeek 的远端 id；调用方匹配不到本地附件时
 * 会退化为「重置本轮全部附件」，所以这里只负责把 id 原样抠出来，不做判断。
 */
private val FILE_ERROR_PATTERNS = listOf(
    "fileIdMissing" to Regex("file_ids do not exist or are not created under your account", RegexOption.IGNORE_CASE),
    "fileDataMissing" to Regex("file data not found for file_id", RegexOption.IGNORE_CASE),
    "invalidFileId" to Regex("\\.source\\.file_id: invalid file_id", RegexOption.IGNORE_CASE),
)

/** 本地有原件时，这些错误重传一次就能自愈；其余 400 原样报给用户。 */
fun fileErrorCode(error: ApiException): String? {
    if (error.status != 400) {
        return null
    }
    val message = error.message.orEmpty()
    return FILE_ERROR_PATTERNS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(message) }?.first
}

/** 报错里出现的服务端文件 id（`file-api-...`），用于只重置真正失效的那几个附件。 */
fun extractFileIds(message: String): Set<String> =
    Regex("file-api-[\\w-]+").findAll(message).map { it.value }.toSet()

/**
 * 上传失败后是否值得让用户点「重试」：没到服务端、限流、服务端繁忙都可能下一次就好；
 * 4xx（格式不支持、配额、解析失败）重试也是同样结果。
 */
fun isRetryableUploadError(error: ApiException): Boolean =
    error.isNetwork || error.status == 429 || error.status >= 500
