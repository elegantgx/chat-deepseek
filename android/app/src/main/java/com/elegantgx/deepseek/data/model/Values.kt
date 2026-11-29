package com.elegantgx.deepseek.data.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 分支引用的三种状态，对应 `Session.rootMessageId?: string | null` 与 `Message.parentId?: string | null`。
 *
 * 「键缺省」（[Absent]）和「显式 null」（[Null]）在 `src/` 里语义不同：会话的 `rootMessageId` 缺省
 * 表示**线性消息列表**，显式 null 表示**空的分支树**；消息的 `parentId` 缺省与 null 都是「没有父节点」，
 * 但 `branches.ts` 把它们当成两个不同的 Map 键来分组版本。合并成一个 null 会让线性会话在版本分组上错位，
 * 所以三态必须保留。
 */
sealed interface Ref {

    data object Absent : Ref

    data object Null : Ref

    data class Id(val value: String) : Ref

    val id: String? get() = (this as? Id)?.value
}

/** 消息附件，对应 `src/services/chat/types.ts` 的 `FileAttachment`。 */
class Attachment internal constructor(val json: JsonObject) {

    val id: String get() = json.string("id").orEmpty()

    /** Files API 的 `file_id`；null 表示还没上传成功（导入的数据或上传失败）。 */
    val serverId: String? get() = json.string("serverId")

    /** 旧记录没有这个字段；null 表示「没检查过」而不是「没通过」。 */
    val imageSizeChecked: Boolean? get() = json.bool("imageSizeChecked")

    val name: String get() = json.string("name").orEmpty()

    /** 字节数，只用于展示；缺失按 0 处理，但不会写回成 0。 */
    val size: Long get() = json.long("size") ?: 0

    val isImage: Boolean get() = json.bool("isImage") ?: false

    val mimeType: String get() = json.string("mimeType").orEmpty()

    fun withServerId(value: String?): Attachment = Attachment(json.withString("serverId", value))

    fun withImageSizeChecked(value: Boolean?): Attachment =
        Attachment(json.withBool("imageSizeChecked", value))

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is Attachment && other.json == json

    override fun hashCode(): Int = json.hashCode()

    companion object {

        /**
         * 新建附件，键与 `store.ts` 构造提问时写的一致。
         * [serverId] 为 null 时写成 JSON null（`src/` 的类型是 `string | null`，不是可选字段）。
         */
        fun of(
            id: String,
            serverId: String?,
            name: String,
            size: Long,
            isImage: Boolean,
            mimeType: String,
            imageSizeChecked: Boolean? = null,
        ): Attachment = Attachment(
            buildJsonObject {
                put("id", id)
                put("serverId", serverId?.let(::JsonPrimitive) ?: JsonNull)
                if (imageSizeChecked != null) put("imageSizeChecked", imageSizeChecked)
                put("name", name)
                put("size", size)
                put("isImage", isImage)
                put("mimeType", mimeType)
            },
        )
    }
}

/** 正文里的来源标注，对应 `src/services/api/types.ts` 的 `TextCitation`。 */
class Citation internal constructor(val json: JsonObject) {

    val url: String get() = json.string("url").orEmpty()

    val title: String? get() = json.string("title")

    /** 引用处的全部正文（服务端已去首尾空白），用于跳转时高亮定位。 */
    val citedText: String get() = json.string("cited_text").orEmpty()

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is Citation && other.json == json

    override fun hashCode(): Int = json.hashCode()

    companion object {

        /**
         * 新建引用，键与 `TextCitation` 完全一致：`encrypted_index` 按协议恒为空串，
         * 写出来 Web 端读到的结构与流里下发的一样。
         */
        fun of(url: String, title: String?, citedText: String): Citation = Citation(
            buildJsonObject {
                put("type", "web_search_result_location")
                put("url", url)
                put("title", title?.let(::JsonPrimitive) ?: JsonNull)
                put("cited_text", citedText)
                put("encrypted_index", "")
            },
        )
    }
}

/** 本轮请求的用量，对应 `MessageUsage`；字段缺失按未知处理，不补 0。 */
class Usage internal constructor(val json: JsonObject) {

    val inputTokens: Long? get() = json.long("input_tokens")

    val cacheCreationInputTokens: Long? get() = json.long("cache_creation_input_tokens")

    val cacheReadInputTokens: Long? get() = json.long("cache_read_input_tokens")

    val outputTokens: Long? get() = json.long("output_tokens")

    /** 仅当本轮对外输出过搜索结果块时出现。 */
    val serverToolUse: ServerToolUseUsage? get() = json.obj("server_tool_use")?.let(::ServerToolUseUsage)

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is Usage && other.json == json

    override fun hashCode(): Int = json.hashCode()

    companion object {

        fun of(
            inputTokens: Long,
            cacheCreationInputTokens: Long,
            cacheReadInputTokens: Long,
            outputTokens: Long,
            webSearchRequests: Long? = null,
            toolSearch: Long? = null,
        ): Usage = Usage(
            buildJsonObject {
                put("input_tokens", inputTokens)
                put("cache_creation_input_tokens", cacheCreationInputTokens)
                put("cache_read_input_tokens", cacheReadInputTokens)
                put("output_tokens", outputTokens)
                if (webSearchRequests != null || toolSearch != null) {
                    put(
                        "server_tool_use",
                        buildJsonObject {
                            if (webSearchRequests != null) put("web_search_requests", webSearchRequests)
                            if (toolSearch != null) put("tool_search", toolSearch)
                        },
                    )
                }
            },
        )
    }
}

class ServerToolUseUsage internal constructor(val json: JsonObject) {

    val webSearchRequests: Long? get() = json.long("web_search_requests")

    val toolSearch: Long? get() = json.long("tool_search")

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is ServerToolUseUsage && other.json == json

    override fun hashCode(): Int = json.hashCode()
}

/**
 * 回复的错误信息，对应 `AssistantMessage['error']`。
 *
 * `kind` 是 `ApiErrorKind | 'upload'` 的联合，Android 端不闭集判断，保留原文；
 * `localMessage` 是 Web 端的 i18n 消息对象，Android 有自己的文案，原样留着即可（不解释、不翻译）。
 */
class ReplyError internal constructor(val json: JsonObject) {

    val kind: String get() = json.string("kind").orEmpty()

    val message: String get() = json.string("message").orEmpty()

    val status: Int? get() = json.int("status")

    val localMessage: JsonElement? get() = json["localMessage"]

    /** 仅 upload：重新上传是否可能成功。 */
    val retryable: Boolean? get() = json.bool("retryable")

    fun withRetryable(value: Boolean): ReplyError = ReplyError(json.withBool("retryable", value))

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is ReplyError && other.json == json

    override fun hashCode(): Int = json.hashCode()

    companion object {

        fun of(
            kind: String,
            message: String,
            status: Int? = null,
            retryable: Boolean? = null,
        ): ReplyError = ReplyError(
            buildJsonObject {
                put("kind", kind)
                put("message", message)
                if (status != null) put("status", status)
                if (retryable != null) put("retryable", retryable)
            },
        )
    }
}
