package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.withBool
import com.elegantgx.deepseek.data.model.withString
import com.elegantgx.deepseek.data.model.withValue
import kotlinx.serialization.json.JsonNull

/** 换过 ID 的待上传附件：`originalId` 是 ZIP 里的文件 ID，`id` 是本机新 ID。 */
class StagedFile(
    val originalId: String,
    val id: String,
    val name: String,
    val isImage: Boolean,
)

/**
 * 导入暂存，对应 `src/services/chat/db.ts` 的 `clearStaging` / `addStagingSessions` /
 * `saveStagingFiles` + `remapStagedIDs`。
 *
 * 网页端把暂存放浏览器内存；Android 把原件写进一个独立的暂存目录（复用 [LocalFiles]），
 * 会话本身留在内存。失败的导入只需要清掉这个目录，正式数据一个字节都没动过。
 *
 * 为什么附件必须换新 ID：归档里的文件 ID 可能正好等于服务端已有的附件 ID，直接上传会覆盖它；
 * 换新 ID 后即使导入失败回滚，旧会话引用的旧文件也仍然可用。
 */
class HistoryStaging(private val store: LocalFiles, private val ids: () -> String) {

    private val sessions = LinkedHashMap<String, ChatSession>()

    /** 有原件的归档文件 ID（原件在 [store] 里）。 */
    private val staged = LinkedHashSet<String>()

    /** 从字节识别出的 MIME（只记录识别成功的）。 */
    private val detected = LinkedHashMap<String, String>()

    val isEmpty: Boolean get() = sessions.isEmpty()

    val values: List<ChatSession> get() = sessions.values.toList()

    /** 清空暂存：会话、MIME 与已经落盘的原件一起删。 */
    suspend fun reset() {
        sessions.clear()
        detected.clear()
        for (id in staged) {
            store.delete(id)
        }
        staged.clear()
    }

    fun addSessions(values: List<ChatSession>) {
        for (session in values) {
            sessions[session.id] = session
        }
    }

    suspend fun addFile(id: String, bytes: ByteArray) {
        store.save(id, bytes)
        staged += id
    }

    suspend fun loadFile(id: String): ByteArray? = store.load(id)

    fun noteType(id: String, mime: String) {
        if (mime.isNotEmpty()) {
            detected[id] = mime
        }
    }

    /** 回填 MIME，保留归档中的 `isImage` 标识；只处理本次导入涉及的会话。 */
    fun updateTypes(types: Map<String, String>, sessionIds: Set<String>) {
        for (id in sessionIds) {
            val session = sessions[id] ?: continue
            val messages = session.messages.map { message ->
                if (message !is Message.User || message.files.isEmpty()) {
                    message
                } else {
                    message.withFiles(
                        message.files.map { file ->
                            types[file.id]?.let { file.withMimeType(it) } ?: file
                        },
                    )
                }
            }
            sessions[id] = session.withMessages(messages)
        }
    }

    /**
     * 给所有附件换新 ID（包括没有原件的），返回需要上传的附件。
     * 调用方负责上传失败时删除已上传的那些，旧文件不受影响。
     */
    fun remap(): List<StagedFile> {
        val next = HashMap<String, String>()

        fun assign(original: String): String = next.getOrPut(original) { ids() }

        // 先给有原件的文件分配 ID，与网页端 `remapStagedIDs` 的顺序一致。
        for (id in staged) {
            assign(id)
        }
        val metadata = LinkedHashMap<String, Pair<String, Boolean>>()
        for ((sessionId, session) in sessions.entries.toList()) {
            val messages = session.messages.map { message ->
                if (message !is Message.User || message.files.isEmpty()) {
                    message
                } else {
                    message.withFiles(
                        message.files.map { file ->
                            val newId = assign(file.id)
                            metadata[newId] = file.name to file.isImage
                            file.remapped(newId)
                        },
                    )
                }
            }
            sessions[sessionId] = session.withMessages(messages)
        }
        return staged.map { original ->
            val id = next.getValue(original)
            val meta = metadata[id] ?: (id to false)
            StagedFile(original, id, meta.first, meta.second)
        }
    }
}

/** `serverId = null`、`imageSizeChecked = false`：归档里的这些字段属于上一个实例。 */
private fun Attachment.remapped(newId: String): Attachment = Attachment(
    json
        .withString("id", newId)
        .withValue("serverId", JsonNull)
        .withBool("imageSizeChecked", false),
)

private fun Attachment.withMimeType(mime: String): Attachment =
    Attachment(json.withString("mimeType", mime))
