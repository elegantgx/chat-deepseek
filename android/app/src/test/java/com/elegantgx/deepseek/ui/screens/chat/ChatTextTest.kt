package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyError
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 聊天正文纯文本投影的判据。都是「模型 → 一行字」，不碰 Compose，所以能留在 JVM 单测里。
 */
class ChatTextTest {

    @Test
    fun `思考块按事件时间算秒`() {
        val block = Block.thinking("想", signature = null, startedAt = 1_000).withEndedAt(13_000)
        assertEquals("已思考（用时 12 秒）", thinkingLabel(block))
    }

    @Test
    fun `历史数据只有 elapsedSeconds 时也算耗时`() {
        val block = Block.from(
            buildJsonObject {
                put("type", "thinking")
                put("thinking", "想")
                put("elapsedSeconds", 7.4)
            },
        ) as Block.Thinking
        assertEquals("已思考（用时 7 秒）", thinkingLabel(block))
    }

    @Test
    fun `有开始没结束表示还在思考`() {
        val block = Block.thinking("想", signature = null, startedAt = 1_000)
        assertEquals("正在思考…", thinkingLabel(block))
    }

    @Test
    fun `没有时间的思考块不留白`() {
        val block = Block.thinking("想", signature = null, startedAt = null)
        assertEquals("已思考", thinkingLabel(block))
    }

    @Test
    fun `等待回复`() {
        assertEquals("等待回复…", replyStateLabel(Message.assistant(id = "a", createdAt = 0)))
    }

    @Test
    fun `流式思考且还没有正文`() {
        val reply = Message.assistant(
            id = "a",
            createdAt = 0,
            thinking = true,
            status = ReplyStatus.STREAMING,
        )
        assertEquals("正在深度思考…", replyStateLabel(reply))
    }

    @Test
    fun `流式已有正文就不再提示状态`() {
        val reply = Message.assistant(
            id = "a",
            createdAt = 0,
            status = ReplyStatus.STREAMING,
            blocks = listOf(Block.text("你好")),
        )
        assertNull(replyStateLabel(reply))
    }

    @Test
    fun `失败带服务端文案时优先显示它`() {
        val reply = Message.assistant(id = "a", createdAt = 0, status = ReplyStatus.ERROR)
            .withError(ReplyError.of("network", "网络错误"))
        assertEquals("网络错误", replyStateLabel(reply))
    }

    @Test
    fun `失败没有文案时也有兜底`() {
        val reply = Message.assistant(id = "a", createdAt = 0, status = ReplyStatus.ERROR)
        assertEquals("回复失败", replyStateLabel(reply))
    }

    @Test
    fun `停止与正常结束`() {
        assertEquals(
            "已停止",
            replyStateLabel(Message.assistant(id = "a", createdAt = 0, status = ReplyStatus.STOPPED)),
        )
        assertNull(replyStateLabel(Message.assistant(id = "a", createdAt = 0, status = ReplyStatus.DONE)))
    }

    @Test
    fun `附件提示把文件名排成一行`() {
        assertNull(attachmentLabel(emptyList()))
        val files = listOf(
            Attachment.of("1", "s1", "a.png", 10, true, "image/png"),
            Attachment.of("2", null, "", 0, false, "text/plain"),
        )
        assertEquals("附件：a.png、未命名文件", attachmentLabel(files))
    }

    @Test
    fun `内容长度只数正文与思考`() {
        val reply = Message.assistant(
            id = "a",
            createdAt = 0,
            blocks = listOf(
                Block.text("ab"),
                Block.thinking("想", signature = null, startedAt = null),
            ),
        )
        assertEquals(3, contentLength(reply))
    }

    @Test
    fun `流式正文超过上限时退回纯文本`() {
        // 非流式（定稿/历史会话）一律完整排版，不受上限影响。
        assertEquals(true, streamingMarkdownEnabled(streaming = false, textLength = 100_000))
        // 上限本身仍排版；超过一个字符就退回纯文本。
        assertEquals(true, streamingMarkdownEnabled(streaming = true, textLength = STREAMING_MARKDOWN_MAX_CHARS))
        assertEquals(false, streamingMarkdownEnabled(streaming = true, textLength = STREAMING_MARKDOWN_MAX_CHARS + 1))
    }
}
