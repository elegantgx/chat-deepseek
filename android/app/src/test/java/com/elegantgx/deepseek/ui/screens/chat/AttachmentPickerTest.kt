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

/**
 * 拍照中转文件的读法。
 *
 * 只钉「File → OutgoingFile → 删临时文件」这条纯逻辑，不碰 Compose、不碰 FileProvider：
 * `createPhotoFile` / launcher 那几段要真 Context，留给真机验收。
 */
class AttachmentPickerTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `拍照文件读成 jpeg 图片并保留时间戳文件名`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val file = folder.newFile("photo-1700000000000.jpg").apply { writeBytes(bytes) }

        val photo = readCapturedPhoto(file)

        assertNotNull(photo)
        // 名字直接沿用临时文件名：用户看到的附件名就是 photo-<时间戳>.jpg。
        assertEquals("photo-1700000000000.jpg", photo!!.name)
        // TakePicture 写出的就是 JPEG；不看扩展名也不查 MIME——相机给的临时文件没有可靠类型。
        assertTrue(photo.isImage)
        assertEquals("image/jpeg", photo.mimeType)
        assertArrayEquals(bytes, photo.bytes)
        assertTrue(photo.id.isNotBlank())
    }

    @Test
    fun `读回后临时文件立刻删掉`() {
        val file = folder.newFile("photo-1.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        assertNotNull(readCapturedPhoto(file))

        // 上传用的是内存里的 bytes；临时代理文件留着只会让 cache 里堆原图。
        assertFalse(file.exists())
    }

    @Test
    fun `文件不存在或读失败时返回 null`() {
        // 手机会在进程被回收、或相机 App 没写文件时走到这里；抛异常会让界面线程崩掉。
        assertNull(readCapturedPhoto(File(folder.root, "not-there.jpg")))
    }

    @Test
    fun `相机返回成功但写了个空文件时按读失败处理`() {
        val file = folder.newFile("photo-empty.jpg")

        assertNull(readCapturedPhoto(file))
        // 0 字节附件传上去只会让服务端报错，临时文件同样要清掉。
        assertFalse(file.exists())
    }
}
