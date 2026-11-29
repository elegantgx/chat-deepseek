package com.elegantgx.deepseek.data.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 扩展名白名单，对应 `src/services/uploadExts.ts`。
 *
 * 表本身是从网页端那份逐条生成的（981 项、顺序一致），这里只钉住判据的边界：
 * 大小写、无扩展名、隐藏文件、以及网页端明确不收的 heic/heif。
 * 表里多一项少一项不会在这里暴露——改表请拿网页端那份对一遍。
 */
class UploadExtsTest {

    @Test
    fun `常见格式接受，表外格式拒绝`() {
        assertTrue(isAcceptedExt("照片.png"))
        assertTrue(isAcceptedExt("说明.md"))
        assertTrue(isAcceptedExt("电子书.epub"))
        assertTrue(isAcceptedExt("压缩.svgz"))
        assertTrue(isAcceptedExt("代码.kt"))

        assertFalse(isAcceptedExt("拍的照片.heic"), "网页端明确不收 heic")
        assertFalse(isAcceptedExt("视频.mov"))
        assertFalse(isAcceptedExt("程序.exe"))
        assertFalse(isAcceptedExt("README"))
        assertFalse(isAcceptedExt(".bashrc"), "点开头的没有扩展名")
        assertFalse(isAcceptedExt("备份.tar.gz.xz"))
    }

    @Test
    fun `扩展名大小写不敏感，取最后一段`() {
        assertTrue(isAcceptedExt("照片.PNG"))
        assertTrue(isAcceptedExt("说明.MD"))
        assertEquals("png", fileExt("照片.PNG"))
        assertEquals("gz", fileExt("备份.tar.gz"))
        assertEquals("", fileExt("README"))
        assertEquals("", fileExt(".bashrc"))
    }
}
