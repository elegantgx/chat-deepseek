package com.elegantgx.deepseek.data.model

import com.elegantgx.deepseek.data.chat.SessionDoc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 一份会话的类型化视图：会话头 + 消息树，对应 `src/services/chat/types.ts` 的 `Session`。
 *
 * 底层仍是 [SessionDoc] 的原始 JSON，只有 [messages] 做了类型化解析；会话级的未知键、
 * 消息的原样 JSON 都不会因为「读一遍再写回去」而改变。
 *
 * 分支操作（[normalized] / [appendBranch] / [selectVersion] / [versionGroups]）是
 * `src/services/chat/branches.ts` 的逐行移植，语义必须与 Web 端一致：同一份会话两边打开、
 * 切版本、再保存，不能出现「Android 存完 Web 看不到那条分支」这种事。
 */
class ChatSession private constructor(private val document: SessionDoc) {

    val json: JsonObject get() = document.json

    val doc: SessionDoc get() = document

    val id: String get() = document.id

    val title: String get() = document.title

    val createdAt: Long get() = document.createdAt

    val updatedAt: Long get() = document.updatedAt

    /**
     * `rootMessageId` 的三态：缺省 = 线性消息列表；null = 空会话；id = 分支树根节点。
     * 不能用 `String?` 表示，否则线性会话被规范化成分支树，Web 端看到的消息版本会变。
     */
    val root: Ref get() = when (val value = json["rootMessageId"]) {
        null -> Ref.Absent
        is JsonNull -> Ref.Null
        is JsonPrimitive -> if (value.isString) Ref.Id(value.content) else Ref.Null
        else -> Ref.Null
    }

    val messages: List<Message> by lazy {
        (json["messages"] as? JsonArray)?.map { Message.from(it) } ?: emptyList()
    }

    fun message(id: String): Message? = messages.firstOrNull { it.id == id }

    fun withTitle(value: String): ChatSession = ChatSession(document.withTitle(value))

    fun withUpdatedAt(value: Long): ChatSession = ChatSession(document.withUpdatedAt(value))

    fun withCreatedAt(value: Long): ChatSession = ChatSession(document.withCreatedAt(value))

    fun withRoot(value: Ref): ChatSession {
        val element = when (value) {
            Ref.Absent -> return withJson(json.withValue("rootMessageId", null))
            Ref.Null -> JsonNull
            is Ref.Id -> JsonPrimitive(value.value)
        }
        return withJson(json.withValue("rootMessageId", element))
    }

    fun withMessages(values: List<Message>): ChatSession =
        withJson(json.withValue("messages", JsonArray(values.map { it.raw })))

    /** 当前选中分支上的消息，展示与请求上下文共用这一条路径。 */
    val visibleMessages: List<Message> get() {
        if (root == Ref.Absent) {
            return messages
        }
        // 用 remove 而不是只读查找：数据里万一出现环，遍历也会自己停下来。
        val byId = messages.associateBy { it.id }.toMutableMap()
        val path = ArrayList<Message>(messages.size)
        var id = root.id
        while (id != null) {
            val message = byId.remove(id) ?: break
            path += message
            id = message.selectedChildId
        }
        return path
    }

    /**
     * 把线性消息列表规范化为单分支树（`branches.ts` 的 `normalizeSession`）。
     * 已经是分支树时原样返回，不做任何 JSON 改动。
     */
    fun normalized(): ChatSession {
        if (root != Ref.Absent) {
            return this
        }
        val list = messages
        val rootRef = list.firstOrNull()?.let { Ref.Id(it.id) } ?: Ref.Null
        val chained = list.mapIndexed { index, message ->
            message.withBranch(
                parent = list.getOrNull(index - 1)?.let { Ref.Id(it.id) } ?: Ref.Null,
                selectedChildId = list.getOrNull(index + 1)?.id,
            )
        }
        return withRoot(rootRef).withMessages(chained)
    }

    /**
     * 新消息挂在 [parentId] 下，并选中新分支；原节点与其后续对话保持不变。
     * [parentId] 为 null 表示新开一条根分支。
     */
    fun appendBranch(parentId: String?, values: List<Message>): ChatSession {
        val session = normalized()
        val first = values.firstOrNull() ?: return session
        val chained = values.mapIndexed { index, message ->
            message.withBranch(
                parent = values.getOrNull(index - 1)?.let { Ref.Id(it.id) } ?: parentId?.let(Ref::Id) ?: Ref.Null,
                selectedChildId = values.getOrNull(index + 1)?.id,
            )
        }
        val reparented = session.messages.map { message ->
            if (message.id == parentId) {
                message.withBranch(message.parent, first.id)
            } else {
                message
            }
        }
        return session.copyWith(
            root = if (parentId == null) Ref.Id(first.id) else session.root,
            messages = reparented + chained,
        )
    }

    /**
     * 切到 [messageId] 所在的兄弟版本，恢复该版本原本选中的后续分支。
     * 只允许切当前路径上某一节点的兄弟；其它请求原样返回，避免出现断链的树。
     */
    fun selectVersion(messageId: String): ChatSession {
        val session = normalized()
        val message = session.messages.firstOrNull { it.id == messageId } ?: return this
        if (session.visibleMessages.none { it.parent == message.parent }) {
            return this
        }
        val root = if (message.parent == Ref.Null) Ref.Id(message.id) else session.root
        val updated = session.messages.map { item ->
            if (item.id == message.parent.id) {
                item.withBranch(item.parent, message.id)
            } else {
                item
            }
        }
        return session.copyWith(root = root, messages = updated)
    }

    /** 一次遍历收集兄弟版本：同一父节点下的消息互为版本，[Versions.index] 是当前序号。 */
    fun versionGroups(): Map<String, Versions> {
        val groups = LinkedHashMap<Ref, MutableList<String>>()
        for (message in messages) {
            // 线性会话里每条消息自成一组（与 `branches.ts` 的 key 选择一致）。
            val key = if (root == Ref.Absent) Ref.Id(message.id) else message.parent
            groups.getOrPut(key) { ArrayList() } += message.id
        }
        val result = LinkedHashMap<String, Versions>()
        for (ids in groups.values) {
            ids.forEachIndexed { index, id -> result[id] = Versions(ids, index) }
        }
        return result
    }

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is ChatSession && other.json == json

    override fun hashCode(): Int = json.hashCode()

    private fun copyWith(root: Ref, messages: List<Message>): ChatSession =
        withRoot(root).withMessages(messages)

    private fun withJson(value: JsonObject): ChatSession = ChatSession(SessionDoc.from(value))

    companion object {

        fun from(json: JsonObject): ChatSession = ChatSession(SessionDoc.from(json))

        fun from(document: SessionDoc): ChatSession = ChatSession(document)

        fun empty(id: String, title: String, now: Long): ChatSession =
            ChatSession(SessionDoc.empty(id, title, now))
    }
}

/** 兄弟版本列表与当前序号，对应 `branches.ts` 的 `MessageVersions`。 */
data class Versions(val ids: List<String>, val index: Int)
