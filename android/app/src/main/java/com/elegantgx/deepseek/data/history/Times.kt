package com.elegantgx.deepseek.data.history

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 归档时间的读写（`schema.ts` 的 `time` 与 `toArchive.ts` 的 `iso`）。
 *
 * 归档里只接受 `Z` 结尾的 UTC 时间，小数秒位数不定；本地消息只存毫秒，
 * 所以导入时按毫秒截断，导出时固定写成三位小数——与 `Date.toISOString()` 的格式一致，
 * 这样同一份归档在 Web 与 Android 之间来回搬，时间字符串不会每轮都变一次。
 */
private val TIME_PATTERN = Regex("(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})(?:\\.(\\d+))?Z")

private val ISO_MILLIS: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** 校验并解析成毫秒时间戳；格式或日历不成立时按「内容不完整」处理。 */
fun parseArchiveTime(value: String): Long {
    val match = TIME_PATTERN.matchEntire(value) ?: fail(BackupError.Incomplete)
    val fraction = match.groupValues[2].padEnd(3, '0').take(3)
    val normalized = match.groupValues[1] + "." + fraction + "Z"
    val instant = try {
        Instant.parse(normalized)
    } catch (_: DateTimeParseException) {
        fail(BackupError.Incomplete)
    }
    // 回写一次确认日历成立（例如 2 月 30 日会被 Date/Instant 拒绝）。
    if (ISO_MILLIS.format(instant) != normalized) {
        fail(BackupError.Incomplete)
    }
    return instant.toEpochMilli()
}

/** 毫秒时间戳 → 归档时间字符串。 */
fun archiveTime(ms: Long): String = ISO_MILLIS.format(Instant.ofEpochMilli(ms))

/**
 * 尽力解析一个可能来自服务端任意格式的时间（`toArchive.ts` 的 `isoOrNull`）。
 * 解析不了就返回 null —— 来源日期只用于展示，宁可少一个时间也不让导出失败。
 */
fun parseLooseTime(value: String?): Long? {
    val text = value?.trim()
    if (text.isNullOrEmpty()) {
        return null
    }
    runCatching { return Instant.parse(text).toEpochMilli() }
    runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
    runCatching { return LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }
    return null
}

/** `deepseek_data-<日期>.zip` 的日期部分（本地时区，与网页端 `formatDate` 一致）。 */
fun archiveDate(now: LocalDate): String {
    val month = now.monthValue.toString().padStart(2, '0')
    val day = now.dayOfMonth.toString().padStart(2, '0')
    return "${now.year.toString().padStart(4, '0')}-$month-$day"
}
