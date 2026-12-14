package com.elegantgx.deepseek.data.model

import com.elegantgx.deepseek.data.pricing.StoredUsageCost
import com.elegantgx.deepseek.data.pricing.UsageCost
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 会话里的一条消息，对应 `src/services/chat/types.ts` 的 `Message`。
 *
 * **原始 JSON 是唯一事实来源**：类型化属性只读，改内容用 `withX`（只替换对应的键，不认识的字段
 * 原样留下）。整包 `PUT` 下漏一个字段就是静默丢数据（同 [com.elegantgx.deepseek.data.chat.SessionDoc]）。
 * 认不出的 `role` 落进 [Other]，写回时仍原样。
 */
sealed class Message(open val raw: JsonElement) {

    abstract val id: String

    /** 父节点；缺省与显式 null 要分开保留（见 [Ref]）。 */
    val parent: Ref get() = refOf("parentId")

    /** 当前选中的下一条消息，缺省或 null 都表示「没有后继」。 */
    val selectedChildId: String? get() = (raw as? JsonObject)?.string("selectedChildId")

    /** 创建时间，只用于排序与展示；缺失按 0 处理，不会写回。 */
    val createdAt: Long get() = (raw as? JsonObject)?.long("createdAt") ?: 0

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is Message && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    /** 换成另一份 JSON，子类只负责保持自己的类型。 */
    internal abstract fun recreate(next: JsonElement): Message

    /** 只改分支字段，其余键原样保留。 */
    fun withBranch(parent: Ref, selectedChildId: String?): Message {
        val json = raw as? JsonObject ?: return this
        var next = json
        next = when (parent) {
            Ref.Absent -> next.withValue("parentId", null)
            Ref.Null -> next.withValue("parentId", JsonNull)
            is Ref.Id -> next.withValue("parentId", JsonPrimitive(parent.value))
        }
        next = next.withString("selectedChildId", selectedChildId)
        return recreate(next)
    }

    protected fun refOf(key: String): Ref {
        val json = raw as? JsonObject ?: return Ref.Absent
        return when (val value = json[key]) {
            null -> Ref.Absent
            is JsonNull -> Ref.Null
            is JsonPrimitive -> if (value.isString) Ref.Id(value.content) else Ref.Null
            else -> Ref.Null
        }
    }

    /** 用户提问：文本 + 附件。 */
    class User internal constructor(override val raw: JsonObject) : Message(raw) {

        override val id: String get() = raw.string("id").orEmpty()

        val content: String get() = raw.string("content").orEmpty()

        val files: List<Attachment>
            get() = raw.array("files")?.mapNotNull { (it as? JsonObject)?.let(::Attachment) }.orEmpty()

        fun withContent(value: String): User = User(raw.withString("content", value))

        fun withFiles(values: List<Attachment>): User = User(raw.withValue("files", JsonArray(values.map { it.json })))

        fun withCreatedAt(value: Long): User = User(raw.withLong("createdAt", value))

        override fun recreate(next: JsonElement): Message = User(next as? JsonObject ?: raw)
    }

    /**
     * 模型回复。`blocks` 按接收顺序排列，续写产生的块追加在末尾。
     * [prefix] 缺省按 false 处理（`src/` 里 `!reply.prefix` 直接挡掉续写，缺字段在 JS 里也是 undefined）。
     */
    class Assistant internal constructor(override val raw: JsonObject) : Message(raw) {

        override val id: String get() = raw.string("id").orEmpty()

        /** 未记录模型时为 null，续写使用当前默认模型。 */
        val model: String? get() = raw.string("model")

        val thinking: Boolean? get() = raw.bool("thinking")

        val search: Boolean? get() = raw.bool("search")

        /** 本轮请求的系统信息快照；各回答版本独立保存，续写沿用。 */
        val latestReminder: String? get() = raw.string("latestReminder")

        val prefix: Boolean get() = raw.bool("prefix") ?: false

        /** 见 [ReplyStatus]；不在白名单里的状态保留原文，按「非正常结束」参与判断。 */
        val status: String get() = raw.string("status").orEmpty()

        val blocks: List<Block>
            get() = raw.array("blocks")?.map { Block.from(it) }.orEmpty()

        val stopReason: String? get() = raw.string("stopReason")

        /** 安全拒绝的细节；字段内容目前全是 null，Android 用不到，原样保留。 */
        val stopDetails: JsonObject? get() = raw.obj("stopDetails")

        val usage: Usage? get() = raw.obj("usage")?.let(::Usage)

        /**
         * 消息里存下的本轮费用估算。旧消息没有这个字段，展示时也不会按当前价目补算；
         * 结构不合法按「没有费用」处理，入口隐藏。
         */
        val cost: UsageCost? get() = StoredUsageCost.parse(raw["cost"])

        val error: ReplyError? get() = raw.obj("error")?.let(::ReplyError)

        /** 所有文本块拼接（`reply.ts` 的 `getReplyText`），用于复制与判断是否有回答。 */
        val text: String get() = blocks.joinToString("") { if (it is Block.Text) it.text else "" }

        /** 已结束或停止：只有这两种状态可以进上下文或续写。 */
        val isFinished: Boolean get() = status == ReplyStatus.DONE || status == ReplyStatus.STOPPED

        val isPending: Boolean get() = status == ReplyStatus.PENDING

        val isStreaming: Boolean get() = status == ReplyStatus.STREAMING

        val isFailed: Boolean get() = status == ReplyStatus.ERROR

        fun withStatus(value: String): Assistant = Assistant(raw.withString("status", value))

        fun withBlocks(values: List<Block>): Assistant =
            Assistant(raw.withValue("blocks", JsonArray(values.map { it.raw })))

        fun withPrefix(value: Boolean): Assistant = Assistant(raw.withBool("prefix", value))

        fun withModel(value: String?): Assistant = Assistant(raw.withString("model", value))

        fun withThinking(value: Boolean?): Assistant = Assistant(raw.withBool("thinking", value))

        fun withSearch(value: Boolean?): Assistant = Assistant(raw.withBool("search", value))

        fun withLatestReminder(value: String?): Assistant =
            Assistant(raw.withString("latestReminder", value))

        fun withStopReason(value: String?): Assistant = Assistant(raw.withString("stopReason", value))

        fun withStopDetails(value: JsonObject?): Assistant = Assistant(raw.withValue("stopDetails", value))

        fun withUsage(value: Usage?): Assistant = Assistant(raw.withValue("usage", value?.json))

        /** 只替换 `cost` 键，其余字段（包括不认识的）原样保留；null 表示删除该键而不是写 `null`。 */
        fun withCost(value: UsageCost?): Assistant =
            Assistant(raw.withValue("cost", value?.let(StoredUsageCost::json)))

        /** 算不出费用或清理未完成回复时用：移除键，展示层因此不再出现费用入口。 */
        fun withoutCost(): Assistant = withCost(null)

        fun withError(value: ReplyError?): Assistant = Assistant(raw.withValue("error", value?.json))

        override fun recreate(next: JsonElement): Message = Assistant(next as? JsonObject ?: raw)
    }

    /** 认不出的角色（或不是对象的数组项）：原样保留，不参与分支遍历。 */
    class Other(override val raw: JsonElement, override val id: String) : Message(raw) {

        override fun recreate(next: JsonElement): Message = Other(next, idOf(next))
    }

    companion object {

        /** 按 `role` 分派；认不出就用 [Other]。 */
        fun from(element: JsonElement): Message {
            val json = element as? JsonObject ?: return Other(element, "")
            return when (json.string("role")) {
                "user" -> User(json)
                "assistant" -> Assistant(json)
                else -> Other(json, json.string("id").orEmpty())
            }
        }

        private fun idOf(element: JsonElement): String =
            (element as? JsonObject)?.string("id").orEmpty()

        /** 新建提问：键与 `store.ts` 一致（`files` 始终是数组）。 */
        fun user(
            id: String,
            content: String,
            createdAt: Long,
            files: List<Attachment> = emptyList(),
            parent: Ref = Ref.Absent,
            selectedChildId: String? = null,
        ): User {
            val json = buildJsonObject {
                put("id", id)
                put("role", "user")
                put("content", content)
                put("files", JsonArray(files.map { it.json }))
                put("createdAt", createdAt)
            }
            return User(json).withBranch(parent, selectedChildId) as User
        }

        /** 新建回复，对应 `store.ts` 的 `createReply`。 */
        fun assistant(
            id: String,
            createdAt: Long,
            model: String? = null,
            thinking: Boolean? = null,
            search: Boolean? = null,
            prefix: Boolean = true,
            status: String = ReplyStatus.PENDING,
            blocks: List<Block> = emptyList(),
            latestReminder: String? = null,
            parent: Ref = Ref.Absent,
            selectedChildId: String? = null,
        ): Assistant {
            val json = buildJsonObject {
                put("id", id)
                put("role", "assistant")
                put("createdAt", createdAt)
                put("model", model?.let(::JsonPrimitive) ?: JsonNull)
                if (thinking != null) put("thinking", thinking)
                if (search != null) put("search", search)
                put("prefix", prefix)
                put("status", status)
                put("blocks", JsonArray(blocks.map { it.raw }))
                if (latestReminder != null) put("latestReminder", latestReminder)
            }
            return Assistant(json).withBranch(parent, selectedChildId) as Assistant
        }
    }
}

/** `src/services/chat/types.ts` 的 `ReplyStatus`；保留成字符串是因为状态不在白名单时也要原样写回。 */
object ReplyStatus {

    const val PENDING = "pending"

    const val STREAMING = "streaming"

    const val DONE = "done"

    const val STOPPED = "stopped"

    const val ERROR = "error"
}
