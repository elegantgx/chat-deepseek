package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.logText

/**
 * 历史导入失败的原因，对应 `src/services/chat/history/errors.ts` 的七个 key。
 *
 * [message] 是数据层的 [UiText]：文案与 `src/i18n/zh.ts` 逐字一致（复用生成的
 * `strings_web.xml`），界面层按当前语言取；导入失败的原因既贴屏也进日志。
 */
enum class BackupError(val message: UiText) {
    InvalidJson(UiText.res(R.string.backup_invalid_json)),
    Unrecognized(UiText.res(R.string.backup_unrecognized)),
    NewerVersion(UiText.res(R.string.backup_newer_version)),
    InvalidVersion(UiText.res(R.string.backup_invalid_version)),
    Incomplete(UiText.res(R.string.backup_incomplete)),
    InvalidBranches(UiText.res(R.string.backup_invalid_branches)),
    InvalidFiles(UiText.res(R.string.backup_invalid_files)),
    TooLarge(UiText.res(R.string.android_import_too_large)),
    SessionTooLarge(UiText.res(R.string.android_import_session_too_large)),
}

/** 归档校验失败；`error` 是界面要显示的原因。 */
class BackupException(val error: BackupError) : Exception(error.message.logText())

internal fun fail(error: BackupError): Nothing = throw BackupException(error)

/** ZIP 结构损坏或使用了不支持的特性（`zipReader.ts` 的 `ArchiveError`）。 */
class ArchiveException : Exception("Invalid or unsupported history archive")

/** 归档超出 ZIP32 的表示范围，需要 ZIP64（`zipWriter.ts` 的 `ArchiveLimitError`）。 */
class ArchiveLimitException : Exception("History archive requires unsupported ZIP64 fields")
