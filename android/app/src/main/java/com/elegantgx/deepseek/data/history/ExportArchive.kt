package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.time.LocalDate

/**
 * 组装归档，对应 `src/services/chat/history/exportArchive.ts`。
 *
 * 顺序：manifest → 逐会话（会话 JSON + 该会话的图片）→ index。会话与图片交错、index 位于
 * 末尾，是两端读端（`importArchive.ts` / Android `ImportArchive`）明确支持的顺序；这样整次
 * 导出只持有「一条会话 + 它的图片」，官方导出这种几百 MiB 的历史不会撑爆 ART 堆。
 *
 * 只写出**能拿到原件**的图片；非图片附件只有元数据。同一张图被多个会话引用时，每个会话
 * 目录各写一份（归档是自包含的，删掉一个会话目录不该让另一个会话的图失效）。
 */
suspend fun exportArchive(
    output: OutputStream,
    sessionIds: List<String>,
    loadSession: suspend (String) -> ChatSession,
    resolve: ResolveText = FIXED_TEXT_RESOLVER,
    loadImage: suspend (Attachment) -> ByteArray?,
) = withContext(Dispatchers.IO) {
    val writer = ZipWriter(output)
    writer.write(MANIFEST_PATH, manifestJson())

    val index = ArrayList<SessionIndexEntry>()
    for (id in sessionIds) {
        val session = loadSession(id)
        // 本会话要用的图片原件：处理后立刻释放，不跨会话累积。
        val originals = HashMap<String, ByteArray?>()
        for (message in session.messages) {
            if (message !is Message.User) {
                continue
            }
            for (file in message.files) {
                if (file.isImage && file.id !in originals) {
                    originals[file.id] = loadImage(file)
                }
            }
        }
        val sessionImages = LinkedHashMap<String, ByteArray>()
        val data = toSessionFile(
            original = session,
            resolve = resolve,
        ) { file ->
            val bytes = originals[file.id]
            if (bytes == null || !file.isImage) {
                null
            } else {
                imagePath(session.id, file.id, file.name).also { sessionImages[it] = bytes }
            }
        }
        // 会话 JSON 必须排在它自己的图片前面：读端按「会话 → 图片」的顺序校验归属。
        writer.write(sessionPath(session.id), sessionFileJson(data))
        for ((name, bytes) in sessionImages) {
            writer.write(name, bytes)
        }
        index += toIndexEntry(data)
    }

    writer.write(INDEX_PATH, sessionIndexJson(index))
    writer.finish()
}

/** 测试 / 小数据用：把整份归档收成字节数组；生产导出走流式版本。 */
suspend fun exportArchive(
    sessions: List<ChatSession>,
    resolve: ResolveText = FIXED_TEXT_RESOLVER,
    loadImage: suspend (Attachment) -> ByteArray?,
): ByteArray {
    val output = ByteArrayOutputStream()
    val byId = sessions.associateBy { it.id }
    exportArchive(output, sessions.map { it.id }, { byId.getValue(it) }, resolve, loadImage)
    return output.toByteArray()
}

/** 导出文件名：`deepseek_data-<日期>.zip`（日期取本地时区，与网页端一致）。 */
fun exportFileName(now: LocalDate = LocalDate.now()): String = "deepseek_data-${archiveDate(now)}.zip"

/**
 * 一次导出的结果：文件名（按日期）+ 落盘文件（生产环境）或内存字节（JVM 单测）。
 *
 * 大历史导出到 App 私有 cache 的临时文件，界面写进用户选的位置后调用 [discard] 删掉；
 * 这样即使归档几百 MiB，也不会在内存里攒出两份。
 */
class ExportedArchive internal constructor(
    val name: String,
    private val file: File?,
    private val bytes: ByteArray?,
) {
    internal constructor(name: String, file: File) : this(name, file, null)

    internal constructor(name: String, bytes: ByteArray) : this(name, null, bytes)

    val size: Long get() = file?.length() ?: bytes?.size?.toLong() ?: 0L

    /** 把归档拷到 [out]；临时文件不在这里删，调用方负责 [discard]。 */
    fun writeTo(out: OutputStream) {
        val source = file
        if (source != null) {
            FileInputStream(source).use { it.copyTo(out) }
        } else {
            out.write(bytes ?: ByteArray(0))
        }
    }

    /** 删掉临时文件；内存模式没有文件，什么都不做。 */
    fun discard() {
        file?.delete()
    }
}
