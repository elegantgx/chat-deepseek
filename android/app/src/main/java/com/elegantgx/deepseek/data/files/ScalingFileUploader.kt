package com.elegantgx.deepseek.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * 上传前的图片处理。真机实现是 [AndroidUploadImageScaler]，单测里换成 fake。
 *
 * 契约：长边不超限时**原样返回**（字节、文件名、MIME 都不动）；超限才重新编码。
 * 处理不了时抛异常，绝不能内部吞掉后回退成「上传原图」——那会让超限图混过去。
 */
interface UploadImageScaler {

    suspend fun scale(request: UploadRequest): UploadRequest
}

/**
 * 上传前按长边上限缩放的装饰器，对应网页端 multipart 之前那一步的 `resizeUploadImage`。
 *
 * 包在 [FileUploader] 这一层：草稿上传、失效补传、历史导入三条路径共用同一个 uploader，
 * 挂这里才不会漏。非图片不付解码成本；缩放失败让整次上传失败（异常原样抛），不退回上传原图——
 * 否则消息里的 `imageSizeChecked = true` 就成了谎话。
 *
 * [imageGate] 把**像素处理**串行化（网络上传仍可并发）：一张 4096 级图解码/缩放期间会同时持有
 * 源图与目标图两张 ARGB 位图，三张 48MP 照片一起进来峰值内存会以百计 MB 地堆。
 */
class ScalingFileUploader(
    private val delegate: FileUploader,
    private val scaler: UploadImageScaler = AndroidUploadImageScaler(),
    private val imageGate: Semaphore = Semaphore(1),
) : FileUploader {

    override suspend fun upload(request: UploadRequest): String {
        if (!request.isImage) {
            return delegate.upload(request)
        }
        // 只包住 scaling；上传在放行之后，多个已缩放的附件仍可并发走网络。
        val scaled = imageGate.withPermit { scaler.scale(request) }
        return delegate.upload(scaled)
    }
}

/**
 * 真机实现：读 bounds → 按需降采样解码 → 应用 EXIF 方向 → 等比缩到目标尺寸 → 按格式重编码。
 *
 * 用 BitmapFactory 而不是 ImageDecoder（API 28+）：minSdk 26 还得给 26/27 留实现，
 * `inJustDecodeBounds` + `inSampleSize` 正好是「先读尺寸、不把超大图整张解进内存」的标准做法。
 * 方向用 `android.media.ExifInterface`：主要认 JPEG，PNG/WebP 读不到时按「不旋转」处理。
 */
class AndroidUploadImageScaler : UploadImageScaler {

    // 解码/编码是阻塞的 CPU+IO 活：这里自己切到 IO，不依赖调用方（ChatStore 的上传协程）
    // 刚好跑在什么线程上——界面线程上解一张大图会直接卡帧。
    override suspend fun scale(request: UploadRequest): UploadRequest = withContext(Dispatchers.IO) {
        try {
            scaleOrThrow(request)
        } catch (e: CancellationException) {
            // 用户取消/页面销毁不是「图片有问题」，不要包成 IOException 改变上层归类。
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            // 解码/编码的 OOM 与厂商实现异常都收成 IOException：上传层只认「这次传不了」，
            // 不能让半张图或坏状态进消息。
            throw IOException("图片缩放失败：${request.name}", e)
        }
    }

    private fun scaleOrThrow(request: UploadRequest): UploadRequest {
        val bytes = request.bytes
        // 第一步只读尺寸，不解码像素；超大图在这一步几乎不占内存。
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            // 解出来的尺寸是 0/负数说明字节不是可解码的图片。没法判断长边，
            // 又不能当原图传（可能超限），只能让这次上传失败。
            throw IOException("无法读取图片尺寸：${request.name}")
        }
        val orientation = readOrientation(bytes)
        // 90°/270° 家族摆正后宽高互换；长边数值不变，但目标宽高要对调。
        val quarterTurns = if (orientationRotatesQuarter(orientation)) 1 else 0
        val target = uploadImageTargetSize(width, height, quarterTurns) ?: return request
        val format = uploadImageFormat(request.mimeType)
        val options = BitmapFactory.Options().apply {
            inSampleSize = uploadImageSampleSize(width, height)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("无法解码图片：${request.name}")
        val encoded = ByteArrayOutputStream()
        try {
            val output = orientAndScale(decoded, orientation, target)
            try {
                // 质量 1.0 对应各编码器的最高质量；PNG 忽略这个参数，与 Web 端
                // `canvas.toBlob(type, 1)` 的语义一致（JPEG/WebP 都用 100）。
                if (!output.compress(format.compressFormat(), 100, encoded)) {
                    throw IOException("无法编码缩放后的图片：${request.name}")
                }
            } finally {
                // 矩阵变换可能返回新图，也可能（理论上）原样返回，避免重复 recycle。
                if (output !== decoded) {
                    output.recycle()
                }
            }
        } finally {
            decoded.recycle()
        }
        return UploadRequest(
            id = request.id,
            // 扩展名按实际编码改：文件被重编码后，原名后缀可能就是错的（如 GIF → PNG）。
            name = scaledUploadImageName(request.name, format),
            isImage = true,
            mimeType = format.mimeType,
            purpose = request.purpose,
            bytes = encoded.toByteArray(),
        )
    }

    /**
     * 把 EXIF 方向与缩放合成一次矩阵变换，只额外分配一张目标位图：先旋转/镜像，再按「摆正后」
     * 的尺寸等比缩；`createBitmap` 会按变换后的包围盒自动平移，镜像的负坐标不用手动补偏移。
     */
    private fun orientAndScale(
        source: Bitmap,
        orientation: Int,
        target: UploadImageSize,
    ): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> Unit
        }
        val swapped = orientationRotatesQuarter(orientation)
        val uprightWidth = if (swapped) source.height else source.width
        val uprightHeight = if (swapped) source.width else source.height
        matrix.postScale(
            target.width.toFloat() / uprightWidth,
            target.height.toFloat() / uprightHeight,
        )
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun readOrientation(bytes: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    } catch (_: Throwable) {
        // 没有 EXIF / 格式不支持 / 数据损坏都按「不旋转」：信息缺失不该变成上传失败。
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun orientationRotatesQuarter(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270

    private fun UploadImageFormat.compressFormat(): Bitmap.CompressFormat = when (this) {
        UploadImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
        UploadImageFormat.PNG -> Bitmap.CompressFormat.PNG
        // WEBP_LOSSY 是 API 30 才有的新枚举；26–29 继续用已废弃但可用的 WEBP（有损质量 100）。
        UploadImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
    }
}
