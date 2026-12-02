package com.elegantgx.deepseek.ui.screens.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.files.displayImageSampleSize
import com.elegantgx.deepseek.data.model.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 消息里的图片附件：缩略图与全屏查看。
 *
 * 3a-1 只保证「看得见、点得开」：缩略图是原生 Material3 的方块（圆角 96dp），
 * 点开是全屏黑底大图 + 「关闭」；海报式网格、按比例裁切、手势缩放、保存都留 3a-2。
 *
 * 原件读取走 [com.elegantgx.deepseek.data.runtime.ChatRuntime.attachmentBytes]：
 * 本地那份优先，导入的历史附件再问服务端要。解码放在 IO 线程并按目标长边采样
 * （[displayImageSampleSize]），缩略图和大图分别进同一个按字节数封顶的 LruCache。
 */

/** 96dp 缩略图在 3x 屏上约 288px；取 256 让它落在 [256, 512) 的采样档里，够清晰也不费内存。 */
private const val THUMBNAIL_EDGE_PX = 256

/** 大图的目标长边：解码后落在 [1280, 2560)，够满屏显示，又不会把 48MP 原图整张解进内存。 */
private const val VIEWER_EDGE_PX = 1280

/** 大图缩放范围：1x 是完整显示，5x 足够看清截图里的字；再大只是马赛克。 */
private const val MIN_VIEWER_SCALE = 1f
private const val MAX_VIEWER_SCALE = 5f

/** 解码缓存：按位图字节数封顶；键是「附件 id + 目标长边」，缩略图与大图各占一条。 */
private object AttachmentImageCache {

    private const val MAX_BYTES = 24 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, value: Bitmap) {
        cache.put(key, value)
    }
}

/** 一张附件的显示状态；加载中/失败都画占位，不把异常抛到组合阶段。 */
internal sealed interface AttachmentImageState {
    data object Loading : AttachmentImageState
    data object Failed : AttachmentImageState
    data class Ready(val bitmap: ImageBitmap) : AttachmentImageState
}

/**
 * 读原件 → 按目标长边采样解码。网络/解码失败一律归 [AttachmentImageState.Failed]，
 * 界面只贴一句「读取附件失败」；缩略图失败不影响消息其余部分。
 */
/**
 * 解码一张图并按目标长边采样，结果进 LruCache。
 *
 * [cacheKey] 由调用方给：已发送附件用「id@目标长边」，草稿用「draft:id@目标长边」——
 * 草稿的字节只在内存里（还没上传），不能和已发送附件的缓存混用同一个键。
 */
private fun decodeAttachmentBitmap(bytes: ByteArray, targetEdgePx: Int, cacheKey: String): AttachmentImageState {
    AttachmentImageCache.get(cacheKey)?.let { return AttachmentImageState.Ready(it.asImageBitmap()) }

    // 先只读尺寸，再按采样档解码：图片再大，峰值内存也只有一次「目标尺寸级」的位图。
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return AttachmentImageState.Failed
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = displayImageSampleSize(bounds.outWidth, bounds.outHeight, targetEdgePx)
    }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: return AttachmentImageState.Failed
    AttachmentImageCache.put(cacheKey, bitmap)
    return AttachmentImageState.Ready(bitmap.asImageBitmap())
}

private suspend fun loadAttachmentImage(
    attachment: Attachment,
    targetEdgePx: Int,
    loadBytes: suspend (Attachment) -> ByteArray?,
): AttachmentImageState = withContext(Dispatchers.IO) {
    val key = "${attachment.id}@$targetEdgePx"
    AttachmentImageCache.get(key)?.let { return@withContext AttachmentImageState.Ready(it.asImageBitmap()) }

    val bytes = runCatching { loadBytes(attachment) }.getOrNull()
        ?: return@withContext AttachmentImageState.Failed
    decodeAttachmentBitmap(bytes, targetEdgePx, key)
}

/**
 * 待发附件的图片预览：字节就在内存里（用户刚选的），不需要走网络/本地原件那条路；
 * 仍按缩略图目标尺寸采样解码，键里带 `draft:` 前缀。
 */
@Composable
internal fun rememberDraftImage(
    attachmentId: String,
    bytes: ByteArray,
    targetEdgePx: Int = THUMBNAIL_EDGE_PX,
): State<AttachmentImageState> = produceState<AttachmentImageState>(
    initialValue = AttachmentImageState.Loading,
    attachmentId,
    targetEdgePx,
) {
    value = withContext(Dispatchers.IO) {
        decodeAttachmentBitmap(bytes, targetEdgePx, "draft:$attachmentId@$targetEdgePx")
    }
}

@Composable
internal fun rememberAttachmentImage(
    attachment: Attachment,
    targetEdgePx: Int,
    loadBytes: suspend (Attachment) -> ByteArray?,
): State<AttachmentImageState> = produceState<AttachmentImageState>(
    initialValue = AttachmentImageState.Loading,
    attachment.id,
    targetEdgePx,
) {
    value = loadAttachmentImage(attachment, targetEdgePx, loadBytes)
}

/**
 * 一条图片附件的缩略图：加载中转圈、失败贴字、成功后铺满方块（裁切）。
 *
 * 只有加载成功才可点——失败时点开只能看同一句错误，不如不给。
 */
@Composable
internal fun AttachmentThumbnail(
    attachment: Attachment,
    loadBytes: suspend (Attachment) -> ByteArray?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by rememberAttachmentImage(attachment, THUMBNAIL_EDGE_PX, loadBytes)
    Box(
        modifier = modifier
            .size(96.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = state is AttachmentImageState.Ready, onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        when (val current = state) {
            AttachmentImageState.Loading ->
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
            AttachmentImageState.Failed -> Text(
                text = stringResource(R.string.android_attachment_read_failed),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            is AttachmentImageState.Ready -> Image(
                bitmap = current.bitmap,
                contentDescription = attachment.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * 全屏大图（37 上盖一层）：黑底、等比完整显示、右上角「关闭」。
 *
 * 没有手势缩放、左右翻页与保存——这些属于 3a-2；3a-1 只要求「能看大图、能关掉」。
 * 系统返回键由 Dialog 的 `onDismissRequest` 收尾。
 */
@Composable
internal fun AttachmentImageViewer(
    attachment: Attachment,
    loadBytes: suspend (Attachment) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val state by rememberAttachmentImage(attachment, VIEWER_EDGE_PX, loadBytes)
            // 缩放/平移只活在这一次大图里：换一张图或关掉重开都回到 1x 居中。
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            var viewport by remember { mutableStateOf(Size.Zero) }
            val transformState = rememberTransformableState { zoomChange, panChange, _ ->
                val next = (scale * zoomChange).coerceIn(MIN_VIEWER_SCALE, MAX_VIEWER_SCALE)
                scale = next
                // 回到 1x 时把平移一并复位；放大后按边界钳制，图不能被拖出屏幕。
                offset = if (next <= 1f) {
                    Offset.Zero
                } else {
                    clampViewerOffset(offset, panChange, next, viewport)
                }
            }
            when (val current = state) {
                AttachmentImageState.Loading -> CircularProgressIndicator(color = Color.White)
                AttachmentImageState.Failed -> Text(
                    text = stringResource(R.string.android_attachment_read_failed),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                is AttachmentImageState.Ready -> Image(
                    bitmap = current.bitmap,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .onSizeChanged { viewport = it.toSize() }
                        // 双指缩放 + 放大后拖动；双击回到 1x（3a-1 只做这两种）。
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    scale = 1f
                                    offset = Offset.Zero
                                },
                            )
                        }
                        .transformable(transformState)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 24.dp, end = 8.dp),
            ) {
                Text(text = stringResource(R.string.close), color = Color.White)
            }
        }
    }
}
