package com.elegantgx.deepseek.data.history

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/**
 * 归档校验，逐条对照 `src/services/chat/history/schema.ts`。
 *
 * 两条不同的严格度，别合并：
 * - **容器与元数据**（清单、索引、会话头、消息头、附件条目）不合法就整个导入失败；
 * - **内容片段**认不出就丢掉，不能让一个没见过的 `TIP` 变体毁掉整份历史。
 *
 * 可选字段允许缺省，存在时必须合法；可空字段必须显式为 `null`（缺省不等于 null）。
 */

private val INVALID: Nothing get() = fail(BackupError.Incomplete)

private fun record(value: JsonElement?): JsonObject = value as? JsonObject ?: INVALID

private fun string(value: JsonElement?): String = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: INVALID

private fun boolean(value: JsonElement?): Boolean =
    (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: INVALID

/** JS 的 `Number.isFinite`：只认 JSON 数字，字符串与 null 都不算。 */
private fun number(value: JsonElement?): Double =
    (value as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: INVALID

/** 非负安全整数（u32 等）：与 `Number.isSafeInteger` 同义，`1.0` 视为整数。 */
private fun count(value: JsonElement?): Long {
    val parsed = number(value)
    if (parsed < 0 || parsed != floor(parsed) || parsed > MAX_SAFE_INTEGER) {
        INVALID
    }
    return parsed.toLong()
}

private fun time(value: JsonElement?): String {
    val text = string(value)
    parseArchiveTime(text)
    return text
}

private fun <T> nullable(read: (JsonElement?) -> T): (JsonElement?) -> T? = { value ->
    if (value is JsonNull) null else read(value)
}

private fun <T> list(read: (JsonElement?) -> T): (JsonElement?) -> List<T> = { value ->
    val array = value as? JsonArray ?: INVALID
    array.map(read)
}

private fun <T> oneOf(values: List<T>, wire: (T) -> String): (JsonElement?) -> T = { value ->
    val text = string(value)
    values.firstOrNull { wire(it) == text } ?: INVALID
}

private val tipStyle = oneOf(TipStyle.entries) { it.wire }
private val searchStatus = oneOf(ToolStatus.entries) { it.wire }
private val findStatus = oneOf(FindStatus.entries) { it.wire }

private fun toolMetadata(item: JsonObject, stage: Long?, group: Long?): Pair<Long?, Long?> =
    (if ("stage_id" in item) count(item["stage_id"]) else stage) to
        (if ("group_id" in item) count(item["group_id"]) else group)

private fun readSearchResult(value: JsonElement?): SearchResult {
    val item = record(value)
    return SearchResult(
        url = string(item["url"]),
        title = string(item["title"]),
        snippet = string(item["snippet"]),
        publishedAt = nullable(::time)(item["published_at"]),
        siteName = nullable(::string)(item["site_name"]),
        siteIcon = if ("site_icon" in item) nullable(::string)(item["site_icon"]) else null,
    )
}

private fun readImageSearchResult(value: JsonElement?): ImageSearchResult {
    val item = record(value)
    return ImageSearchResult(
        title = string(item["title"]),
        sourcePageUrl = string(item["source_page_url"]),
        snippet = string(item["snippet"]),
        siteName = nullable(::string)(item["site_name"]),
        publishedAt = nullable(::time)(item["published_at"]),
    )
}

private fun readFileEntry(value: JsonElement?): FileEntry {
    val item = record(value)
    return FileEntry(
        id = string(item["id"]),
        fileName = string(item["file_name"]),
        fileSize = count(item["file_size"]),
        tokenUsage = nullable(::count)(item["token_usage"]),
        insertedAt = time(item["inserted_at"]),
        exportPath = nullable(::string)(item["export_path"]),
        isImage = boolean(item["is_image"]),
        width = nullable(::count)(item["width"]),
        height = nullable(::count)(item["height"]),
    )
}

private fun readReadLinkResult(value: JsonElement?): ReadLinkResult {
    val entry = record(value)
    return ReadLinkResult(
        url = if ("url" in entry) string(entry["url"]) else null,
        title = if ("title" in entry) nullable(::string)(entry["title"]) else null,
        signature = string(entry["signature"]),
    )
}

private fun readFragment(value: JsonElement?): Fragment {
    val item = record(value)
    val stage = if ("stage_id" in item) count(item["stage_id"]) else null
    val group = if ("group_id" in item) count(item["group_id"]) else null
    val (stageId, groupId) = toolMetadata(item, stage, group)
    return when (val type = string(item["type"])) {
        "REQUEST" -> Fragment.Request(string(item["content"]))
        "RESPONSE" -> Fragment.Response(string(item["content"]))
        "TEMPLATE_RESPONSE" -> Fragment.TemplateResponse(string(item["content"]))
        "THINK" -> Fragment.Think(
            content = string(item["content"]),
            elapsedSecs = nullable(::number)(item["elapsed_secs"]),
        )
        "TIP" -> Fragment.Tip(string(item["content"]), tipStyle(item["style"]))
        "CONTENT_RISK" -> Fragment.ContentRisk(string(item["content"]), tipStyle(item["style"]))
        "PARTIAL_FILE_READ" -> {
            val ratio = number(item["ratio"])
            if (ratio < 0 || ratio > 100) {
                INVALID
            }
            Fragment.PartialFileRead(ratio)
        }
        "TOOL_SEARCH" -> Fragment.ToolSearch(
            queries = list(::string)(item["queries"]),
            results = list(::readSearchResult)(item["results"]),
            status = if ("status" in item) searchStatus(item["status"]) else null,
            stageId = stageId,
            groupId = groupId,
        )
        "TOOL_OPEN" -> Fragment.ToolOpen(
            status = searchStatus(item["status"]),
            url = nullable(::string)(item["url"]),
            title = nullable(::string)(item["title"]),
            snippet = if ("snippet" in item) nullable(::string)(item["snippet"]) else null,
            siteName = if ("site_name" in item) nullable(::string)(item["site_name"]) else null,
            publishedAt = nullable(::time)(item["published_at"]),
            stageId = stageId,
            groupId = groupId,
        )
        "TOOL_FIND" -> Fragment.ToolFind(
            status = findStatus(item["status"]),
            pattern = if ("pattern" in item) string(item["pattern"]) else null,
            stageId = stageId,
            groupId = groupId,
        )
        "READ_LINK" -> Fragment.ReadLink(list(::readReadLinkResult)(item["results"]))
        "FILE" -> Fragment.Files(list(::readFileEntry)(item["files"]))
        "TOOL_IMAGE_SEARCH" -> Fragment.ToolImageSearch(
            status = searchStatus(item["status"]),
            imageIndexes = if ("image_indexes" in item) list(::count)(item["image_indexes"]) else null,
            results = list(::readImageSearchResult)(item["results"]),
            stageId = stageId,
            groupId = groupId,
        )
        else -> INVALID
    }
}

/** 单个内容片段不兼容不影响其余消息；容器、元数据和后续消息树校验仍严格执行。 */
private fun fragment(value: JsonElement?): Fragment? = try {
    readFragment(value)
} catch (e: BackupException) {
    if (e.error == BackupError.Incomplete) null else throw e
}

private fun readMessage(value: JsonElement?): ChatMessage {
    val item = record(value)
    return ChatMessage(
        id = count(item["id"]),
        parentId = nullable(::count)(item["parent_id"]),
        role = oneOf(ChatRole.entries) { it.wire }(item["role"]),
        status = oneOf(ChatMessageStatus.entries) { it.wire }(item["status"]),
        thinkingEnabled = boolean(item["thinking_enabled"]),
        searchEnabled = boolean(item["search_enabled"]),
        accumulatedTokenUsage = count(item["accumulated_token_usage"]),
        insertedAt = time(item["inserted_at"]),
        fragments = list(::fragment)(item["fragments"]).filterNotNull(),
    )
}

/** 会话 ID 用于拼接条目名，不能含路径分隔符。 */
private fun sessionId(value: JsonElement?): String {
    val id = string(value)
    if (id.isEmpty() || id.contains('/') || id.contains('\\') || id == "." || id == "..") {
        INVALID
    }
    return id
}

/** 版本号用于校验归档格式兼容性。 */
fun checkManifest(value: JsonElement?) {
    val version = record(value)["export_format_version"]
    val parsed = (version as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    if (parsed != null && parsed > EXPORT_FORMAT_VERSION) {
        fail(BackupError.NewerVersion)
    }
    if (parsed != EXPORT_FORMAT_VERSION.toDouble()) {
        fail(BackupError.InvalidVersion)
    }
}

fun readSessionIndex(value: JsonElement?): List<SessionIndexEntry> = list { item ->
    val entry = record(item)
    SessionIndexEntry(
        id = sessionId(entry["id"]),
        title = nullable(::string)(entry["title"]),
        messageCount = count(entry["message_count"]),
        insertedAt = time(entry["inserted_at"]),
        updatedAt = time(entry["updated_at"]),
    )
}(value)

fun readSessionFile(value: JsonElement?): SessionFile {
    val item = record(value)
    return SessionFile(
        id = sessionId(item["id"]),
        title = nullable(::string)(item["title"]),
        currentMessageId = count(item["current_message_id"]),
        insertedAt = time(item["inserted_at"]),
        updatedAt = time(item["updated_at"]),
        messages = list(::readMessage)(item["messages"]),
    )
}

private const val MAX_SAFE_INTEGER: Double = 9.007199254740991E15
