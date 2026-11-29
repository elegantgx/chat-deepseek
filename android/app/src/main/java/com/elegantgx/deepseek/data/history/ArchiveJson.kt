package com.elegantgx.deepseek.data.history

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 归档写出时的 JSON 形状，逐字段对齐 `format.ts` 与 `toArchive.ts` 的产物。
 *
 * 不用 kotlinx 的自动序列化：两个可空字段的处理不一样——`THINK.elapsed_secs`、`TOOL_OPEN.url`
 * 这类**必须显式写出 null**（`schema.ts` 用 `nullable(...)` 读，缺键会判不合法），
 * 而 `READ_LINK.url` 是可选的，写成 null 反而会让 Web 端读失败。手写才能把这两种区分清楚。
 */
fun manifestJson(): ByteArray = buildJsonObject {
    put("export_format_version", EXPORT_FORMAT_VERSION)
}.encode()

fun sessionFileJson(file: SessionFile): ByteArray = buildJsonObject {
    put("id", file.id)
    put("title", file.title?.let(::JsonPrimitive) ?: JsonNull)
    // 归档格式里有这个字段，但本项目不实现置顶；导出的永远是 false。
    put("pinned", false)
    put("current_message_id", file.currentMessageId)
    put("inserted_at", file.insertedAt)
    put("updated_at", file.updatedAt)
    put("messages", JsonArray(file.messages.map(::messageJson)))
}.encode()

fun sessionIndexJson(entries: List<SessionIndexEntry>): ByteArray = JsonArray(
    entries.map { entry ->
        buildJsonObject {
            put("id", entry.id)
            put("title", entry.title?.let(::JsonPrimitive) ?: JsonNull)
            put("pinned", false)
            put("message_count", entry.messageCount)
            put("inserted_at", entry.insertedAt)
            put("updated_at", entry.updatedAt)
        }
    },
).encode()

private fun messageJson(message: ChatMessage): JsonObject = buildJsonObject {
    put("id", message.id)
    put("parent_id", message.parentId?.let(::JsonPrimitive) ?: JsonNull)
    put("role", message.role.wire)
    put("status", message.status.wire)
    put("thinking_enabled", message.thinkingEnabled)
    put("search_enabled", message.searchEnabled)
    put("accumulated_token_usage", message.accumulatedTokenUsage)
    put("inserted_at", message.insertedAt)
    put("fragments", JsonArray(message.fragments.map(::fragmentJson)))
}

private fun fragmentJson(fragment: Fragment): JsonObject = when (fragment) {
    is Fragment.Request -> buildJsonObject {
        put("type", "REQUEST")
        put("content", fragment.content)
    }
    is Fragment.Response -> buildJsonObject {
        put("type", "RESPONSE")
        put("content", fragment.content)
    }
    is Fragment.TemplateResponse -> buildJsonObject {
        put("type", "TEMPLATE_RESPONSE")
        put("content", fragment.content)
    }
    is Fragment.Think -> buildJsonObject {
        put("type", "THINK")
        put("content", fragment.content)
        // 可空但必须存在：缺键会被读端判为不合法。
        put("elapsed_secs", fragment.elapsedSecs?.let(::JsonPrimitive) ?: JsonNull)
    }
    is Fragment.Tip -> buildJsonObject {
        put("type", "TIP")
        put("content", fragment.content)
        put("style", fragment.style.wire)
    }
    is Fragment.ContentRisk -> buildJsonObject {
        put("type", "CONTENT_RISK")
        put("content", fragment.content)
        put("style", fragment.style.wire)
    }
    is Fragment.PartialFileRead -> buildJsonObject {
        put("type", "PARTIAL_FILE_READ")
        put("ratio", fragment.ratio)
    }
    is Fragment.ToolSearch -> buildJsonObject {
        put("type", "TOOL_SEARCH")
        put("queries", JsonArray(fragment.queries.map(::JsonPrimitive)))
        put("results", JsonArray(fragment.results.map(::searchResultJson)))
        fragment.status?.let { put("status", it.wire) }
        stageMetadata(fragment.stageId, fragment.groupId)
    }
    is Fragment.ToolOpen -> buildJsonObject {
        put("type", "TOOL_OPEN")
        put("status", fragment.status.wire)
        put("url", fragment.url?.let(::JsonPrimitive) ?: JsonNull)
        put("title", fragment.title?.let(::JsonPrimitive) ?: JsonNull)
        put("snippet", fragment.snippet?.let(::JsonPrimitive) ?: JsonNull)
        put("site_name", fragment.siteName?.let(::JsonPrimitive) ?: JsonNull)
        put("published_at", fragment.publishedAt?.let(::JsonPrimitive) ?: JsonNull)
        stageMetadata(fragment.stageId, fragment.groupId)
    }
    is Fragment.ToolFind -> buildJsonObject {
        put("type", "TOOL_FIND")
        put("status", fragment.status.wire)
        fragment.pattern?.let { put("pattern", it) }
        stageMetadata(fragment.stageId, fragment.groupId)
    }
    is Fragment.ReadLink -> buildJsonObject {
        put("type", "READ_LINK")
        put(
            "results",
            JsonArray(
                fragment.results.map { result ->
                    buildJsonObject {
                        // 可选字段：只有真的有链接时才写，写 null 会让 Web 端解析失败。
                        result.url?.let { put("url", it) }
                        put("title", result.title?.let(::JsonPrimitive) ?: JsonNull)
                        put("signature", result.signature)
                    }
                },
            ),
        )
    }
    is Fragment.Files -> buildJsonObject {
        put("type", "FILE")
        put("files", JsonArray(fragment.files.map(::fileEntryJson)))
    }
    is Fragment.ToolImageSearch -> buildJsonObject {
        put("type", "TOOL_IMAGE_SEARCH")
        put("status", fragment.status.wire)
        fragment.imageIndexes?.let { indexes ->
            put("image_indexes", JsonArray(indexes.map(::JsonPrimitive)))
        }
        put(
            "results",
            JsonArray(
                fragment.results.map { result ->
                    buildJsonObject {
                        put("title", result.title)
                        put("source_page_url", result.sourcePageUrl)
                        put("snippet", result.snippet)
                        put("site_name", result.siteName?.let(::JsonPrimitive) ?: JsonNull)
                        put("published_at", result.publishedAt?.let(::JsonPrimitive) ?: JsonNull)
                    }
                },
            ),
        )
        stageMetadata(fragment.stageId, fragment.groupId)
    }
}

private fun JsonObjectBuilder.stageMetadata(stageId: Long?, groupId: Long?) {
    stageId?.let { put("stage_id", it) }
    groupId?.let { put("group_id", it) }
}

private fun searchResultJson(result: SearchResult): JsonObject = buildJsonObject {
    put("url", result.url)
    put("title", result.title)
    put("snippet", result.snippet)
    put("published_at", result.publishedAt?.let(::JsonPrimitive) ?: JsonNull)
    put("site_name", result.siteName?.let(::JsonPrimitive) ?: JsonNull)
    put("site_icon", result.siteIcon?.let(::JsonPrimitive) ?: JsonNull)
}

private fun fileEntryJson(file: FileEntry): JsonObject = buildJsonObject {
    put("id", file.id)
    put("file_name", file.fileName)
    put("file_size", file.fileSize)
    put("token_usage", file.tokenUsage?.let(::JsonPrimitive) ?: JsonNull)
    put("inserted_at", file.insertedAt)
    put("export_path", file.exportPath?.let(::JsonPrimitive) ?: JsonNull)
    put("is_image", file.isImage)
    put("width", file.width?.let(::JsonPrimitive) ?: JsonNull)
    put("height", file.height?.let(::JsonPrimitive) ?: JsonNull)
}

private fun JsonElement.encode(): ByteArray = toString().toByteArray(Charsets.UTF_8)
