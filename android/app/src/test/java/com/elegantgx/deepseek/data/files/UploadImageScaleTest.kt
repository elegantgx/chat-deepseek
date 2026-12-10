package com.elegantgx.deepseek.data.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UploadImageScaleTest {

    @Test
    fun `长边不超过上限时返回 null 表示原样上传`() {
        assertNull(uploadImageTargetSize(4096, 3072), "正好 4096 不缩")
        assertNull(uploadImageTargetSize(1024, 768))
        assertNull(uploadImageTargetSize(1, 1))
        assertNull(uploadImageTargetSize(4096, 1))
    }

    @Test
    fun `超限横图与竖图都按比例缩到长边上限`() {
        assertEquals(UploadImageSize(4096, 3072), uploadImageTargetSize(8000, 6000))
        assertEquals(UploadImageSize(4096, 2048), uploadImageTargetSize(8192, 4096))
        assertEquals(UploadImageSize(3072, 4096), uploadImageTargetSize(6000, 8000))
    }

    @Test
    fun `EXIF 旋转 90 度后按摆正方向算目标尺寸`() {
        assertEquals(
            UploadImageSize(4096, 3072),
            uploadImageTargetSize(6000, 8000, quarterTurns = 1),
        )
    }

    @Test
    fun `极细长图的短边至少保留 1px`() {
        assertEquals(UploadImageSize(1, 4096), uploadImageTargetSize(1, 5000))
        assertEquals(UploadImageSize(1, 4096), uploadImageTargetSize(1, 20_000))
        assertEquals(UploadImageSize(4096, 100), uploadImageTargetSize(4097, 100))
    }

    @Test
    fun `非法尺寸不参与缩放`() {
        assertNull(uploadImageTargetSize(0, 5000))
        assertNull(uploadImageTargetSize(5000, -1))
    }

    @Test
    fun `只在 JPEG 与 WebP 时保持原格式，文件名扩展名跟随实际编码`() {
        assertEquals(UploadImageFormat.JPEG, uploadImageFormat("image/jpeg"))
        assertEquals(UploadImageFormat.WEBP, uploadImageFormat("image/webp"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/png"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/gif"), "动图首帧转 PNG")
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/heic"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/jpg"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat(null))

        assertEquals("图.jpg", scaledUploadImageName("图.png", UploadImageFormat.JPEG))
        assertEquals("图.webp", scaledUploadImageName("图.png", UploadImageFormat.WEBP))
        assertEquals("截图.png", scaledUploadImageName("截图.png", UploadImageFormat.PNG))
        assertEquals("a.tar.webp", scaledUploadImageName("a.tar.gz", UploadImageFormat.WEBP))
        assertEquals("photo.jpg", scaledUploadImageName("photo", UploadImageFormat.JPEG))
        assertEquals(".png", scaledUploadImageName(".jpg", UploadImageFormat.PNG))
        assertEquals("a.jpg", scaledUploadImageName("a.", UploadImageFormat.JPEG))
    }

    @Test
    fun `降采样先保证解码后长边不小于目标尺寸`() {
        assertEquals(2, uploadImageSampleSize(8000, 6000))
        assertEquals(1, uploadImageSampleSize(4097, 100))
        assertEquals(4, uploadImageSampleSize(12000, 9000))
        assertEquals(16, uploadImageSampleSize(100_000, 1))
    }

    @Test
    fun `解码像素上限可以把采样再降一档`() {
        assertEquals(2, uploadImageSampleSize(5000, 5000))
        assertEquals(4, uploadImageSampleSize(5000, 5000, maxDecodePixels = 6_000_000))
    }
}
