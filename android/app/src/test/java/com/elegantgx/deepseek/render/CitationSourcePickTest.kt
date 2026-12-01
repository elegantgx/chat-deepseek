package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 42 来源卡的数据选择：角标点进来只显示这一条，来源条点进来是总览。
 *
 * 角标编号与来源表 index 同源（`[citation:N]` 的 N 就是 `CitationSource.index`），
 * 所以不需要额外映射；要点是「只显示一条」而不是退回总览。
 */
class CitationSourcePickTest {

    private fun searchResult(vararg items: Pair<String, String>): Block = Block.from(
        buildJsonObject {
            put("type", "web_search_tool_result")
            put("tool_use_id", "t1")
            put(
                "content",
                JsonArray(
                    items.map { (itemUrl, itemTitle) ->
                        buildJsonObject {
                            put("type", "web_search_result")
                            put("url", itemUrl)
                            put("title", itemTitle)
                        }
                    },
                ),
            )
        },
    )

    private fun serverToolUse(id: String): Block = Block.from(
        buildJsonObject {
            put("type", "server_tool_use")
            put("id", id)
            put("name", "deepseek_web_search")
            put("kind", "search")
        },
    )

    private fun twoSourceReply(): RenderedReply = ReplyMarkdown.prepare(
        Message.assistant(
            id = "r1",
            createdAt = 0,
            blocks = listOf(
                serverToolUse("t1"),
                searchResult("https://a.example/1" to "A", "https://b.example/2" to "B"),
                Block.text("正文"),
            ),
        ),
    )

    @Test
    fun `角标编号只取对应的一条来源`() {
        val rendered = twoSourceReply()
        assertEquals(listOf(2), rendered.sourcesFor(2).map { it.index })
        assertEquals(listOf(1), rendered.sourcesFor(1).map { it.index })
    }

    @Test
    fun `null 表示来源条的总览`() {
        assertEquals(listOf(1, 2), twoSourceReply().sourcesFor(null).map { it.index })
    }

    @Test
    fun `编号对不上时是空表，不退回总览`() {
        assertEquals(emptyList(), twoSourceReply().sourcesFor(9))
    }
}
