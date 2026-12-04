package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.state.DraftAttachment
import com.elegantgx.deepseek.data.state.DraftUpload
import com.elegantgx.deepseek.ui.components.DsIcon
import com.elegantgx.deepseek.ui.components.DsSpinner
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlin.math.roundToLong

/**
 * 聊天附件：已发送消息里的附件行，与输入卡里的待发附件。
 *
 * 形态以 `docs/android/mockups/` 为准（`chat-main-files` / `chat-main-images-*`）：
 * - 已发送的图片与文件卡**全部排在气泡上方的一行**里，所有卡等高、不换行，整行贴右；
 *   图片 60×54 可点开大图，文件卡 150×54 与输入卡同款卡形（图标块 + 文件名/大小两行）但不带 ×、不可点。
 * - 待发附件在输入框内部、文字上方，同一套卡形小一号：图片 72×64、文件卡 178×64，
 *   每条右上角灰色实心圆 ×（取消上传/移除）；上传中半透明遮罩 + 转圈，失败红边 + 红状态小字。
 */

/** 已发送附件的卡形（图片与文件卡共用圆角/描边/间距）。 */
private val SentCardShape = DsShapes.attachSent

/** 待发图片缩略图的卡形。 */
private val DraftImageShape = DsShapes.attachImage

/** 待发文件卡的卡形（比消息里更圆，按参考稿的卡片形制）。 */
private val DraftFileShape = DsShapes.attachFile

/** 已发送图片缩略图解码的目标长边：60×54 在 3x 屏约 180px，取 192 落在 [192,384) 的采样档。 */
private const val SENT_THUMBNAIL_EDGE_PX = 192

/**
 * 用户消息里的附件：图片与文件卡按消息里的原顺序排在**气泡上方**的一行。
 *
 * 不换行（与稿件一致）；附件多到超宽时裁切而不是挤到下一行——发送时的上限由状态层管，
 * 正常对话里很少触到。整行贴右，和气泡的右边缘对齐。
 */
@Composable
internal fun UserAttachmentRow(
    files: List<Attachment>,
    loadBytes: suspend (Attachment) -> ByteArray?,
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (files.isEmpty()) {
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.Bottom,
    ) {
        files.forEach { file ->
            if (file.isImage) {
                SentImageCard(
                    attachment = file,
                    loadBytes = loadBytes,
                    onOpen = { onOpenImage(file) },
                )
            } else {
                SentFileCard(file = file)
            }
        }
    }
}

/** 已发送图片：60×54 缩略图，解码完成前用图片图标占位；点了开全屏大图。 */
@Composable
private fun SentImageCard(
    attachment: Attachment,
    loadBytes: suspend (Attachment) -> ByteArray?,
    onOpen: () -> Unit,
) {
    val state by rememberAttachmentImage(attachment, SENT_THUMBNAIL_EDGE_PX, loadBytes)
    val ready = state is AttachmentImageState.Ready
    Box(
        modifier = Modifier
            .size(width = DsDimens.sentImageW, height = DsDimens.sentImageH)
            .clip(SentCardShape)
            .background(dsColors.fill3)
            .border(1.dp, dsColors.border, SentCardShape)
            .clickable(enabled = ready, onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        when (val current = state) {
            AttachmentImageState.Loading, AttachmentImageState.Failed -> DsIcon(
                icon = R.drawable.ds_image,
                contentDescription = null,
                tint = dsColors.text3,
                size = 22.dp,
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

/** 已发送文件卡：与待发卡同款（图标块 + 文件名/大小），150×54，不可点击、没有 ×。 */
@Composable
private fun SentFileCard(file: Attachment) {
    Box(
        modifier = Modifier
            .size(width = DsDimens.sentFileW, height = DsDimens.sentFileH)
            .clip(SentCardShape)
            .background(dsColors.bg)
            .border(1.dp, dsColors.border, SentCardShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FileIconBlock(size = DsDimens.sentIconBlock, corner = 10.dp, iconSize = 20.dp)
            Column(modifier = Modifier.weight(1f)) {
                DsText(
                    text = file.name,
                    style = DsType.micro,
                    color = dsColors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                DsText(
                    text = formatFileSize(file.size),
                    style = DsType.micro.copy(fontSize = 10.sp, lineHeight = 14.sp),
                    color = dsColors.text3,
                )
            }
        }
    }
}

/**
 * 输入卡里的待发附件：在输入框边框内部、文字上方。
 *
 * 形态与已发送附件同款但小一号（图片 72×64、文件卡 178×64），每条右上角带 × 取消。
 * 上传中/失败状态照 `DraftUpload`：上传中盖半透明遮罩 + 转圈；失败红边 + 红状态小字，
 * 可重试的点状态行重试（与 × 分开，不会想删却触发重传）。
 */
@Composable
internal fun DraftAttachmentPreviews(
    attachments: List<DraftAttachment>,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) {
        return
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        attachments.forEach { attachment ->
            if (attachment.file.isImage) {
                DraftImagePreview(attachment = attachment, onRetry = onRetry, onRemove = onRemove)
            } else {
                DraftFilePreview(attachment = attachment, onRetry = onRetry, onRemove = onRemove)
            }
        }
    }
}

/** 待发图片：72×64 缩略图 + 上传态遮罩 + 右上角 ×。 */
@Composable
private fun DraftImagePreview(
    attachment: DraftAttachment,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val state by rememberDraftImage(attachment.id, attachment.file.bytes)
    Box(modifier = Modifier.size(width = DsDimens.draftImageW, height = DsDimens.draftImageH)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(DraftImageShape)
                .background(dsColors.fill3)
                .border(1.dp, dsColors.border, DraftImageShape),
            contentAlignment = Alignment.Center,
        ) {
            when (val current = state) {
                AttachmentImageState.Loading, AttachmentImageState.Failed -> DsIcon(
                    icon = R.drawable.ds_image,
                    contentDescription = null,
                    tint = dsColors.text3,
                    size = 22.dp,
                )
                is AttachmentImageState.Ready -> Image(
                    bitmap = current.bitmap,
                    contentDescription = attachment.file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        when (val upload = attachment.upload) {
            DraftUpload.Uploading -> UploadScrim(shape = DraftImageShape) {
                DsSpinner(size = 14.dp)
            }
            is DraftUpload.Failed -> UploadScrim(
                shape = DraftImageShape,
                onClick = if (upload.retryable) {
                    { onRetry(attachment.id) }
                } else {
                    null
                },
            ) {
                DsText(
                    text = if (upload.retryable) {
                        stringResource(R.string.retry)
                    } else {
                        stringResource(R.string.upload_file_status_failed)
                    },
                    style = DsType.micro,
                    color = Color.White,
                )
            }
            is DraftUpload.Done -> Unit
        }
        RemoveBadge(
            onClick = { onRemove(attachment.id) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
        )
    }
}

/** 待发文件：178×64 卡片（图标块 + 文件名/状态两行）+ 右上角 ×。 */
@Composable
private fun DraftFilePreview(
    attachment: DraftAttachment,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val failed = attachment.upload as? DraftUpload.Failed
    Box {
        Box(
            modifier = Modifier
                .width(DsDimens.draftFileW)
                .height(DsDimens.draftFileH)
                .clip(DraftFileShape)
                .background(dsColors.bg)
                .border(
                    1.dp,
                    if (failed != null) dsColors.danger else dsColors.border,
                    DraftFileShape,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(PaddingValues(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FileIconBlock(size = DsDimens.draftIconBlock, corner = 12.dp, iconSize = 22.dp)
                // 右侧给 × 留出空间（× 压在卡片右上角内侧）。
                Column(modifier = Modifier.weight(1f).padding(end = 14.dp)) {
                    DsText(
                        text = attachment.file.name,
                        style = DsType.caption,
                        color = dsColors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DraftFileState(
                        attachment = attachment,
                        onRetry = onRetry,
                    )
                }
            }
        }
        RemoveBadge(
            onClick = { onRemove(attachment.id) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(4.dp),
        )
    }
}

/** 待发文件的状态行：上传中文案 / 就绪给大小 / 失败红字（可重试的整行可点）。 */
@Composable
private fun DraftFileState(
    attachment: DraftAttachment,
    onRetry: (String) -> Unit,
) {
    when (val upload = attachment.upload) {
        DraftUpload.Uploading -> DsText(
            text = stringResource(R.string.android_uploading),
            style = DsType.micro,
            color = dsColors.text3,
        )
        is DraftUpload.Done -> DsText(
            text = formatFileSize(attachment.file.size),
            style = DsType.micro,
            color = dsColors.text3,
        )
        is DraftUpload.Failed -> DsText(
            text = if (upload.retryable) {
                // 「上传失败 · 重试」按参考稿合成一行；不可重试就不给假按钮。
                stringResource(R.string.upload_file_status_failed) + " · " +
                    stringResource(R.string.retry)
            } else {
                stringResource(R.string.upload_file_status_failed)
            },
            style = DsType.micro,
            color = dsColors.danger,
            modifier = if (upload.retryable) {
                Modifier.clickable { onRetry(attachment.id) }
            } else {
                Modifier
            },
        )
    }
}

/** 附件卡左侧的图标块：浅灰圆角方块 + 描边图标，消息与输入卡共用（只是尺寸不同）。 */
@Composable
private fun FileIconBlock(size: Dp, corner: Dp, iconSize: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(dsColors.fill3),
        contentAlignment = Alignment.Center,
    ) {
        DsIcon(
            icon = R.drawable.ds_file,
            contentDescription = null,
            tint = dsColors.text3,
            size = iconSize,
        )
    }
}

/** 图片上的上传态覆盖层：半透明底 + 居中内容；给了 [onClick] 才可点（重试用）。 */
@Composable
private fun UploadScrim(
    shape: RoundedCornerShape,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.4f))
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** 卡片右上角的移除键：灰色实心圆 + 白色 ×（见稿件 `.attach-remove`）。 */
@Composable
private fun RemoveBadge(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(DsDimens.removeBadge)
            .clip(CircleShape)
            .background(dsColors.text3)
            .clickable(
                onClickLabel = stringResource(R.string.android_remove),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        DsIcon(
            icon = R.drawable.ds_close,
            contentDescription = null,
            tint = Color.White,
            size = 11.dp,
        )
    }
}

/**
 * 附件大小的展示文案：B / KB / MB，KB 与 MB 保留一位小数并去掉尾随的 `.0`。
 *
 * 纯函数，不碰 Compose，所以能在 JVM 单测里覆盖（见 `AttachmentFormatTest`）。
 * 用整数算「十分之一」而不是 `String.format`：格式化结果会随系统 Locale 变小数点，
 * 这里要的是与语言无关的稳定文案。
 */
internal fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) {
        return "0 B"
    }
    if (bytes < 1024L) {
        return "$bytes B"
    }
    if (bytes < 1024L * 1024L) {
        return oneDecimal(bytes / 1024.0) + " KB"
    }
    return oneDecimal(bytes / (1024.0 * 1024.0)) + " MB"
}

/** 保留一位小数并去掉 `.0`：820.0 → "820"，1.8 → "1.8"，1.5 → "1.5"。 */
private fun oneDecimal(value: Double): String {
    val tenths = (value * 10).roundToLong()
    val whole = tenths / 10
    val fraction = tenths % 10
    return if (fraction == 0L) "$whole" else "$whole.$fraction"
}
