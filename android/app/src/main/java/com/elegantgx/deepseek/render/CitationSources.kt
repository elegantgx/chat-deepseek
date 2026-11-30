package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.FetchContent
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.SearchItem
import java.net.URI

/**
 * 正文引用能指向的一条来源。[index] 从 1 开始，就是 `[citation:N]` 里的 N。
 *
 * 来源编号按**搜索结果在回复里出现的顺序**排（不是正文引用的先后），与 Web 端
 * `src/services/chat/view.ts` 的 `SourceRegistry` 一致；两边打开同一条会话时角标数字必须相同。
 */
data class CitationSource(
    val index: Int,
    val url: String,
    /** 服务端给的标题；缺省时用 url 兜底。 */
    val title: String,
)

/**
 * 一次回复的渲染输入：[sources] 是全局来源表，[textBlocks] 是「块下标 → 已插好角标的 markdown」。
 *
 * 中间不暴露 commonmark 的 Java 类型：解析发生在渲染时，这边只负责「正文写什么」。
 */
data class RenderedReply(
    val sources: List<CitationSource>,
    val textBlocks: Map<Int, String>,
)

/**
 * 把回复整理成可渲染的 markdown。
 *
 * 存储里的正文**没有** `[citation:N]` 标记——标记是 Web 端在渲染时按块尾插入的
 * （`joinTextBlocks`）。这里照同一套规则补上：引用随文本块走、插在块尾空白之前，
 * 编号由 [SourceRegistry] 统一分配；同一个 URL 只占一个号。
 */
object ReplyMarkdown {

    /** `server_tool_use.kind` 里代表「边想边搜」的值；只有它会把读过的网页算进来源（照 Web）。 */
    private const val DEEP_SEARCH = "deep_search"

    fun prepare(reply: Message.Assistant): RenderedReply {
        // 先按 tool_use_id 把结果块索引起来，工具调用块里只有 id。
        val results = HashMap<String, Block>()
        for (block in reply.blocks) {
            when (block) {
                is Block.SearchResult -> results[block.toolUseId] = block
                is Block.FetchResult -> results[block.toolUseId] = block
                else -> Unit
            }
        }

        val registry = SourceRegistry()
        for (block in reply.blocks) {
            if (block !is Block.ServerToolUse) continue
            when (val result = results[block.id]) {
                is Block.SearchResult -> result.items.forEach { item ->
                    if (item is SearchItem.Result) registry.add(item.url, item.title)
                }
                is Block.FetchResult -> {
                    val page = result.content as? FetchContent.Page
                    if (block.kind == DEEP_SEARCH && page != null) {
                        registry.add(page.url, page.title)
                    }
                }
                else -> Unit
            }
        }

        val textBlocks = LinkedHashMap<Int, String>()
        reply.blocks.forEachIndexed { index, block ->
            if (block !is Block.Text || block.isTemplate) return@forEachIndexed
            textBlocks[index] = withCitations(block, registry)
        }
        return RenderedReply(registry.list(), textBlocks)
    }

    /**
     * 在块尾空白之前插入 `[citation:N]`；引用重复时只算一次（LinkedHashSet 保留首次出现的顺序）。
     * 模板块在 [prepare] 里已被排除：它们是服务端给的提示文案，不参与正文渲染。
     */
    private fun withCitations(block: Block.Text, registry: SourceRegistry): String {
        val indexes = LinkedHashSet<Int>()
        for (citation in block.citations) {
            registry.add(citation.url, citation.title)?.let { indexes += it.index }
        }
        if (indexes.isEmpty()) {
            return block.text
        }
        val body = block.text.trimEnd()
        val markers = indexes.joinToString("") { "[citation:$it]" }
        return body + markers + block.text.substring(body.length)
    }
}

/**
 * 来源去重与编号，照搬 Web 的 `SourceRegistry`：
 *
 * - 非 http/https 的地址不进来（渲染层只放行网页链接）；
 * - 同一个 URL 只占一个号，后到的标题可以补全先到的 url 占位；
 * - 编号就是加入顺序。
 */
internal class SourceRegistry {

    private val sources = ArrayList<CitationSource>()
    private val byUrl = HashMap<String, CitationSource>()

    fun add(url: String, title: String?): CitationSource? {
        if (!isWebUrl(url)) {
            return null
        }
        val existing = byUrl[url]
        if (existing != null) {
            // 同一网页可能先以不完整元数据到达；后来有标题时补上，已有一律不覆盖。
            if (existing.title == existing.url && !title.isNullOrBlank()) {
                val updated = existing.copy(title = title.trim())
                byUrl[url] = updated
                sources[existing.index - 1] = updated
                return updated
            }
            return existing
        }
        val source = CitationSource(
            index = sources.size + 1,
            url = url,
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: url,
        )
        sources += source
        byUrl[url] = source
        return source
    }

    fun list(): List<CitationSource> = sources.toList()
}

/** 只接受 http/https 的网页地址，与 Web 的 `isWebUrl` 同判据（`new URL()` 能解析出协议）。 */
internal fun isWebUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    val scheme = uri.scheme?.lowercase()
    (scheme == "http" || scheme == "https") && !uri.authority.isNullOrBlank()
}.getOrDefault(false)
