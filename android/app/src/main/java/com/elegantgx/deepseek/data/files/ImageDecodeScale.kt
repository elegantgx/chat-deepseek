package com.elegantgx.deepseek.data.files

/**
 * 显示图片时的解码采样倍数（`BitmapFactory.Options.inSampleSize`）。
 *
 * 目标是让解码后的长边落在 `[targetEdge, 2 * targetEdge)`：
 * - 缩略图（96dp）不能把整张 4096 图解进内存；
 * - 大图查看也不需要比屏幕大得多的位图；
 * - 又不能采样到比目标还小再放大，那样显示会糊。
 *
 * 只返回 2 的幂——`inSampleSize` 的契约就是 2 的幂，非 2 的幂会被向下取整。
 * 纯函数，JVM 单测覆盖（见 `ImageDecodeScaleTest`）。
 */
fun displayImageSampleSize(width: Int, height: Int, targetEdge: Int): Int {
    if (width <= 0 || height <= 0 || targetEdge <= 0) {
        return 1
    }
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= targetEdge) {
        sample *= 2
    }
    return sample
}
