package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.LocalDate

/**
 * 组装归档，对应 `src/services/chat/history/exportArchive.ts`。
 *
 * 顺序与 Web 一致：manifest → 全部会话 JSON → index → 全部图片。没有账号信息。
 * 只写出**能拿到原件**的图片；非图片附件只有元数据。同一张图被多个会话引用时，
 * 每个会话目录各写一份（归档是自包含的，删掉一个会话目录不该让另一个会话的图失效）。
 */
suspend fun exportArchive(
    sessions: List<ChatSession>,
    resolve: ResolveText = FIXED_TEXT_RESOLVER,
    loadImage: suspend (Attachment) -> ByteArray?,
): ByteArray = withContext(Dispatchers.IO) {
    val output = ByteArrayOutputStream()
    val writer = ZipWriter(output)
    writer.write(MANIFEST_PATH, manifestJson())

    val index = ArrayList<SessionIndexEntry>()
    val images = ArrayList<Pair<String, ByteArray>>()
    val originals = HashMap<String, ByteArray?>()
    for (session in sessions) {
        // 先收集本会话需要的原件，再转换：转换阶段是同步的，不能在导出途中回头读网络。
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
        writer.write(sessionPath(session.id), sessionFileJson(data))
        for ((name, bytes) in sessionImages) {
            images += name to bytes
        }
        index += toIndexEntry(data)
    }
    writer.write(INDEX_PATH, sessionIndexJson(index))
    for ((name, bytes) in images) {
        writer.write(name, bytes)
    }
    writer.finish()
    output.toByteArray()
}

/** 导出文件名：`deepseek_data-<日期>.zip`（日期取本地时区，与网页端一致）。 */
fun exportFileName(now: LocalDate = LocalDate.now()): String = "deepseek_data-${archiveDate(now)}.zip"

/** 一次导出的结果：文件名（按日期）+ 归档字节。界面负责写到用户选的位置。 */
class ExportedArchive(val name: String, val bytes: ByteArray)
