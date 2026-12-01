package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.Versions
import com.elegantgx.deepseek.data.text.UiText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 聊天气泡判据的 JVM 单测：思考用时/标题/默认展开、复制文本、等待首字、分支计数。
 * 只碰模型与纯函数，不碰 Compose。
 */
class ChatTextTest {

    private fun reply(
        status: String = ReplyStatus.STREAMING,
        blocks: List<Block> = emptyList(),
        thinking: Boolean? = null,
    ) = Message.assistant(
        id = "a",
        createdAt = 0,
        thinking = thinking,
        status = status,
        blocks = blocks,
    )

    private fun thinkingBlock(
        text: String = "想",
        startedAt: Long? = 1_000,
        endedAt: Long? = null,
        elapsed: Double? = null,
    ): Block.Thinking {
        val json = buildJsonObject {
            put("type", "thinking")
            put("thinking", text)
            if (startedAt != null) put("startedAt", startedAt)
            if (endedAt != null) put("endedAt", endedAt)
            if (elapsed != null) put("elapsedSeconds", elapsed)
        }
        return Block.from(json) as Block.Thinking
    }

    @Test
    fun `思考块按事件时间算秒`() {
        val reply = reply(blocks = listOf(thinkingBlock(startedAt = 1_000, endedAt = 13_000)))
        assertEquals(12, thinkingSeconds(reply, now = 0))
    }

    @Test
    fun `历史数据只有 elapsedSeconds 时也算耗时`() {
        val reply = reply(blocks = listOf(thinkingBlock(startedAt = null, elapsed = 7.4)))
        assertEquals(7, thinkingSeconds(reply, now = 0))
    }

    @Test
    fun `多段思考求和`() {
        val reply = reply(
            blocks = listOf(
                thinkingBlock(startedAt = 0, endedAt = 3_000),
                thinkingBlock(startedAt = 10_000, endedAt = 18_000),
            ),
        )
        assertEquals(11, thinkingSeconds(reply, now = 0))
    }

    @Test
    fun `思考中把 now 算进耗时`() {
        val reply = reply(blocks = listOf(thinkingBlock(startedAt = 0, endedAt = null)))
        assertEquals(5, thinkingSeconds(reply, now = 5_000))
    }

    @Test
    fun `有一个块没有时间就不显示用时`() {
        val reply = reply(
            blocks = listOf(
                thinkingBlock(startedAt = 0, endedAt = 3_000),
                thinkingBlock(startedAt = null, endedAt = null),
            ),
        )
        assertNull(thinkingSeconds(reply, now = 0))
    }

    @Test
    fun `思考标题：进行中是正在思考`() {
        val reply = reply(blocks = listOf(thinkingBlock(startedAt = 0)))
        assertEquals(
            UiText.res(R.string.android_thinking_running),
            thinkingTitle(reply, now = 2_000),
        )
    }

    @Test
    fun `思考标题：正文到达后显示用时`() {
        val reply = reply(
            blocks = listOf(thinkingBlock(startedAt = 0, endedAt = 12_000), Block.text("回答")),
        )
        assertEquals(
            UiText.res(R.string.android_thinking_seconds, "count" to 12),
            thinkingTitle(reply, now = 0),
        )
    }

    @Test
    fun `思考标题：没有时间戳时不留空`() {
        val reply = reply(blocks = listOf(thinkingBlock(startedAt = null), Block.text("回答")))
        assertEquals(UiText.res(R.string.android_thinking_done), thinkingTitle(reply, now = 0))
    }

    @Test
    fun `思考标题：没有正文就结束是已停止思考`() {
        val reply = reply(
            status = ReplyStatus.STOPPED,
            blocks = listOf(thinkingBlock(startedAt = 0, endedAt = 1_000)),
        )
        assertEquals(
            UiText.res(R.string.android_thinking_stopped),
            thinkingTitle(reply, now = 0),
        )
    }

    @Test
    fun `没有思考块就没有折叠条标题`() {
        assertNull(thinkingTitle(reply(blocks = listOf(Block.text("回答"))), now = 0))
    }

    @Test
    fun `默认展开只在思考进行中`() {
        val thinking = thinkingBlock(startedAt = 0)
        assertTrue(thinkingExpandedByDefault(reply(blocks = listOf(thinking))))
        assertFalse(
            thinkingExpandedByDefault(reply(status = ReplyStatus.DONE, blocks = listOf(thinking))),
        )
        assertFalse(
            thinkingExpandedByDefault(
                reply(blocks = listOf(thinking, Block.text("回答"))),
            ),
        )
    }

    @Test
    fun `复制文本跳过模板块并空行分块`() {
        val reply = reply(
            status = ReplyStatus.DONE,
            blocks = listOf(
                Block.text("第一段"),
                Block.text("提示").withTemplate(true),
                Block.text("第二段"),
            ),
        )
        assertEquals("第一段\n\n第二段", replyPlainText(reply))
    }

    @Test
    fun `等待首字只在还没有任何块时成立`() {
        assertTrue(waitingForFirstToken(reply()))
        assertFalse(waitingForFirstToken(reply(blocks = listOf(thinkingBlock(startedAt = 0)))))
        assertFalse(waitingForFirstToken(reply(status = ReplyStatus.DONE)))
    }

    @Test
    fun `分支计数只在多版本时出现`() {
        assertNull(branchLabel(null))
        assertNull(branchLabel(Versions(listOf("a"), 0)))
        assertEquals("2 / 3", branchLabel(Versions(listOf("a", "b", "c"), 1)))
    }

    @Test
    fun `流式正文字数上限`() {
        assertTrue(streamingMarkdownEnabled(streaming = true, textLength = 100))
        assertFalse(streamingMarkdownEnabled(streaming = true, textLength = STREAMING_MARKDOWN_MAX_CHARS + 1))
        assertTrue(streamingMarkdownEnabled(streaming = false, textLength = 100_000))
    }

    @Test
    fun `流式节拍按正文长度分档`() {
        assertEquals(120L, streamRenderIntervalMs(0))
        assertEquals(120L, streamRenderIntervalMs(6_000))
        assertEquals(150L, streamRenderIntervalMs(6_001))
        assertEquals(150L, streamRenderIntervalMs(12_000))
        assertEquals(200L, streamRenderIntervalMs(12_001))
    }

    @Test
    fun `思考区按搜索步骤分段，相邻思考块合并`() {
        val reply = reply(
            status = ReplyStatus.DONE,
            blocks = listOf(
                thinkingBlock("第一段"),
                thinkingBlock("接着想"),
                toolUse(action = "search", queries = listOf("a", "b")),
                searchResultBlock("t1", "https://a.example/x", "https://b.example/y"),
                thinkingBlock("第二段"),
            ),
        )

        assertEquals(
            listOf(
                ReplyStep.Thinking("第一段接着想"),
                ReplyStep.Tool(
                    UiText.res(
                        R.string.android_tool_search_with_results,
                        "head" to UiText.res(
                            R.string.android_tool_search_query,
                            "query" to "a、b",
                        ),
                        "count" to 2,
                    ),
                ),
                ReplyStep.Thinking("第二段"),
            ),
            replySteps(reply),
        )
    }

    @Test
    fun `打开与阅读步骤用网页标题，缺标题时用地址`() {
        val reply = reply(
            status = ReplyStatus.DONE,
            blocks = listOf(
                toolUse(action = "open_page", id = "t1", url = "https://a.example/x"),
                fetchBlock("t1", "https://a.example/x", "网页 A"),
                toolUse(action = "read_link", id = "t2", url = "https://b.example/y"),
                toolUse(action = "find", id = "t3", pattern = "重点"),
            ),
        )

        assertEquals(
            listOf(
                ReplyStep.Tool(
                    UiText.res(R.string.android_tool_open, "label" to UiText.raw("网页 A")),
                ),
                // 没有结果块的阅读步骤只能显示输入的地址。
                ReplyStep.Tool(
                    UiText.res(
                        R.string.android_tool_read,
                        "label" to UiText.raw("https://b.example/y"),
                    ),
                ),
                ReplyStep.Tool(
                    UiText.res(R.string.android_tool_find, "pattern" to "重点"),
                ),
            ),
            replySteps(reply),
        )
    }

    @Test
    fun `没有思考也没有工具调用时没有步骤`() {
        assertEquals(emptyList<ReplyStep>(), replySteps(reply(blocks = listOf(Block.text("回答")))))
    }

    @Test
    fun `长按菜单只给这条消息能做的动作`() {
        val user = Message.user(id = "u", createdAt = 0, content = "问题")
        assertEquals(listOf(MessageAction.COPY, MessageAction.SELECT_TEXT), messageActions(user))

        // 空消息没有可复制的正文，也就没有菜单项。
        assertEquals(emptyList<MessageAction>(), messageActions(Message.user(id = "u2", createdAt = 0, content = "")))

        // 回复定稿：复制/选择/朗读/重新生成都在。
        assertEquals(
            listOf(
                MessageAction.COPY,
                MessageAction.SELECT_TEXT,
                MessageAction.SPEAK,
                MessageAction.REGENERATE,
            ),
            messageActions(
                reply(status = ReplyStatus.DONE, blocks = listOf(Block.text("回答"))),
            ),
        )

        // 流式中不给「重新生成」：会和正在跑的生成打架。
        assertEquals(
            listOf(MessageAction.COPY, MessageAction.SELECT_TEXT, MessageAction.SPEAK),
            messageActions(reply(status = ReplyStatus.STREAMING, blocks = listOf(Block.text("半句")))),
        )

        // 失败回复没有正文，但还能重来一次。
        assertEquals(
            listOf(MessageAction.REGENERATE),
            messageActions(reply(status = ReplyStatus.ERROR)),
        )
    }

    @Test
    fun `来源日期只取 RFC 3339 的日期部分`() {
        assertEquals("2026-07-18", sourceDateLabel("2026-07-18T00:00:00Z"))
        // 爬虫抓到的原始日期不是 RFC 3339，原样显示，不猜格式。
        assertEquals("2026年7月18日", sourceDateLabel("2026年7月18日"))
        assertNull(sourceDateLabel(null))
        assertNull(sourceDateLabel("   "))
    }

    private fun toolUse(
        action: String,
        id: String = "t1",
        queries: List<String> = listOf("q"),
        url: String? = null,
        pattern: String? = null,
    ): Block = Block.from(
        buildJsonObject {
            put("type", "server_tool_use")
            put("id", id)
            put("name", "deepseek_web_search")
            put("kind", "deep_search")
            put(
                "input",
                buildJsonObject {
                    put("action", action)
                    if (action == "search") {
                        put("queries", JsonArray(queries.map { JsonPrimitive(it) }))
                    }
                    if (url != null) put("url", url)
                    if (pattern != null) put("pattern", pattern)
                },
            )
        },
    )

    private fun searchResultBlock(toolUseId: String, vararg urls: String): Block = Block.from(
        buildJsonObject {
            put("type", "web_search_tool_result")
            put("tool_use_id", toolUseId)
            put(
                "content",
                JsonArray(
                    urls.map { url ->
                        buildJsonObject {
                            put("type", "web_search_result")
                            put("url", url)
                            put("title", url)
                        }
                    },
                ),
            )
        },
    )

    private fun fetchBlock(toolUseId: String, url: String, title: String): Block = Block.from(
        buildJsonObject {
            put("type", "web_fetch_tool_result")
            put("tool_use_id", toolUseId)
            put(
                "content",
                buildJsonObject {
                    put("type", "web_fetch_result")
                    put("url", url)
                    put("content", buildJsonObject { put("title", title) })
                },
            )
        },
    )
}
