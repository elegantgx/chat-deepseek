package com.elegantgx.deepseek.data.files

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 显示图片的解码采样倍数：缩略图和大图都靠它把位图控制在目标尺寸附近。
 *
 * 判据是「解码后长边落在 [target, 2*target)」并且只给 2 的幂。
 */
class ImageDecodeScaleTest {

    @Test
    fun `超大图按目标长边采样`() {
        // 8000 长边、目标 1280：/2=4000、/4=2000 都还够，/8=1000 就低于目标了 → 4。
        assertEquals(4, displayImageSampleSize(8000, 6000, 1280))
        // 4096：/2=2048 够，/4=1024 不够 → 2。
        assertEquals(2, displayImageSampleSize(4096, 3072, 1280))
    }

    @Test
    fun `本来就不大的图不采样`() {
        assertEquals(1, displayImageSampleSize(1080, 1920, 1280))
        assertEquals(1, displayImageSampleSize(96, 96, 256))
        // 恰好等于目标时也不再降采样：/2 会小于目标，放大更糊。
        assertEquals(1, displayImageSampleSize(256, 256, 256))
    }

    @Test
    fun `尺寸非法时退回 1`() {
        assertEquals(1, displayImageSampleSize(0, 100, 256))
        assertEquals(1, displayImageSampleSize(100, -1, 256))
        assertEquals(1, displayImageSampleSize(100, 100, 0))
    }

    @Test
    fun `竖拍照片按长边采样，不是按宽`() {
        // 3000×4000 的长边是 4000；目标 1280 → /2=2000 够、/4=1000 不够。
        assertEquals(2, displayImageSampleSize(3000, 4000, 1280))
    }
}
