package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AttachmentPickerTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `拍照文件读成 jpeg 图片并保留时间戳文件名`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val file = folder.newFile("photo-1700000000000.jpg").apply { writeBytes(bytes) }

        val photo = readCapturedPhoto(file)

        assertNotNull(photo)
        assertEquals("photo-1700000000000.jpg", photo!!.name)
        assertTrue(photo.isImage)
        assertEquals("image/jpeg", photo.mimeType)
        assertArrayEquals(bytes, photo.bytes)
        assertTrue(photo.id.isNotBlank())
    }

    @Test
    fun `读回后临时文件立刻删掉`() {
        val file = folder.newFile("photo-1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        assertNotNull(readCapturedPhoto(file))

        assertFalse(file.exists())
    }

    @Test
    fun `文件不存在、读失败或空文件都返回 null`() {
        assertNull(readCapturedPhoto(File(folder.root, "not-there.jpg")))

        val empty = folder.newFile("photo-empty.jpg")
        assertNull(readCapturedPhoto(empty))
        assertFalse(empty.exists())
    }
}
