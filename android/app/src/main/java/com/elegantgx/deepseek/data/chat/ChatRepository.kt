package com.elegantgx.deepseek.data.chat

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话与消息的读写，语义照搬 `src/services/chat/db.ts`。
 *
 * 三件事必须与 Web 一致：**版本只在内存**（重启后第一次写入先 GET 拿版本）；**同一会话串行
 * 保存**（并发拿同一版本，后到的必然 409）；**409 不静默覆盖**（原样抛 `isConflict`，由上层
 * 决定重试还是提示）。唯一例外是「创建时撞 409」——多半上次 POST 成功但响应丢了，重读后按更新走。
 *
 * 会话本体走 [SessionDoc] 原样搬运，这里不解析消息（原因见 `SessionDoc`）。
 */
class ChatRepository(
    private val api: ApiClient,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) : ChatSessions {

    /** 每个会话最近一次从服务端拿到的版本；`putChat` 用它决定 POST 还是 PUT。 */
    private val versions = ConcurrentHashMap<String, Long>()

    /** 每条会话一把锁：保存串行，避免同一个版本被两次 PUT 用完。 */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lockFor(id: String): Mutex = locks.computeIfAbsent(id) { Mutex() }

    /** 服务端已按 `updatedAt DESC` 排好，这里不再排序。 */
    suspend override fun list(): List<ChatSummary> {
        val body = api.call("GET", "/api/v1/chats")
        val parsed = runCatching { json.decodeFromString(ChatListBody.serializer(), body.toString()) }
            .getOrElse { throw ApiException.invalidResponse("会话列表响应缺字段") }
        return parsed.chats
    }

    /** 打开会话：不存在 → null（删除后打开旧链接是常态，不是错误）。 */
    suspend override fun get(id: String): SessionDoc? = lockFor(id).withLock { getLocked(id) }

    /** 新建；同 id 已存在时返回 [ApiException] 且 `isConflict`（`db.ts` 的 `createChat`）。 */
    suspend fun create(doc: SessionDoc): Long = lockFor(doc.id).withLock { createLocked(doc) }

    /**
     * 按指定版本整体替换。版本不符 → [ApiException] 且 `isConflict`，
     * 内存里的版本**不更新**：上层拿到冲突后应先 `get()` 再决定怎么合并。
     */
    suspend fun update(doc: SessionDoc, version: Long): Long =
        lockFor(doc.id).withLock { updateLocked(doc, version) }

    /**
     * 保存会话（`putChat`）：没版本簿就先建，之后一律按已知版本更新。创建时撞 409 会重读一次
     * 再按更新走——上次 POST 可能已成功，只是响应丢了。返回保存后的版本。
     */
    suspend override fun save(doc: SessionDoc): Long = lockFor(doc.id).withLock { saveLocked(doc) }

    /**
     * 未打开的会话也能改名：先读最新版本再整包 PUT（`db.ts renameSession`）。
     * 返回 false 表示会话已经不存在。
     */
    suspend override fun rename(id: String, title: String, now: Long): Boolean = lockFor(id).withLock {
        val current = getLocked(id) ?: return@withLock false
        updateLocked(current.withTitle(title).withUpdatedAt(now), versions.getValue(id))
        true
    }

    /**
     * 整库替换（`db.ts commitStaging` 的 `POST /import`）。服务端导入后版本固定从 1 开始，
     * 这里直接记下，避免第一次保存先撞 409。
     */
    suspend override fun importAll(payload: ImportSessionsPayload) {
        api.importSessions(payload)
        // 服务端导入后版本固定从 1 开始；按 payload 里的 id 记下，避免第一次保存先撞 409。
        for (id in payload.sessionIds) {
            versions[id] = 1L
        }
    }

    /** 删除一个附件；404 说明已经不在了（回滚是尽力而为，不该因为重试而失败）。 */
    suspend override fun deleteFile(id: String) {
        try {
            api.deleteFile(id)
        } catch (e: ApiException) {
            if (!e.isNotFound) {
                throw e
            }
        }
    }

    suspend override fun deleteAllFiles() {
        api.deleteAllFiles()
    }

    /** 读原件：404 返回 null（导出只写元数据），其它错误照常抛——导出的失败原因要说清楚。 */
    suspend override fun downloadFile(id: String): ByteArray? = try {
        api.downloadFile(id)
    } catch (e: ApiException) {
        if (e.isNotFound) null else throw e
    }

    /** 删除；404 视为已删除（`db.ts deleteSession`）。服务端会一并清理独占附件。 */
    suspend override fun delete(id: String) {
        lockFor(id).withLock {
            try {
                api.call("DELETE", chatPath(id))
            } catch (e: ApiException) {
                if (!e.isNotFound) {
                    throw e
                }
            }
            versions.remove(id)
        }
    }

    private suspend fun saveLocked(doc: SessionDoc): Long {
        if (versions[doc.id] == null) {
            try {
                return createLocked(doc)
            } catch (e: ApiException) {
                if (!e.isConflict) {
                    throw e
                }
                // 上一次创建多半已经落地：重读版本后按更新处理，而不是再 POST 一次。
                checkNotNull(getLocked(doc.id)) { "创建冲突，但会话读不回来：${doc.id}" }
            }
        }
        return updateLocked(doc, versions.getValue(doc.id))
    }

    private suspend fun createLocked(doc: SessionDoc): Long {
        val stored = decodeStored(
            api.call("POST", "/api/v1/chats", buildJsonObject { put("session", doc.json) }),
        )
        versions[doc.id] = stored.version
        return stored.version
    }

    private suspend fun updateLocked(doc: SessionDoc, version: Long): Long {
        val stored = decodeStored(
            api.call(
                "PUT",
                chatPath(doc.id),
                buildJsonObject {
                    put("session", doc.json)
                    put("version", version)
                },
            ),
        )
        versions[doc.id] = stored.version
        return stored.version
    }

    private suspend fun getLocked(id: String): SessionDoc? = try {
        val stored = decodeStored(api.call("GET", chatPath(id)))
        versions[id] = stored.version
        stored.session
    } catch (e: ApiException) {
        if (e.isNotFound) null else throw e
    }

    private fun decodeStored(body: JsonObject): StoredChat {
        val parsed = runCatching {
            json.decodeFromString(StoredChatBody.serializer(), body.toString())
        }.getOrElse { throw ApiException.invalidResponse("会话响应缺字段") }
        val session = runCatching { SessionDoc.from(parsed.session) }
            .getOrElse { throw ApiException.invalidResponse(it.message ?: "会话数据不合法") }
        return StoredChat(session, parsed.version)
    }

    private fun chatPath(id: String): String = "/api/v1/chats/$id"

    private data class StoredChat(val session: SessionDoc, val version: Long)
}
