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
 *
 * 编号之外还带上 42 来源卡要用的元数据（站点、日期、摘要、图标）：搜索结果块里本来就有这些
 * 字段，渲染时再拼一遍只会漏。`siteIcon` 由 UI 的 `SiteIcon` 异步加载，失败回退站点首字。
 */
data class CitationSource(
    val index: Int,
    val url: String,
    /** 服务端给的标题；缺省时用 url 兜底。 */
    val title: String,
    /** 服务端给的站点名；没有时用域名（去掉 `www.`）。 */
    val siteName: String = "",
    /** 搜索结果是 RFC 3339，阅读链接是爬虫提取的原始日期；缺省时为 null。 */
    val publishedAt: String? = null,
    /** 明文摘要；阅读链接没有摘要时为 null。 */
    val snippet: String? = null,
    /** 站点图标地址；UI 异步加载，失败/缺失时回退站点首字。 */
    val siteIcon: String? = null,
)

/** 搜索结果条目自带的展示元数据，与 Web 的 `Pick<WebSearchResult, 'snippet'|'site_icon'|'site_name'>` 对齐。 */
internal data class SourceMetadata(
    val siteName: String? = null,
    val snippet: String? = null,
    val siteIcon: String? = null,
)

/**
 * 一次回复的渲染输入：[sources] 是全局来源表（42 来源卡与来源条计数用，含 deep_search 读过的
 * 网页），[searchResults] 是其中来自搜索结果的那些（保留与 Web 对齐/测试用），
 * [textGroups] 是按 Web `joinTextBlocks` 的规则**合并相邻文本块**后的正文组。
 *
 * 中间不暴露 commonmark 的 Java 类型：解析发生在渲染时，这边只负责「正文写什么」。
 */
data class RenderedReply(
    val sources: List<CitationSource>,
    /** 搜索结果（去重、按出现顺序）；只有引用、没有搜索的回复这里是空的。 */
    val searchResults: List<CitationSource> = emptyList(),
    val textGroups: List<RenderedTextGroup>,
)

/**
 * 42 来源卡要显示哪几条：[index] 是正文角标的来源编号，非 null 时只留这一条；
 * null 表示「N 个网页」入口，显示完整总览。编号不存在时返回空表（界面给「没有来源」），
 * 而不是退回总览——用户点的是第 3 条，塞给他另一份列表比空着更奇怪。
 */
fun RenderedReply.sourcesFor(index: Int?): List<CitationSource> =
    if (index == null) sources else sources.filter { it.index == index }

/**
 * 一组被合并渲染的正文文本块。
 *
 * 服务端在挂过引用的文本块之后会另起一个文本块，句号常常落在后一块里。Web 的
 * `joinTextBlocks` 会把它们拼回同一份 markdown；Android 以前逐块渲染，句号就变成了
 * 独立段落（真机：每段引用后面的「。」单独占一行）。这里按同一规则先分组，界面层
 * 每组只渲染第一块，其余块跳过。
 *
 * [indexes] 保存组内文本块在 `reply.blocks` 里的下标（通常连续；夹在中间、不参与正文的
 * 搜索结果块不会把组切断，所以不假设一定是连续区间）。[firstIndex] 是界面渲染这一组的锚点。
 */
data class RenderedTextGroup(
    val indexes: List<Int>,
    val markdown: String,
) {
    val firstIndex: Int get() = indexes.first()
}

/**
 * 把回复整理成可渲染的 markdown。
 *
 * 存储里的正文**没有** `[citation:N]` 标记——标记是 Web 端在渲染时按块尾插入的
 * （`joinTextBlocks`）。这里照同一套规则补上：相邻文本块先合并成 [RenderedTextGroup]，
 * 引用随文本块走、插在块尾空白之前，编号由 [SourceRegistry] 统一分配；同一个 URL 只占一个号。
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
        // 来源编号按搜索结果、打开的网页在回复里出现的顺序，与正文引用无关。
        val searchOrder = LinkedHashSet<String>()
        for (block in reply.blocks) {
            if (block !is Block.ServerToolUse) continue
            when (val result = results[block.id]) {
                is Block.SearchResult -> result.items.forEach { item ->
                    if (item !is SearchItem.Result) return@forEach
                    val source = registry.add(
                        url = item.url,
                        title = item.title,
                        publishedAt = item.pageAge,
                        metadata = SourceMetadata(item.siteName, item.snippet, item.siteIcon),
                    ) ?: return@forEach
                    searchOrder += source.url
                }
                is Block.FetchResult -> {
                    val page = result.content as? FetchContent.Page
                    if (block.kind == DEEP_SEARCH && page != null) {
                        registry.add(page.url, page.title, page.publishedAt)
                    }
                }
                else -> Unit
            }
        }

        val textGroups = ArrayList<RenderedTextGroup>()
        // 和 Web 的 pendingText 一样，先把相邻文本块攒起来；遇到思考/工具调用就收一段。
        // 模板块在这里单独成段（Android 会把它画出来；不切断的话，组内后一段文字会跑到
        // 模板块前面，顺序就错了）。
        val pending = ArrayList<Pair<Int, Block.Text>>()
        fun flushTextGroup() {
            if (pending.isEmpty()) return
            val markdown = buildString {
                for ((_, block) in pending) append(withCitations(block, registry))
            }
            textGroups += RenderedTextGroup(
                indexes = pending.map { it.first },
                markdown = markdown,
            )
            pending.clear()
        }
        reply.blocks.forEachIndexed { index, block ->
            when {
                block is Block.Text && !block.isTemplate -> pending += index to block
                block is Block.Text -> flushTextGroup()
                block is Block.Thinking || block is Block.ServerToolUse -> flushTextGroup()
                // 搜索结果/读取结果不在正文里画，和 Web 一样不让它们切断文本组。
                else -> Unit
            }
        }
        flushTextGroup()

        // 元数据可能后到（先 url 后标题/摘要），所以最后按 URL 顺序从登记表里取最终形态，
        // 而不是在遍历时保存当时的快照。
        val searchResults = searchOrder.mapNotNull { registry.find(it) }
        return RenderedReply(registry.list(), searchResults, textGroups)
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
 * - 同一个 URL 只占一个号，后到的标题/站点/日期/摘要可以补全先到的占位，已有一律不覆盖；
 * - 编号就是加入顺序。
 */
internal class SourceRegistry {

    private val sources = ArrayList<CitationSource>()
    private val byUrl = HashMap<String, CitationSource>()

    fun add(
        url: String,
        title: String?,
        publishedAt: String? = null,
        metadata: SourceMetadata? = null,
    ): CitationSource? {
        if (!isWebUrl(url)) {
            return null
        }
        val domain = siteNameOf(url)
        val siteName = metadata?.siteName?.trim()?.takeIf { it.isNotEmpty() } ?: domain
        val snippet = metadata?.snippet?.trim()?.takeIf { it.isNotEmpty() }
        val siteIcon = metadata?.siteIcon?.trim()?.takeIf { it.isNotEmpty() }

        val existing = byUrl[url]
        if (existing != null) {
            var updated = existing
            if (existing.title == existing.url && !title.isNullOrBlank()) {
                updated = updated.copy(title = title.trim())
            }
            // 站点名先按域名兜底，真正的品牌名到了再补（「掘金」比「juejin.cn」好认）。
            if (existing.siteName == domain && siteName != domain) {
                updated = updated.copy(siteName = siteName)
            }
            if (existing.publishedAt == null && publishedAt != null) {
                updated = updated.copy(publishedAt = publishedAt)
            }
            if (existing.snippet == null && snippet != null) {
                updated = updated.copy(snippet = snippet)
            }
            if (existing.siteIcon == null && siteIcon != null) {
                updated = updated.copy(siteIcon = siteIcon)
            }
            if (updated != existing) {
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
            siteName = siteName,
            publishedAt = publishedAt,
            snippet = snippet,
            siteIcon = siteIcon,
        )
        sources += source
        byUrl[url] = source
        return source
    }

    fun list(): List<CitationSource> = sources.toList()

    fun find(url: String): CitationSource? = byUrl[url]
}

/** 只接受 http/https 的网页地址，与 Web 的 `isWebUrl` 同判据（`new URL()` 能解析出协议）。 */
internal fun isWebUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    val scheme = uri.scheme?.lowercase()
    (scheme == "http" || scheme == "https") && !uri.authority.isNullOrBlank()
}.getOrDefault(false)

/** 域名兜底：去掉 `www.`、转小写，与浏览器地址栏里看到的一致（照 Web 的 `getSiteName`）。 */
internal fun siteNameOf(url: String): String = runCatching {
    URI(url).host?.removePrefix("www.")?.lowercase().orEmpty()
}.getOrDefault("")
