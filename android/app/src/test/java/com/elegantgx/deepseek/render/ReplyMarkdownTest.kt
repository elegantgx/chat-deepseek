package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Citation
import com.elegantgx.deepseek.data.model.Message
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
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
                CitationSource(1, "https://a.example/x", "A"),
                CitationSource(2, "https://b.example/y", "B"),
                CitationSource(3, "https://c.example/z", "https://c.example/z"),
            ),
            rendered.sources,
        )
        assertEquals("答案。[citation:1][citation:3] \n", rendered.textBlocks[2])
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
        assertEquals("答案[citation:1]", rendered.textBlocks[2])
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
            listOf(CitationSource(1, "https://f.example/page", "F")),
            ReplyMarkdown.prepare(reply).sources,
        )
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

        assertEquals(setOf(1), rendered.textBlocks.keys)
        assertEquals("正文 **粗**", rendered.textBlocks[1])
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
        assertEquals("正文", rendered.textBlocks[0])
    }

    private fun serverToolUse(id: String, kind: String): Block = Block.from(
        buildJsonObject {
            put("type", "server_tool_use")
            put("id", id)
            put("name", "deepseek_web_search")
            put("kind", kind)
            put(
                "input",
                buildJsonObject {
                    put("action", "search")
                    put("queries", JsonArray(listOf(JsonPrimitive("q"))))
                },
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
