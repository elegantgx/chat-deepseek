package com.elegantgx.deepseek.data.files

/**
 * 显示图片时的解码采样倍数（`BitmapFactory.Options.inSampleSize`）：让解码后的长边落在
 * `[targetEdge, 2 * targetEdge)`——缩略图不把整张 4096 图解进内存，大图查看也不超过屏幕太多，
 * 又不能采样到比目标还小再放大。只返回 2 的幂（`inSampleSize` 的契约）。
 */
fun displayImageSampleSize(width: Int, height: Int, targetEdge: Int): Int {
    if (width <= 0 || height <= 0 || targetEdge <= 0) {
        return 1
    }
    return pow2SampleSize(width, height, targetEdge)
}

/**
 * 让解码后长边落在 `[targetEdge, 2 * targetEdge)` 的 2 的幂倍数。
 * 上传预处理（[uploadImageSampleSize]）与显示共用这一段，像素上限之类的额外兜底留在各自函数里。
 */
internal fun pow2SampleSize(width: Int, height: Int, targetEdge: Int): Int {
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= targetEdge) {
        sample *= 2
    }
    return sample
}
