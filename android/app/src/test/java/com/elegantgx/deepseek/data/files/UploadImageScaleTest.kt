package com.elegantgx.deepseek.data.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 上传前缩放的纯逻辑，对应 `src/utils/resizeUploadImage.ts`：
 * 长边上限 4096、超限才缩、等比、短边至少 1px、JPEG/WebP 保格式、其余 PNG、扩展名随编码。
 *
 * 这里不碰 Bitmap/EXIF（JVM 上 android.graphics 只是 stub）：几何、格式与文件名映射
 * 全是纯函数，真机上的解码/旋转/编码行为只能装机验收。
 */
class UploadImageScaleTest {

    @Test
    fun `长边不超过上限时返回 null 表示原样上传`() {
        assertNull(uploadImageTargetSize(4096, 3072), "正好 4096 不缩")
        assertNull(uploadImageTargetSize(1024, 768))
        assertNull(uploadImageTargetSize(1, 1))
        assertNull(uploadImageTargetSize(4096, 1))
    }

    @Test
    fun `超限横图按比例缩到长边上限`() {
        assertEquals(UploadImageSize(4096, 3072), uploadImageTargetSize(8000, 6000))
        // 长宽比 2:1，短边跟着折半。
        assertEquals(UploadImageSize(4096, 2048), uploadImageTargetSize(8192, 4096))
    }

    @Test
    fun `超限竖图按比例缩到长边上限`() {
        assertEquals(UploadImageSize(3072, 4096), uploadImageTargetSize(6000, 8000))
    }

    @Test
    fun `EXIF 旋转 90 度后按摆正方向算目标尺寸`() {
        // 原图 6000×8000 横着存、方向标记要转 90°，摆正后是 8000×6000，目标 (4096, 3072)。
        assertEquals(
            UploadImageSize(4096, 3072),
            uploadImageTargetSize(6000, 8000, quarterTurns = 1),
        )
    }

    @Test
    fun `极细长图的短边至少保留 1px`() {
        // 1×5000 按比例算短边是 0.8192，round 之后是 1；不能变成 0 宽的图片。
        assertEquals(UploadImageSize(1, 4096), uploadImageTargetSize(1, 5000))
        // 更极端：0.2048 round 成 0，仍然要兜到 1。
        assertEquals(UploadImageSize(1, 4096), uploadImageTargetSize(1, 20_000))
        // 4097×100 只缩 1px，短边原样保留。
        assertEquals(UploadImageSize(4096, 100), uploadImageTargetSize(4097, 100))
    }

    @Test
    fun `非法尺寸不参与缩放`() {
        // 解不出来时由 Android 实现抛 IOException；纯函数这里只负责不产出 0/负尺寸。
        assertNull(uploadImageTargetSize(0, 5000))
        assertNull(uploadImageTargetSize(5000, -1))
    }

    @Test
    fun `只在 JPEG 与 WebP 时保持原格式`() {
        assertEquals(UploadImageFormat.JPEG, uploadImageFormat("image/jpeg"))
        assertEquals(UploadImageFormat.WEBP, uploadImageFormat("image/webp"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/png"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/gif"), "动图首帧转 PNG")
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/heic"))
        // 与 Web 端一致：只看精确的 MIME，非标准写法不猜。
        assertEquals(UploadImageFormat.PNG, uploadImageFormat("image/jpg"))
        assertEquals(UploadImageFormat.PNG, uploadImageFormat(null))
    }

    @Test
    fun `文件名扩展名跟随实际编码`() {
        assertEquals("图.jpg", scaledUploadImageName("图.png", UploadImageFormat.JPEG))
        assertEquals("图.webp", scaledUploadImageName("图.png", UploadImageFormat.WEBP))
        assertEquals("截图.png", scaledUploadImageName("截图.png", UploadImageFormat.PNG))
        // 多段扩展名只换最后一段（Web 的正则只匹配最后一个点之后）。
        assertEquals("a.tar.webp", scaledUploadImageName("a.tar.gz", UploadImageFormat.WEBP))
        // 没有扩展名就直接补上。
        assertEquals("photo.jpg", scaledUploadImageName("photo", UploadImageFormat.JPEG))
        // `\.[^.]*$` 对「只有扩展名」的文件名会整段换掉，这里保持同一行为。
        assertEquals(".png", scaledUploadImageName(".jpg", UploadImageFormat.PNG))
        assertEquals("a.jpg", scaledUploadImageName("a.", UploadImageFormat.JPEG))
    }

    @Test
    fun `降采样先保证解码后长边不小于目标尺寸`() {
        // 8000×6000 若按 2 采样得 4000 < 4096，会变成「先缩小再放大」，所以 2 的幂里先选 1；
        // 但 48M 像素超过解码上限，于是再降一档到 2（4000×3000 仍在 17M 之内）。
        assertEquals(2, uploadImageSampleSize(8000, 6000))
        // 只超 1px：不需要采样。
        assertEquals(1, uploadImageSampleSize(4097, 100))
        // 12000×9000：第一轮取到 2（6000 < 8192），像素 27M 超限，再降一档到 4。
        assertEquals(4, uploadImageSampleSize(12000, 9000))
        // 长条图按长边取倍数，短边为 1 时像素数很小，不该被像素上限二次降采样。
        assertEquals(16, uploadImageSampleSize(100_000, 1))
    }

    @Test
    fun `解码像素上限可以把采样再降一档`() {
        // 5000×5000 = 25M，超过默认 17M；降到 2 后 2500×2500=6.25M。
        assertEquals(2, uploadImageSampleSize(5000, 5000))
        // 上限由调用方缩小时，同一张图会采得更狠（5000/2=2500，2500²=6.25M 仍超 6M）。
        assertEquals(4, uploadImageSampleSize(5000, 5000, maxDecodePixels = 6_000_000))
    }
}
