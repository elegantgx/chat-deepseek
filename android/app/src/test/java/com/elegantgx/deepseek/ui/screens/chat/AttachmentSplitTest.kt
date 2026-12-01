package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用户消息附件的分组：图片画缩略图（气泡上方），其余画文件卡片（气泡下方）。
 *
 * 只测纯函数，不碰 Compose：分组错了就是「图片被画成文件行 / 文件被当图片解码」，
 * 在真机上很难一眼看出来，所以用单测钉顺序与归属。
 */
class AttachmentSplitTest {

    private fun attachment(id: String, isImage: Boolean) = Attachment.of(
        id = id,
        serverId = id,
        name = id,
        size = 1,
        isImage = isImage,
        mimeType = if (isImage) "image/png" else "text/plain",
    )

    @Test
    fun `图片与非图片按原顺序拆成两组`() {
        val (images, files) = splitAttachmentFiles(
            listOf(
                attachment("a", isImage = true),
                attachment("b", isImage = false),
                attachment("c", isImage = true),
                attachment("d", isImage = false),
            ),
        )
        assertEquals(listOf("a", "c"), images.map { it.id })
        assertEquals(listOf("b", "d"), files.map { it.id })
    }

    @Test
    fun `空列表与纯图片都不出错`() {
        val empty = splitAttachmentFiles(emptyList())
        assertTrue(empty.first.isEmpty())
        assertTrue(empty.second.isEmpty())

        val (images, files) = splitAttachmentFiles(listOf(attachment("i", isImage = true)))
        assertEquals(listOf("i"), images.map { it.id })
        assertTrue(files.isEmpty())
    }
}
