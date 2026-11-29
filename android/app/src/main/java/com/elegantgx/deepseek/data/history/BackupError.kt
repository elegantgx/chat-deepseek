package com.elegantgx.deepseek.data.history

/**
 * 历史导入失败的原因，对应 `src/services/chat/history/errors.ts` 的七个 key。
 *
 * 文案与 `src/i18n/zh.ts` 逐字一致：Android 还没有 i18n 框架（见 `AGENTS.md` §8），
 * 界面直接用中文；导入失败只能提示「失败」，原因用于日志与排查，导出失败会带出原因。
 */
enum class BackupError(val message: String) {
    InvalidJson("文件不是有效的 JSON"),
    Unrecognized("无法识别该文件，请选择 DeepSeek 导出的历史对话 ZIP 文件"),
    NewerVersion("文件版本过新，请升级后再导入"),
    InvalidVersion("文件版本无效，无法导入"),
    Incomplete("文件内容不完整，无法导入"),
    InvalidBranches("文件中的消息分支已损坏，无法导入"),
    InvalidFiles("文件中的附件数据已损坏，无法导入"),
}

/** 归档校验失败；`error` 是界面要显示的原因。 */
class BackupException(val error: BackupError) : Exception(error.message)

internal fun fail(error: BackupError): Nothing = throw BackupException(error)

/** ZIP 结构损坏或使用了不支持的特性（`zipReader.ts` 的 `ArchiveError`）。 */
class ArchiveException : Exception("Invalid or unsupported history archive")

/** 归档超出 ZIP32 的表示范围，需要 ZIP64（`zipWriter.ts` 的 `ArchiveLimitError`）。 */
class ArchiveLimitException : Exception("History archive requires unsupported ZIP64 fields")
