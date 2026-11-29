package com.elegantgx.deepseek.data.history

/**
 * `deepseek_data-*.zip` 的类型定义，逐字段对应 `src/services/chat/history/format.ts`。
 *
 * 时间在归档里一律是 UTC RFC 3339、`Z` 结尾（小数秒精度不固定）；这里保留原始字符串，
 * 只在转换成本地毫秒时间戳时才解析——导入后导出应当写出与归档同样的时刻，不因精度而漂移。
 */

const val EXPORT_FORMAT_VERSION = 3

enum class ChatRole(val wire: String) {
    USER("USER"),
    ASSISTANT("ASSISTANT"),
}

enum class ChatMessageStatus(val wire: String) {
    WIP("WIP"),
    FINISHED("FINISHED"),
    CONTENT_FILTER("CONTENT_FILTER"),
    FAILED("FAILED"),
    INCOMPLETE("INCOMPLETE"),
    CONTEXT_LENGTH_EXCEEDED("CONTEXT_LENGTH_EXCEEDED"),
    TIMEOUT("TIMEOUT"),
}

/** 搜索与打开网页共用的三态。 */
enum class ToolStatus(val wire: String) {
    WIP("WIP"),
    FINISHED("FINISHED"),
    FAILED("FAILED"),
}

/** 页内查找多一个「没找到」。 */
enum class FindStatus(val wire: String) {
    WIP("WIP"),
    FINISHED("FINISHED"),
    NO_RESULT("NO_RESULT"),
    FAILED("FAILED"),
}

enum class TipStyle(val wire: String) {
    INFO("INFO"),
    WARNING("WARNING"),
    CAUTION("CAUTION"),
}

data class Manifest(val exportFormatVersion: Int)

data class SessionIndexEntry(
    val id: String,
    val title: String?,
    val messageCount: Long,
    val insertedAt: String,
    val updatedAt: String,
)

data class SessionFile(
    val id: String,
    val title: String?,
    /** 用户当前停留的消息，线性化消息树的唯一依据；空会话为 0。 */
    val currentMessageId: Long,
    val insertedAt: String,
    val updatedAt: String,
    val messages: List<ChatMessage>,
)

data class ChatMessage(
    val id: Long,
    /** null 表示该会话的第一条。 */
    val parentId: Long?,
    val role: ChatRole,
    val status: ChatMessageStatus,
    val thinkingEnabled: Boolean,
    val searchEnabled: Boolean,
    val accumulatedTokenUsage: Long,
    val insertedAt: String,
    val fragments: List<Fragment>,
)

data class FileEntry(
    /** 不带 `file-` 前缀的 UUID。 */
    val id: String,
    val fileName: String,
    val fileSize: Long,
    val tokenUsage: Long?,
    val insertedAt: String,
    /** 图片导出成功时为 ZIP 条目名，否则为 null；条目也可能不存在。 */
    val exportPath: String?,
    val isImage: Boolean,
    val width: Long?,
    val height: Long?,
)

data class SearchResult(
    val url: String,
    val title: String,
    val snippet: String,
    val publishedAt: String?,
    val siteName: String?,
    val siteIcon: String?,
)

data class ImageSearchResult(
    val title: String,
    val sourcePageUrl: String,
    val snippet: String,
    val siteName: String?,
    val publishedAt: String?,
)

data class ReadLinkResult(
    val url: String?,
    val title: String?,
    /** 服务端解密用的签名；只有签名也能恢复正文。 */
    val signature: String,
)

/** 归档里的一段内容；种类对应 `format.ts` 的 `Fragment` 联合。 */
sealed interface Fragment {

    data class Request(val content: String) : Fragment

    data class Response(val content: String) : Fragment

    /** 服务端模板（过载、内容过滤、超长等），不能当正常回答放进上下文。 */
    data class TemplateResponse(val content: String) : Fragment

    data class Think(val content: String, val elapsedSecs: Double?) : Fragment

    data class Tip(val content: String, val style: TipStyle) : Fragment

    data class ContentRisk(val content: String, val style: TipStyle) : Fragment

    data class PartialFileRead(val ratio: Double) : Fragment

    /** 普通搜索与边想边搜共用；同一回复里有没有打开/查找网页决定它属于哪一种。 */
    data class ToolSearch(
        val queries: List<String>,
        val results: List<SearchResult>,
        val status: ToolStatus?,
        val stageId: Long?,
        val groupId: Long?,
    ) : Fragment

    data class ToolOpen(
        val status: ToolStatus,
        val url: String?,
        val title: String?,
        val snippet: String?,
        val siteName: String?,
        val publishedAt: String?,
        val stageId: Long?,
        val groupId: Long?,
    ) : Fragment

    data class ToolFind(
        val status: FindStatus,
        val pattern: String?,
        val stageId: Long?,
        val groupId: Long?,
    ) : Fragment

    data class ReadLink(val results: List<ReadLinkResult>) : Fragment

    /** 非图片文件只有元数据，本体不在产物里。 */
    data class Files(val files: List<FileEntry>) : Fragment

    data class ToolImageSearch(
        val status: ToolStatus,
        val imageIndexes: List<Long>?,
        val results: List<ImageSearchResult>,
        val stageId: Long?,
        val groupId: Long?,
    ) : Fragment
}
