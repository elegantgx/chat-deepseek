package com.elegantgx.deepseek.data.files

import kotlin.math.roundToInt

/**
 * 上传图片的长边上限，与网页端 `resizeUploadImage.ts` 的 `MAX_IMAGE_EDGE` 一致。写死在这里是
 * 产品规则（服务端不知道原图多大），两端必须完全相同，否则同一张图会得到不同副本。
 */
const val MAX_UPLOAD_IMAGE_EDGE = 4096

/**
 * 解码阶段允许的像素上限：目标图最大约 16.8M 像素，留点余量刚好装下「不放大」的解码结果。
 * 代价是极端大图会从略小的解码结果放大回目标尺寸，换来峰值内存不随原图大小增长（4800 万像素
 * 按原尺寸解码要 190MB，真机会 OOM）。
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
 * [quarterTurns] 表示 EXIF 方向是否要互换宽高（长边值不变）。短边最少保留 1px。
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
 * 与 Web 端一样只看 `file.type` 精确值，大小写不归一。
 */
fun uploadImageFormat(mimeType: String?): UploadImageFormat = when (mimeType) {
    "image/jpeg" -> UploadImageFormat.JPEG
    "image/webp" -> UploadImageFormat.WEBP
    else -> UploadImageFormat.PNG
}

/**
 * 重编码后的文件名：扩展名跟着实际编码走。与 Web 端 `name.replace(/\.[^.]*$/, '') + '.' + ext`
 * 的边界一致（没有点就整个名字当主名，`.jpg` 变成 `.png`）。
 */
fun scaledUploadImageName(name: String, format: UploadImageFormat): String {
    val dot = name.lastIndexOf('.')
    val stem = if (dot >= 0) name.substring(0, dot) else name
    return stem + "." + format.extension
}

/**
 * 解码时的降采样倍数（[android.graphics.BitmapFactory.Options.inSampleSize]）：先用
 * [pow2SampleSize] 保证长边不小于目标，再用像素上限兜住内存；倍数必须取 2 的幂。
 */
fun uploadImageSampleSize(
    width: Int,
    height: Int,
    maxEdge: Int = MAX_UPLOAD_IMAGE_EDGE,
    maxDecodePixels: Long = MAX_DECODE_PIXELS,
): Int {
    var sample = pow2SampleSize(width, height, maxEdge)
    while ((width / sample).toLong() * (height / sample).toLong() > maxDecodePixels) {
        sample *= 2
    }
    return sample
}
