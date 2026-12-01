package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Citation
import com.elegantgx.deepseek.data.model.Message
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 引用角标编号与插入位置：必须和 Web 的 `SourceRegistry` / `joinTextBlocks` 一致，
 * 否则同一条会话两端看到的角标数字不同。
 */
class ReplyMarkdownTest {

    @Test
    fun `来源按搜索结果顺序编号，角标插在块尾空白之前`() {
        val reply = Message.assistant(
            id = "r1",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search"),
                searchResult("t1", "https://a.example/x" to "A", "https://b.example/y" to "B"),
                Block.text(
                    text = "答案。 \n",
                    citations = listOf(
                        // 正文引用顺序与来源顺序无关；只在引用里出现的地址补在末尾。
                        Citation.of("https://a.example/x", "A", "答案"),
                        Citation.of("https://c.example/z", null, "答案"),
                    ),
                ),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        assertEquals(
            listOf(
                Triple(1, "https://a.example/x", "A"),
                Triple(2, "https://b.example/y", "B"),
                Triple(3, "https://c.example/z", "https://c.example/z"),
            ),
            rendered.sources.map { Triple(it.index, it.url, it.title) },
        )
        val group = rendered.textGroups.single()
        assertEquals(listOf(2), group.indexes)
        assertEquals("答案。[citation:1][citation:3] \n", group.markdown)
    }

    @Test
    fun `同一地址只占一个来源号`() {
        val reply = Message.assistant(
            id = "r2",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search"),
                searchResult("t1", "https://a.example/x" to "A", "https://a.example/x" to "A"),
                Block.text(
                    text = "答案",
                    citations = listOf(
                        Citation.of("https://a.example/x", "A", "答案"),
                        Citation.of("https://a.example/x", "A", "答案"),
                    ),
                ),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        assertEquals(1, rendered.sources.size)
        assertEquals("答案[citation:1]", rendered.textGroups.single().markdown)
    }

    @Test
    fun `deep_search 读过的网页也进来源表`() {
        val reply = Message.assistant(
            id = "r3",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "deep_search"),
                fetchResult("t1", "https://f.example/page", "F"),
                Block.text("答案"),
            ),
        )

        assertEquals(
            listOf(Triple(1, "https://f.example/page", "F")),
            ReplyMarkdown.prepare(reply).sources.map { Triple(it.index, it.url, it.title) },
        )
    }

    @Test
    fun `搜索结果带站点日期与摘要，进来源表也进来源卡`() {
        val reply = Message.assistant(
            id = "r6",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search", query = "重组"),
                searchResultWithMeta(
                    "t1",
                    url = "https://juejin.cn/post/1",
                    title = "重组优化",
                    siteName = "掘金",
                    pageAge = "2026-07-18T00:00:00Z",
                    snippet = "把行内读取收窄到单个字段。",
                ),
                Block.text("答案"),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        val source = rendered.searchResults.single()
        assertEquals(1, source.index)
        assertEquals("掘金", source.siteName)
        assertEquals("2026-07-18T00:00:00Z", source.publishedAt)
        assertEquals("把行内读取收窄到单个字段。", source.snippet)
        // 没有搜索结果以外的来源时，两张表是同一份。
        assertEquals(rendered.sources, rendered.searchResults)
    }

    @Test
    fun `站点名缺省时用域名兜底并去掉 www`() {
        val reply = Message.assistant(
            id = "r7",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search"),
                searchResult("t1", "https://www.example.com/a" to "A"),
            ),
        )

        val source = ReplyMarkdown.prepare(reply).searchResults.single()
        assertEquals("example.com", source.siteName)
        assertNull(source.publishedAt)
        assertNull(source.snippet)
    }

    @Test
    fun `searchResults 只收搜索结果的网页，deep_search 读过的网页只进完整来源表`() {
        val reply = Message.assistant(
            id = "r8",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search"),
                searchResult("t1", "https://a.example/x" to "A"),
                serverToolUse("t2", "deep_search"),
                fetchResult("t2", "https://f.example/page", "F"),
                Block.text("答案"),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        assertEquals(
            listOf("https://a.example/x", "https://f.example/page"),
            rendered.sources.map { it.url },
        )
        assertEquals(listOf("https://a.example/x"), rendered.searchResults.map { it.url })
    }

    @Test
    fun `42 全量来源与正文角标同源，deep_search 读过的网页进 sources 不进 searchResults`() {
        val reply = Message.assistant(
            id = "r10",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1", "search"),
                searchResult("t1", "https://a.example/x" to "A"),
                serverToolUse("t2", "deep_search"),
                fetchResult("t2", "https://f.example/page", "F"),
                Block.text(
                    text = "答案",
                    citations = listOf(Citation.of("https://f.example/page", "F", "答案")),
                ),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        // 42 与「N 个网页」现在都用完整 sources：index 就是正文角标里的 N（从 1 起顺排），
        // 角标 [citation:2] 直接对应 sources[1]（deep_search 读过的网页）。
        assertEquals(
            listOf(1 to "https://a.example/x", 2 to "https://f.example/page"),
            rendered.sources.map { it.index to it.url },
        )
        // searchResults 的语义不变（只收搜索结果），index 与完整表同源，不重新编号。
        assertEquals(
            listOf(1 to "https://a.example/x"),
            rendered.searchResults.map { it.index to it.url },
        )
        assertEquals("答案[citation:2]", rendered.textGroups.single().markdown)
    }

    @Test
    fun `先到的引用占位后到的搜索元数据会补全`() {
        val reply = Message.assistant(
            id = "r9",
            createdAt = 0,
            blocks = listOf(
                // 引用先出现：这时只有 url 和标题，站点/日期/摘要都还没有。
                Block.text(
                    text = "答案",
                    citations = listOf(Citation.of("https://a.example/x", "A", "答案")),
                ),
                serverToolUse("t1", "search"),
                searchResultWithMeta(
                    "t1",
                    url = "https://a.example/x",
                    title = "A",
                    siteName = "A 站",
                    pageAge = "2026-01-02T00:00:00Z",
                    snippet = "摘要",
                ),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        // 引用表与来源卡指向同一条，编号不变，晚到的元数据补上。
        val source = rendered.searchResults.single()
        assertEquals(1, source.index)
        assertEquals("A 站", source.siteName)
        assertEquals("摘要", source.snippet)
        assertEquals(rendered.sources, rendered.searchResults)
    }

    @Test
    fun `模板块不参与 markdown 渲染`() {
        val reply = Message.assistant(
            id = "r4",
            createdAt = 0,
            blocks = listOf(
                Block.text("服务端提示").withTemplate(true),
                Block.text("正文 **粗**"),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        val group = rendered.textGroups.single()
        assertEquals(listOf(1), group.indexes)
        assertEquals("正文 **粗**", group.markdown)
    }

    @Test
    fun `非网页地址不进来源表，也没有角标`() {
        val reply = Message.assistant(
            id = "r5",
            createdAt = 0,
            blocks = listOf(
                Block.text(
                    text = "正文",
                    citations = listOf(Citation.of("javascript:alert(1)", null, "正文")),
                ),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        assertEquals(emptyList<CitationSource>(), rendered.sources)
        assertEquals("正文", rendered.textGroups.single().markdown)
    }

    @Test
    fun `引用块后另起的句号块会并回上一段，不单独成段`() {
        // 真机：服务端在带引用的块后另起一块，句号落在后一块；逐块渲染时句号成了独立段落。
        val reply = Message.assistant(
            id = "r11",
            createdAt = 0,
            blocks = listOf(
                Block.text(
                    text = "答案",
                    citations = listOf(Citation.of("https://a.example/x", "A", "答案")),
                ),
                Block.text("。"),
            ),
        )

        val rendered = ReplyMarkdown.prepare(reply)

        val group = rendered.textGroups.single()
        assertEquals(listOf(0, 1), group.indexes)
        assertEquals("答案[citation:1]。", group.markdown)
    }

    @Test
    fun `思考块会把文本组切开`() {
        val thinking = Block.from(
            buildJsonObject {
                put("type", "thinking")
                put("thinking", "想")
            },
        )
        val reply = Message.assistant(
            id = "r12",
            createdAt = 0,
            blocks = listOf(
                Block.text("前"),
                thinking,
                Block.text("后"),
            ),
        )

        val groups = ReplyMarkdown.prepare(reply).textGroups

        assertEquals(2, groups.size)
        assertEquals(listOf(0), groups[0].indexes)
        assertEquals("前", groups[0].markdown)
        assertEquals(listOf(2), groups[1].indexes)
        assertEquals("后", groups[1].markdown)
    }

    @Test
    fun `搜索结果块不在正文里画，也不会切断文本组`() {
        // 和 Web 的 pendingText 一致：只有思考/工具调用会收段，结果块不参与正文排版。
        val reply = Message.assistant(
            id = "r13",
            createdAt = 0,
            blocks = listOf(
                Block.text("前"),
                searchResult("t1", "https://a.example/x" to "A"),
                Block.text("后"),
            ),
        )

        val group = ReplyMarkdown.prepare(reply).textGroups.single()
        assertEquals(listOf(0, 2), group.indexes)
        assertEquals("前后", group.markdown)
    }

    private fun serverToolUse(id: String, kind: String, query: String = "q"): Block = Block.from(
        buildJsonObject {
            put("type", "server_tool_use")
            put("id", id)
            put("name", "deepseek_web_search")
            put("kind", kind)
            put(
                "input",
                buildJsonObject {
                    put("action", "search")
                    put("queries", JsonArray(listOf(JsonPrimitive(query))))
                },
            )
        },
    )

    /** 带站点/日期/摘要的搜索结果：42 来源卡要显示的元数据都在这里。 */
    private fun searchResultWithMeta(
        toolUseId: String,
        url: String,
        title: String,
        siteName: String? = null,
        pageAge: String? = null,
        snippet: String? = null,
    ): Block = Block.from(
        buildJsonObject {
            put("type", "web_search_tool_result")
            put("tool_use_id", toolUseId)
            put(
                "content",
                JsonArray(
                    listOf(
                        buildJsonObject {
                            put("type", "web_search_result")
                            put("url", url)
                            put("title", title)
                            if (siteName != null) put("site_name", siteName)
                            if (pageAge != null) put("page_age", pageAge)
                            if (snippet != null) put("snippet", snippet)
                        },
                    ),
                ),
            )
        },
    )

    private fun searchResult(toolUseId: String, vararg items: Pair<String, String>): Block = Block.from(
        buildJsonObject {
            put("type", "web_search_tool_result")
            put("tool_use_id", toolUseId)
            put(
                "content",
                JsonArray(
                    items.map { (url, title) ->
                        buildJsonObject {
                            put("type", "web_search_result")
                            put("url", url)
                            put("title", title)
                        }
                    },
                ),
            )
        },
    )

    private fun fetchResult(toolUseId: String, url: String, title: String): Block = Block.from(
        buildJsonObject {
            put("type", "web_fetch_tool_result")
            put("tool_use_id", toolUseId)
            put(
                "content",
                buildJsonObject {
                    put("type", "web_fetch_result")
                    put("url", url)
                    put(
                        "content",
                        buildJsonObject { put("title", title) },
                    )
                },
            )
        },
    )
}
