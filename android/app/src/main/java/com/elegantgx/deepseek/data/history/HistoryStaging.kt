package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.chat.ImportSessionsPayload
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.withBool
import com.elegantgx.deepseek.data.model.withString
import com.elegantgx.deepseek.data.model.withValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

/** 换过 ID 的待上传附件：`originalId` 是 ZIP 里的文件 ID，`id` 是本机新 ID。 */
class StagedFile(
    val originalId: String,
    val id: String,
    val name: String,
    val isImage: Boolean,
)

/** [HistoryStaging.remap] 的结果：要上传的附件，以及每个新 ID 的 MIME（上传时当 Content-Type）。 */
class RemapResult(val files: List<StagedFile>, val mimeTypes: Map<String, String>)

/**
 * 导入暂存，对应 `src/services/chat/db.ts` 的 `clearStaging` / `addStagingSessions` /
 * `saveStagingFiles` + `remapStagedIDs`。
 *
 * 网页端把暂存放浏览器内存；Android 把原件写进一个独立的暂存目录（复用 [LocalFiles]），
 * **会话本身也逐个写成文件**：[directory] 里按 ZIP 顺序生成递增序号的文件名，内存只留
 * id → 文件 + 摘要。原因是官方导出的归档能到几百 MiB，全部会话留在内存里会直接把 App
 * 撑到 OOM；改成逐会话落盘后，导入峰值只跟最大的单条会话有关。
 *
 * [directory] 为 null 时退化为全内存实现（JVM 单测用 `MemoryFiles`，没有真实目录），
 * 行为与落盘版一致。失败的导入只需要清掉这个目录，正式数据一个字节都没动过。
 *
 * 为什么附件必须换新 ID：归档里的文件 ID 可能正好等于服务端已有的附件 ID，直接上传会覆盖它；
 * 换新 ID 后即使导入失败回滚，旧会话引用的旧文件也仍然可用。
 */
class HistoryStaging(
    private val store: LocalFiles,
    private val ids: () -> String,
    private val directory: File? = null,
) {

    /** 内存模式下的会话，保持 ZIP 顺序。 */
    private val memory = LinkedHashMap<String, ChatSession>()

    /** 落盘模式的会话：id → 文件 + 摘要；会话 JSON 本身不在内存里。 */
    private val disk = LinkedHashMap<String, DiskSession>()

    /** 有原件的归档文件 ID（原件在 [store] 里）。 */
    private val staged = LinkedHashSet<String>()

    private var nextFile = 0L

    val isEmpty: Boolean get() = if (directory == null) memory.isEmpty() else disk.isEmpty()

    /** 提交后直接写进会话列表的摘要，顺序与归档一致。 */
    val summaries: List<ChatSummary>
        get() = if (directory == null) memory.values.map(::summaryOf) else disk.values.map { it.summary }

    /** 清空暂存：会话文件与已经落盘的原件一起删；目录里上次崩溃留下的散文件也一并清掉。 */
    suspend fun reset() {
        memory.clear()
        disk.clear()
        for (id in staged) {
            store.delete(id)
        }
        staged.clear()
        directory?.listFiles()?.forEach { it.delete() }
        nextFile = 0
    }

    /** 登记一条已转换好的会话；落盘模式下立刻写文件并只保留摘要。 */
    fun addSession(session: ChatSession) {
        if (directory == null) {
            memory[session.id] = session
            return
        }
        directory.mkdirs()
        val file = File(directory, "${nextFile++}.json")
        writeSession(file, session)
        disk[session.id] = DiskSession(file, summaryOf(session))
    }

    suspend fun addFile(id: String, bytes: ByteArray) {
        store.save(id, bytes)
        staged += id
    }

    suspend fun loadFile(id: String): ByteArray? = store.load(id)

    /** 回填 MIME，保留归档中的 `isImage` 标识；只处理本次导入涉及的会话。 */
    fun updateTypes(types: Map<String, String>, sessionIds: Set<String>) {
        if (directory == null) {
            for (id in sessionIds) {
                val session = memory[id] ?: continue
                memory[id] = withTypes(session, types)
            }
            return
        }
        for (id in sessionIds) {
            val entry = disk[id] ?: continue
            writeSession(entry.file, withTypes(readSession(entry.file), types))
        }
    }

    /**
     * 给所有附件换新 ID（包括没有原件的），返回需要上传的附件与各自的 MIME。
     * 调用方负责上传失败时删除已上传的那些，旧文件不受影响。
     */
    fun remap(): RemapResult {
        val next = HashMap<String, String>()

        fun assign(original: String): String = next.getOrPut(original) { ids() }

        // 先给有原件的文件分配 ID，与网页端 `remapStagedIDs` 的顺序一致。
        for (id in staged) {
            assign(id)
        }
        val metadata = LinkedHashMap<String, Pair<String, Boolean>>()
        val mimeTypes = LinkedHashMap<String, String>()

        fun remapSession(session: ChatSession): ChatSession {
            val messages = session.messages.map { message ->
                if (message !is Message.User || message.files.isEmpty()) {
                    message
                } else {
                    message.withFiles(
                        message.files.map { file ->
                            val newId = assign(file.id)
                            metadata[newId] = file.name to file.isImage
                            mimeTypes[newId] = file.mimeType
                            file.remapped(newId)
                        },
                    )
                }
            }
            return session.withMessages(messages)
        }

        if (directory == null) {
            for ((sessionId, session) in memory.entries.toList()) {
                memory[sessionId] = remapSession(session)
            }
        } else {
            for (entry in disk.values) {
                writeSession(entry.file, remapSession(readSession(entry.file)))
            }
        }

        val files = staged.map { original ->
            val id = next.getValue(original)
            val meta = metadata[id] ?: (id to false)
            StagedFile(original, id, meta.first, meta.second)
        }
        return RemapResult(files, mimeTypes)
    }

    /**
     * 生成 `{"sessions":[<file>,…]}` 的流式请求体：落盘模式下只记文件引用，
     * 写 socket 时才逐个读盘，不在这里把全部会话拼回一个字符串。
     */
    fun importPayload(): ImportSessionsPayload {
        if (directory == null) {
            return SessionsPayload(
                sessionIds = memory.keys.toList(),
                bodies = memory.values.map { session ->
                    ByteArrayJson(session.json.toString().toByteArray(Charsets.UTF_8))
                },
            )
        }
        return SessionsPayload(
            sessionIds = disk.keys.toList(),
            bodies = disk.values.map { FileJson(it.file) },
        )
    }

    private fun readSession(file: File): ChatSession =
        ChatSession.from(Json.parseToJsonElement(file.readText()).jsonObject)

    private fun writeSession(file: File, session: ChatSession) {
        file.writeText(session.json.toString(), Charsets.UTF_8)
    }

    private class DiskSession(val file: File, val summary: ChatSummary)
}

/** 一份会话 JSON 的写出来源；[byteLength] 必须与 [writeTo] 真正写出的字节数相等。 */
private sealed interface SessionJson {
    val byteLength: Long
    fun writeTo(out: OutputStream)
}

private class FileJson(private val file: File) : SessionJson {
    override val byteLength: Long get() = file.length()

    override fun writeTo(out: OutputStream) {
        FileInputStream(file).use { it.copyTo(out, COPY_BUFFER_BYTES) }
    }
}

private class ByteArrayJson(private val bytes: ByteArray) : SessionJson {
    override val byteLength: Long get() = bytes.size.toLong()

    override fun writeTo(out: OutputStream) {
        out.write(bytes)
    }
}

private class SessionsPayload(
    override val sessionIds: List<String>,
    private val bodies: List<SessionJson>,
) : ImportSessionsPayload {

    override val byteLength: Long =
        PAYLOAD_PREFIX.size + bodies.sumOf { it.byteLength } +
            (bodies.size - 1).coerceAtLeast(0) + PAYLOAD_SUFFIX.size

    override fun writeTo(out: OutputStream) {
        out.write(PAYLOAD_PREFIX)
        bodies.forEachIndexed { index, body ->
            if (index > 0) {
                out.write(PAYLOAD_SEPARATOR)
            }
            body.writeTo(out)
        }
        out.write(PAYLOAD_SUFFIX)
    }
}

/** `serverId = null`、`imageSizeChecked = false`：归档里的这些字段属于上一个实例。 */
private fun Attachment.remapped(newId: String): Attachment = Attachment(
    json
        .withString("id", newId)
        .withValue("serverId", JsonNull)
        .withBool("imageSizeChecked", false),
)

private fun withTypes(session: ChatSession, types: Map<String, String>): ChatSession =
    session.withMessages(
        session.messages.map { message ->
            if (message !is Message.User || message.files.isEmpty()) {
                message
            } else {
                message.withFiles(
                    message.files.map { file ->
                        types[file.id]?.let { file.withMimeType(it) } ?: file
                    },
                )
            }
        },
    )

private fun Attachment.withMimeType(mime: String): Attachment =
    Attachment(json.withString("mimeType", mime))

private fun summaryOf(session: ChatSession): ChatSummary = ChatSummary(
    id = session.id,
    title = session.title,
    createdAt = session.createdAt,
    updatedAt = session.updatedAt,
)

private val PAYLOAD_PREFIX = "{\"sessions\":[".toByteArray(Charsets.UTF_8)
private val PAYLOAD_SEPARATOR = ",".toByteArray(Charsets.UTF_8)
private val PAYLOAD_SUFFIX = "]}".toByteArray(Charsets.UTF_8)
private const val COPY_BUFFER_BYTES = 64 * 1024
