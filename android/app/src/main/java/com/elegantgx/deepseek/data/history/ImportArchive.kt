package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** 导入进度：已处理会话数 / 总会话数（总数为第一次枚举 ZIP 目录后得出）。 */
typealias ImportProgress = (processed: Int, total: Int) -> Unit

/**
 * 检查 ZIP 格式、首个 manifest 条目及格式版本，对应 `importArchive.ts` 的 `checkArchiveFormat`。
 *
 * 必须在替换历史**之前**单独调用：校验失败时保留正在生成的回答，也不锁住会话修改。
 */
suspend fun checkArchiveFormat(source: ZipSource) = withContext(Dispatchers.IO) {
    val reader = ZipReader(source)
    if (!reader.isZipFile()) {
        fail(BackupError.Unrecognized)
    }
    try {
        val first = reader.entries().firstOrNull() ?: fail(BackupError.Unrecognized)
        if (first.path != MANIFEST_PATH) {
            fail(BackupError.Unrecognized)
        }
        checkManifest(readArchiveJson(reader, first))
    } catch (_: ArchiveException) {
        fail(BackupError.Incomplete)
    }
}

/**
 * 按会话读取 JSON 和对应文件，写入暂存，对应 `importArchive.ts` 的 `importArchive`。
 *
 * 也支持「会话 JSON → 该会话图片」交错排列、index 位于末尾的条目顺序。
 * 调用方负责先清空暂存，成功后替换正式数据，失败时清理暂存。
 */
suspend fun importArchive(
    source: ZipSource,
    staging: HistoryStaging,
    onProgress: ImportProgress? = null,
) = withContext(Dispatchers.IO) {
    try {
        importArchiveUnchecked(source, staging, onProgress)
    } catch (_: ArchiveException) {
        fail(BackupError.Incomplete)
    }
}

private suspend fun importArchiveUnchecked(
    source: ZipSource,
    staging: HistoryStaging,
    onProgress: ImportProgress?,
) {
    val reader = ZipReader(source)
    if (!reader.isZipFile()) {
        fail(BackupError.Unrecognized)
    }
    val entries = reader.entries()

    // 先枚举目录建立「会话 → 图片条目」映射；总数只有这时才知道。
    val filesBySession = LinkedHashMap<String, MutableList<ZipEntry>>()
    for (entry in entries) {
        val id = parseSessionPath(entry.path)
        if (id != null) {
            filesBySession[id] = ArrayList()
        } else {
            sessionOwnerOfFile(entry.path)?.let { owner -> filesBySession[owner]?.add(entry) }
        }
    }
    val totalSessions = filesBySession.size
    onProgress?.invoke(0, totalSessions)

    val imported = LinkedHashSet<String>()
    val firstImageOffset = HashMap<String, Long>()
    val fileSessions = LinkedHashMap<String, MutableSet<String>>()
    // 文件 ID → 从字节识别出的 MIME（识别不出时为空串，仍按图片处理）。
    val stored = LinkedHashMap<String, String>()
    var manifest = false
    var index: List<SessionIndexEntry>? = null
    var currentSessionId: String? = null

    val sessionBatch = ArrayList<com.elegantgx.deepseek.data.model.ChatSession>()
    var sessionBatchBytes = 0L
    val imageBatch = ArrayList<Pair<String, ByteArray>>()
    var imageBatchBytes = 0L

    suspend fun flushImages() {
        if (imageBatch.isEmpty()) {
            return
        }
        for ((id, bytes) in imageBatch) {
            staging.addFile(id, bytes)
        }
        imageBatch.clear()
        imageBatchBytes = 0
    }

    suspend fun flushSessions() {
        if (sessionBatch.isEmpty()) {
            return
        }
        flushImages()
        staging.addSessions(sessionBatch)
        sessionBatch.clear()
        sessionBatchBytes = 0
        if (imported.size < totalSessions) {
            onProgress?.invoke(imported.size, totalSessions)
        }
    }

    suspend fun saveImage(entry: ZipEntry, id: String) {
        // 同一图片在归档里可能重复出现；按偏移保留第一份，其余照常读完以校验 CRC。
        if (entry.offset >= (firstImageOffset[id] ?: Long.MAX_VALUE)) {
            reader.skip(entry)
            return
        }
        if (imageBatchBytes + entry.size > MAX_IMAGE_BATCH_BYTES) {
            flushImages()
        }
        val bytes = reader.readBytes(entry)
        val mime = imageType(bytes)
        imageBatch += id to bytes
        imageBatchBytes += bytes.size
        firstImageOffset[id] = entry.offset
        stored[id] = mime
        if (imageBatch.size >= MAX_IMAGE_BATCH_COUNT || imageBatchBytes >= MAX_IMAGE_BATCH_BYTES) {
            flushImages()
        }
    }

    for (entry in entries) {
        val path = entry.path
        val sessionId = parseSessionPath(path)
        if (!manifest) {
            if (path != MANIFEST_PATH) {
                fail(BackupError.Unrecognized)
            }
            checkManifest(readArchiveJson(reader, entry))
            manifest = true
        } else if (path == USER_PATH && index == null && imported.isEmpty()) {
            // 账号信息（已脱敏）不导入；文件可能缺失。
            reader.skip(entry)
        } else if (sessionId != null && index == null) {
            if (sessionBatchBytes + entry.size > MAX_SESSION_BATCH_BYTES) {
                flushSessions()
            }
            val local = toLocalSession(readSessionFile(readArchiveJson(reader, entry)))
            if (local.session.id != sessionId || sessionId in imported) {
                fail(BackupError.Incomplete)
            }
            imported += sessionId
            currentSessionId = sessionId
            for (fileEntry in filesBySession[sessionId].orEmpty()) {
                val id = local.images[fileEntry.path]
                if (id == null) {
                    reader.skip(fileEntry)
                } else {
                    saveImage(fileEntry, id)
                }
            }
            for (message in local.session.messages) {
                if (message !is Message.User) {
                    continue
                }
                for (attachment in message.files) {
                    fileSessions.getOrPut(attachment.id) { LinkedHashSet() } += sessionId
                }
            }
            sessionBatch += local.session
            sessionBatchBytes += entry.size
            if (sessionBatch.size >= MAX_SESSION_BATCH_COUNT || sessionBatchBytes >= MAX_SESSION_BATCH_BYTES) {
                flushSessions()
            }
        } else if (path == INDEX_PATH && index == null) {
            index = readSessionIndex(readArchiveJson(reader, entry))
            flushSessions()
        } else if (
            if (index != null) {
                // 附件正文已随所属会话处理，此处仍校验归档中的位置。
                (sessionOwnerOfFile(path) ?: "") !in imported
            } else {
                currentSessionId == null || !path.startsWith(sessionFilesDir(currentSessionId))
            }
        ) {
            fail(BackupError.Incomplete)
        }
    }

    if (!manifest) {
        fail(BackupError.Unrecognized)
    }
    // index 只列出成功写出的会话，与会话文件一一对应。
    val listed = index?.map { it.id }?.toSet()
    if (
        index == null ||
        listed == null ||
        listed.size != index.size ||
        listed.size != imported.size ||
        imported.any { it !in listed }
    ) {
        fail(BackupError.Incomplete)
    }
    flushSessions()

    val targetSessions = LinkedHashSet<String>()
    for ((id, type) in stored) {
        if (type.isEmpty()) {
            continue
        }
        fileSessions[id]?.let { targetSessions += it }
    }
    if (targetSessions.isNotEmpty()) {
        staging.updateTypes(stored, targetSessions)
    }
    if (totalSessions > 0) {
        onProgress?.invoke(imported.size, totalSessions)
    }
}

private fun readArchiveJson(reader: ZipReader, entry: ZipEntry): JsonElement {
    val text = String(reader.readBytes(entry), Charsets.UTF_8)
    return try {
        Json.parseToJsonElement(text)
    } catch (_: Exception) {
        fail(BackupError.InvalidJson)
    }
}

/**
 * 从原件字节补充图片 MIME（`importArchive.ts` 的 `imageType`）；识别不出返回空串，
 * 图片身份仍由归档的 `is_image` 决定——MIME 只影响之后上传时的 `Content-Type`。
 */
internal fun imageType(bytes: ByteArray): String {
    fun startsWith(vararg prefix: Int): Boolean = prefix.withIndex().all { (index, byte) ->
        index < bytes.size && (bytes[index].toInt() and 0xff) == byte
    }

    val header = String(bytes, 0, minOf(12, bytes.size), Charsets.ISO_8859_1)
    return when {
        startsWith(0xff, 0xd8, 0xff) -> "image/jpeg"
        startsWith(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> "image/png"
        header.startsWith("GIF87a") || header.startsWith("GIF89a") -> "image/gif"
        header.startsWith("RIFF") && header.length >= 12 && header.substring(8, 12) == "WEBP" -> "image/webp"
        startsWith(0x42, 0x4d) -> "image/bmp"
        startsWith(0x49, 0x49, 0x2a, 0) || startsWith(0x4d, 0x4d, 0, 0x2a) -> "image/tiff"
        header.length >= 12 &&
            header.substring(4, 8) == "ftyp" &&
            header.substring(8, 12) in listOf("avif", "avis") -> "image/avif"
        else -> ""
    }
}

private const val MAX_SESSION_BATCH_COUNT = 32
private const val MAX_SESSION_BATCH_BYTES = 2L * 1024 * 1024
private const val MAX_IMAGE_BATCH_COUNT = 16
private const val MAX_IMAGE_BATCH_BYTES = 4L * 1024 * 1024
