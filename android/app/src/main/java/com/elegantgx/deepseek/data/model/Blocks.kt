package com.elegantgx.deepseek.data.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 回复里的内容块，对应 `src/services/chat/types.ts` 的 `ReplyBlock`。
 *
 * 和 [Message] 一样持有原始 JSON：类型化 getter 只负责读，写回时只替换调用方动过的键。
 * 认不出的 `type` 落进 [Raw]，**不会被丢弃**——服务端对消息内容不做任何校验，未来加的块类型
 * 在 Android 上先原样存着，等需要展示时再补类型。
 */
sealed class Block(open val raw: JsonElement) {

    val type: String get() = (raw as? JsonObject)?.string("type").orEmpty()

    /** 原始 JSON；认不出的块可能不是对象，此时为 null。 */
    val json: JsonObject? get() = raw as? JsonObject

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is Block && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    /** 文本块：`text_delta` 累积，`citations_delta` 追加引用。 */
    class Text internal constructor(override val raw: JsonObject) : Block(raw) {

        val text: String get() = raw.string("text").orEmpty()

        val citations: List<Citation>
            get() = raw.array("citations")
                ?.mapNotNull { (it as? JsonObject)?.let(::Citation) }
                .orEmpty()

        /** 服务端提示文案，只展示，不参与上下文。 */
        val isTemplate: Boolean get() = raw.bool("isTemplate") ?: false

        fun withText(value: String): Text = Text(raw.withString("text", value))

        fun withCitations(values: List<Citation>): Text =
            Text(raw.withValue("citations", JsonArray(values.map { it.json })))

        fun withTemplate(value: Boolean?): Text = Text(raw.withBool("isTemplate", value))
    }

    /** 思考块：历史轮次服务端会丢弃，只在本地保存。 */
    class Thinking internal constructor(override val raw: JsonObject) : Block(raw) {

        val thinking: String get() = raw.string("thinking").orEmpty()

        val signature: String? get() = raw.string("signature")

        val startedAt: Long? get() = raw.long("startedAt")

        val endedAt: Long? get() = raw.long("endedAt")

        /** 仅有耗时、没有事件时间时保存的秒数（历史导入的数据）。 */
        val elapsedSeconds: Double? get() = raw.double("elapsedSeconds")

        fun withThinking(value: String): Thinking = Thinking(raw.withString("thinking", value))

        fun withSignature(value: String?): Thinking = Thinking(raw.withString("signature", value))

        fun withEndedAt(value: Long?): Thinking = Thinking(raw.withLong("endedAt", value))
    }

    /** 服务端工具调用：`deepseek_web_search` / `deepseek_read_url`，`input` 结构由 action 决定。 */
    class ServerToolUse internal constructor(override val raw: JsonObject) : Block(raw) {

        val id: String get() = raw.string("id").orEmpty()

        val name: String get() = raw.string("name").orEmpty()

        val input: JsonObject? get() = raw.obj("input")

        val kind: String get() = raw.string("kind").orEmpty()

        /** 工具动作：`search` / `open_page` / `read_link` / `find`，由服务端在 `input` 里给。 */
        val action: String? get() = input?.string("action")

        val useUrl: String? get() = input?.string("url")

        val query: String? get() = input?.string("query")

        val queries: List<String>
            get() = input?.array("queries")?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()

        val pattern: String? get() = input?.string("pattern")
    }

    /** 搜索结果块：成功时 `content` 是结果数组，失败时是只含一个错误项。 */
    class SearchResult internal constructor(override val raw: JsonObject) : Block(raw) {

        val toolUseId: String get() = raw.string("tool_use_id").orEmpty()

        val kind: String get() = raw.string("kind").orEmpty()

        val items: List<SearchItem>
            get() = raw.array("content")?.map { SearchItem.from(it) }.orEmpty()
    }

    /** 读链接结果块：成功时带加密页面（`signature`），续写要靠它把网页拼回上下文。 */
    class FetchResult internal constructor(override val raw: JsonObject) : Block(raw) {

        val toolUseId: String get() = raw.string("tool_use_id").orEmpty()

        val kind: String get() = raw.string("kind").orEmpty()

        val signature: String? get() = raw.string("signature")

        val content: FetchContent? get() = raw.obj("content")?.let { FetchContent.from(it) }
    }

    /** 认不出的块类型，原样保留。 */
    class Raw(override val raw: JsonElement) : Block(raw)

    companion object {

        fun from(element: JsonElement): Block {
            val json = element as? JsonObject ?: return Raw(element)
            return when (json.string("type")) {
                "text" -> Text(json)
                "thinking" -> Thinking(json)
                "server_tool_use" -> ServerToolUse(json)
                "web_search_tool_result" -> SearchResult(json)
                "web_fetch_tool_result" -> FetchResult(json)
                else -> Raw(element)
            }
        }

        /** 新建文本块：与 `reply.ts` 的 `toReplyBlock` 一样显式写空的 `citations`。 */
        fun text(text: String, citations: List<Citation> = emptyList()): Text = Text(
            buildJsonObject {
                put("type", "text")
                put("text", text)
                put("citations", JsonArray(citations.map { it.json }))
            },
        )

        fun thinking(thinking: String, signature: String?, startedAt: Long?): Thinking = Thinking(
            buildJsonObject {
                put("type", "thinking")
                put("thinking", thinking)
                if (signature != null) put("signature", signature)
                if (startedAt != null) put("startedAt", startedAt)
            },
        )
    }
}

/** 搜索结果数组里的一项，对应 `WebSearchResult | WebSearchToolResultError`。 */
sealed class SearchItem(open val raw: JsonElement) {

    val type: String get() = (raw as? JsonObject)?.string("type").orEmpty()

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is SearchItem && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    class Result internal constructor(override val raw: JsonObject) : SearchItem(raw) {

        val title: String get() = raw.string("title").orEmpty()

        val url: String get() = raw.string("url").orEmpty()

        /** 图搜召回的原站图片，可能缺省；当前只保存不展示。 */
        val imageUrl: String? get() = raw.string("image_url")

        val snippet: String get() = raw.string("snippet").orEmpty()

        val siteName: String? get() = raw.string("site_name")

        val siteIcon: String? get() = raw.string("site_icon")

        /** RFC 3339 UTC，没有发布时间时为 null。 */
        val pageAge: String? get() = raw.string("page_age")

        /** 加密摘要，客户端无法解密，原样回传。 */
        val encryptedContent: String get() = raw.string("encrypted_content").orEmpty()
    }

    class Failure internal constructor(override val raw: JsonObject) : SearchItem(raw) {

        val errorCode: String get() = raw.string("error_code").orEmpty()
    }

    class Unknown(override val raw: JsonElement) : SearchItem(raw)

    companion object {

        fun from(element: JsonElement): SearchItem {
            val json = element as? JsonObject ?: return Unknown(element)
            return when (json.string("type")) {
                "web_search_result" -> Result(json)
                "web_search_tool_result_error" -> Failure(json)
                else -> Unknown(element)
            }
        }
    }
}

/** 读链接结果的内容，对应 `WebFetchResult | WebFetchToolResultError`。 */
sealed class FetchContent(open val raw: JsonObject) {

    override fun toString(): String = raw.toString()

    override fun equals(other: Any?): Boolean = other is FetchContent && other.raw == raw

    override fun hashCode(): Int = raw.hashCode()

    class Page internal constructor(override val raw: JsonObject) : FetchContent(raw) {

        val url: String get() = raw.string("url").orEmpty()

        /** 网页标题在嵌套的 document 内容里（`content.title`）；缺失时为 null。 */
        val title: String? get() = raw.obj("content")?.string("title")

        /** 网页解析出的原始日期字符串（read_link）或 RFC 3339（deep_search）。 */
        val publishedAt: String? get() = raw.string("published_at")
    }

    class Failure internal constructor(override val raw: JsonObject) : FetchContent(raw) {

        /** `url_not_accessible` / `url_not_allowed` / `unavailable`。 */
        val errorCode: String get() = raw.string("error_code").orEmpty()
    }

    /** 认不出的内容类型，原样保留。 */
    class Unknown(override val raw: JsonObject) : FetchContent(raw)

    companion object {

        fun from(json: JsonObject): FetchContent = when (json.string("type")) {
            "web_fetch_result" -> Page(json)
            "web_fetch_tool_result_error" -> Failure(json)
            else -> Unknown(json)
        }
    }
}
