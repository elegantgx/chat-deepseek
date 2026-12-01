package com.elegantgx.deepseek.data.files

import kotlin.math.roundToInt

/**
 * 上传图片的长边上限，与网页端 `src/utils/resizeUploadImage.ts` 的 `MAX_IMAGE_EDGE` 一致。
 *
 * 写死在这里而不是从服务端读：这是「上传前处理」的产品规则（服务端并不知道原图多大），
 * 两端必须完全相同，否则同一张图在 Web 与 App 里会得到不同的副本。
 */
const val MAX_UPLOAD_IMAGE_EDGE = 4096

/**
 * 解码阶段允许的像素上限。
 *
 * 目标图最大约 4096×4096≈16.8M 像素，这里留一点余量刚好能装下「不放大」的解码结果；
 * 超过就再降一档采样。代价是极端大图会从略小的解码结果放大回目标尺寸，换来的是
 * 峰值内存不随原图大小增长——4800 万像素的照片若按原尺寸解码要 190MB，真机会直接 OOM。
 */
private const val MAX_DECODE_PIXELS = 17_000_000L

/** 缩放后的像素尺寸；来自 [uploadImageTargetSize]。 */
data class UploadImageSize(val width: Int, val height: Int)

/**
 * 缩放后的编码格式。与网页端一样只保留 JPEG / WebP，其余一律 PNG：
 * 浏览器 canvas 只能确定地编出这两种有损格式，PNG 是无损兜底，不会把截图/动图首帧压糊。
 */
enum class UploadImageFormat(val mimeType: String, val extension: String) {
    JPEG("image/jpeg", "jpg"),
    WEBP("image/webp", "webp"),
    PNG("image/png", "png"),
}

/**
 * 按长边上限算目标尺寸；不超限（或尺寸非法）返回 null，表示原样上传。
 *
 * [quarterTurns] 是 EXIF 方向的「宽高是否需要互换」：竖拍照片原图是横着存的，
 * 摆正后长边还是同一个值（4096 不变），但宽高要对调。
 * 短边最少保留 1px——极细长图按比例乘下来可能舍入到 0，0 宽的图片没法编码。
 */
fun uploadImageTargetSize(
    width: Int,
    height: Int,
    quarterTurns: Int = 0,
    maxEdge: Int = MAX_UPLOAD_IMAGE_EDGE,
): UploadImageSize? {
    if (width <= 0 || height <= 0 || maxEdge <= 0) {
        return null
    }
    val longest = maxOf(width, height)
    if (longest <= maxEdge) {
        return null
    }
    // 宽高同乘「上限 ÷ 原长边」，横图竖图都会缩到同一个长边上限。
    val scale = maxEdge.toDouble() / longest
    val uprightWidth = if (quarterTurns % 2 == 0) width else height
    val uprightHeight = if (quarterTurns % 2 == 0) height else width
    return UploadImageSize(
        width = maxOf(1, (uprightWidth * scale).roundToInt()),
        height = maxOf(1, (uprightHeight * scale).roundToInt()),
    )
}

/**
 * 源 MIME 决定的输出编码：JPEG / WebP 保持原格式，其余（PNG、GIF、HEIC…）用 PNG。
 *
 * 与 Web 端判断完全相同——只看 `file.type` 的精确值，大小写不归一（手机相册给的 MIME
 * 本来就是小写，多一层归一反而会让两端行为不一致）。
 */
fun uploadImageFormat(mimeType: String?): UploadImageFormat = when (mimeType) {
    "image/jpeg" -> UploadImageFormat.JPEG
    "image/webp" -> UploadImageFormat.WEBP
    else -> UploadImageFormat.PNG
}

/**
 * 重编码后的文件名：扩展名跟着实际编码走，去掉原来最后一段扩展名。
 *
 * 与 Web 端 `name.replace(/\.[^.]*$/, '') + '.' + extension` 的边界一致：
 * 没有点时整个名字当主名；`.jpg` 这种「只有扩展名」的会变成 `.png`。
 */
fun scaledUploadImageName(name: String, format: UploadImageFormat): String {
    val dot = name.lastIndexOf('.')
    val stem = if (dot >= 0) name.substring(0, dot) else name
    return stem + "." + format.extension
}

/**
 * 解码时的降采样倍数（[android.graphics.BitmapFactory.Options.inSampleSize]）。
 *
 * 两步：先保证解码后的长边不小于目标长边（不因为采样把图缩得比目标还小，那会让
 * 后一步变成放大）；再用像素上限兜住内存。倍数取 2 的幂，这是 BitmapFactory 的契约
 * （非 2 的幂会被它向下取整）。
 */
fun uploadImageSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int = MAX_UPLOAD_IMAGE_EDGE,
    maxDecodePixels: Long = MAX_DECODE_PIXELS,
): Int {
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= maxEdge) {
        sample *= 2
    }
    while ((width / sample).toLong() * (height / sample).toLong() > maxDecodePixels) {
        sample *= 2
    }
    return sample
}
