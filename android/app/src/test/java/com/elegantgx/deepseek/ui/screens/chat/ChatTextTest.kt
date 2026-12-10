package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyError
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

class ChatTextTest {

    private fun reply(
        status: String = ReplyStatus.STREAMING,
        blocks: List<Block> = emptyList(),
        thinking: Boolean? = null,
    ) = Message.assistant(id = "a", createdAt = 0, thinking = thinking, status = status, blocks = blocks)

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
    fun `思考用时按事件时间或 elapsedSeconds 求和，进行中把 now 算进去`() {
        assertEquals(
            12,
            thinkingSeconds(reply(blocks = listOf(thinkingBlock(startedAt = 1_000, endedAt = 13_000))), now = 0),
        )
        assertEquals(7, thinkingSeconds(reply(blocks = listOf(thinkingBlock(startedAt = null, elapsed = 7.4))), now = 0))
        assertEquals(
            11,
            thinkingSeconds(
                reply(
                    blocks = listOf(
                        thinkingBlock(startedAt = 0, endedAt = 3_000),
                        thinkingBlock(startedAt = 10_000, endedAt = 18_000),
                    ),
                ),
                now = 0,
            ),
        )
        assertEquals(5, thinkingSeconds(reply(blocks = listOf(thinkingBlock(startedAt = 0))), now = 5_000))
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
    fun `思考标题：进行中与已停止、正文到达后显示用时、没有时间戳只写已思考`() {
        assertEquals(
            UiText.res(R.string.android_thinking_running),
            thinkingTitle(reply(blocks = listOf(thinkingBlock(startedAt = 0))), now = 2_000),
        )
        assertEquals(
            UiText.res(R.string.android_thinking_stopped),
            thinkingTitle(
                reply(status = ReplyStatus.STOPPED, blocks = listOf(thinkingBlock(startedAt = 0, endedAt = 1_000))),
                now = 0,
            ),
        )
        assertEquals(
            UiText.res(R.string.android_thinking_seconds, "count" to 12),
            thinkingTitle(reply(blocks = listOf(thinkingBlock(startedAt = 0, endedAt = 12_000), Block.text("回答"))), now = 0),
        )
        assertEquals(
            UiText.res(R.string.android_thinking_done),
            thinkingTitle(reply(blocks = listOf(thinkingBlock(startedAt = null), Block.text("回答"))), now = 0),
        )
        assertNull(thinkingTitle(reply(blocks = listOf(Block.text("回答"))), now = 0))
    }

    @Test
    fun `默认展开只在思考进行中，等待首字只在还没有任何块时成立`() {
        val thinking = thinkingBlock(startedAt = 0)
        assertTrue(thinkingExpandedByDefault(reply(blocks = listOf(thinking))))
        assertFalse(thinkingExpandedByDefault(reply(status = ReplyStatus.DONE, blocks = listOf(thinking))))
        assertFalse(thinkingExpandedByDefault(reply(blocks = listOf(thinking, Block.text("回答")))))

        assertTrue(waitingForFirstToken(reply()))
        assertFalse(waitingForFirstToken(reply(blocks = listOf(thinkingBlock(startedAt = 0)))))
        assertFalse(waitingForFirstToken(reply(status = ReplyStatus.DONE)))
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
    fun `流式正文字数上限与节拍分档`() {
        assertTrue(streamingMarkdownEnabled(streaming = true, textLength = 100))
        assertFalse(streamingMarkdownEnabled(streaming = true, textLength = STREAMING_MARKDOWN_MAX_CHARS + 1))
        assertTrue(streamingMarkdownEnabled(streaming = false, textLength = 100_000))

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
                        "head" to UiText.res(R.string.android_tool_search_query, "query" to "a、b"),
                        "count" to 2,
                    ),
                ),
                ReplyStep.Thinking("第二段"),
            ),
            replySteps(reply),
        )

        run {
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
                    ReplyStep.Tool(UiText.res(R.string.android_tool_open, "label" to UiText.raw("网页 A"))),
                    ReplyStep.Tool(UiText.res(R.string.android_tool_read, "label" to UiText.raw("https://b.example/y"))),
                    ReplyStep.Tool(UiText.res(R.string.android_tool_find, "pattern" to "重点")),
                ),
                replySteps(reply),
            )
            assertEquals(emptyList<ReplyStep>(), replySteps(reply(blocks = listOf(Block.text("回答")))))
        }

    }

    @Test
    fun `长按菜单只给这条消息能做的动作`() {
        assertEquals(
            listOf(MessageAction.COPY, MessageAction.SELECT_TEXT, MessageAction.EDIT),
            messageActions(Message.user(id = "u", createdAt = 0, content = "问题")),
        )
        assertEquals(
            emptyList<MessageAction>(),
            messageActions(Message.user(id = "u2", createdAt = 0, content = "")),
        )
        assertEquals(
            listOf(MessageAction.COPY, MessageAction.SELECT_TEXT, MessageAction.SPEAK, MessageAction.REGENERATE),
            messageActions(reply(status = ReplyStatus.DONE, blocks = listOf(Block.text("回答")))),
        )
        assertEquals(
            listOf(MessageAction.COPY, MessageAction.SELECT_TEXT, MessageAction.SPEAK),
            messageActions(reply(status = ReplyStatus.STREAMING, blocks = listOf(Block.text("半句")))),
        )
        assertEquals(listOf(MessageAction.REGENERATE), messageActions(reply(status = ReplyStatus.ERROR)))
    }

    @Test
    fun `只有上传失败且可重试的回复才有重试入口`() {
        fun failed(kind: String, retryable: Boolean?): Message =
            reply(status = ReplyStatus.ERROR)
                .withError(ReplyError.of(kind = kind, message = "上传失败", retryable = retryable))

        // retryable 缺省（null）按可重试处理，false 才是「重试也没用」。
        assertTrue(canRetryUpload(failed(kind = "upload", retryable = true)))
        assertTrue(canRetryUpload(failed(kind = "upload", retryable = null)))
        assertFalse(canRetryUpload(failed(kind = "upload", retryable = false)))
        // 其它错误不是上传问题，重试只会重复同一次失败。
        assertFalse(canRetryUpload(failed(kind = "upstream", retryable = true)))
        // 流式中、已定稿、用户消息都不给入口。
        assertFalse(
            canRetryUpload(
                reply(status = ReplyStatus.STREAMING)
                    .withError(ReplyError.of(kind = "upload", message = "上传失败", retryable = true)),
            ),
        )
        assertFalse(canRetryUpload(reply(status = ReplyStatus.DONE)))
        assertFalse(canRetryUpload(Message.user(id = "u", createdAt = 0, content = "问题")))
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
                    if (action == "search") put("queries", JsonArray(queries.map { JsonPrimitive(it) }))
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
