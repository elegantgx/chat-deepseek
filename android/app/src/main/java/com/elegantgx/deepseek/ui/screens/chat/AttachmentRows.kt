package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.state.DraftAttachment
import com.elegantgx.deepseek.data.state.DraftUpload
import kotlin.math.roundToLong

/**
 * 聊天附件：用户消息里的已发送附件，与输入卡里的待发附件。
 *
 * 这里只做 3a-1 的「能用」：每条附件一行纯文字。缩略图、卡片底、圆角、图标和
 * 品牌色都属于 3a-2 的视觉，等 `docs/android/mockups/` 那套稿子落地时再画；
 * 3a-1 阶段先把**信息列全**，让人能看出传了什么、传没传上去。
 * 先画卡片的话，功能一旦改（比如换缩略图尺寸）视觉要跟着返工，两件事会缠在一起。
 * 组件只用 Material3 原生：尺寸与间距也不写死，交给默认排版。
 */

/**
 * 一条用户消息的附件分成两组：图片画缩略图（排在气泡上方），其余画文件卡片（排在气泡下方）。
 *
 * 顺序保持消息里的原顺序。纯函数，JVM 单测覆盖（见 `AttachmentFormatTest`）。
 */
internal fun splitAttachmentFiles(files: List<Attachment>): Pair<List<Attachment>, List<Attachment>> =
    files.filter { it.isImage } to files.filterNot { it.isImage }

/**
 * 用户消息里的图片：缩略图排在气泡上方（官方 App 的形态是图在前、文字气泡在后）。
 *
 * 点一张开全屏大图；缩略图是 96dp 原生方块，比例/间距/圆角细节留 3a-2 按稿子再做。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UserImageAttachments(
    files: List<Attachment>,
    loadBytes: suspend (Attachment) -> ByteArray?,
    onOpenImage: (Attachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (files.isEmpty()) {
        return
    }
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        files.forEach { file ->
            AttachmentThumbnail(
                attachment = file,
                loadBytes = loadBytes,
                onOpen = { onOpenImage(file) },
            )
        }
    }
}

/**
 * 用户消息里的非图片附件：文件卡片（名字 + 大小），**不可点击**。
 *
 * 服务端没有「预览/下载到本地」这个动作，点开只能是假交互；等真有动作（比如用系统查看器
 * 打开下载的原件）再接点击，现在只保证信息不丢。
 */
@Composable
internal fun UserFileAttachments(files: List<Attachment>, modifier: Modifier = Modifier) {
    if (files.isEmpty()) {
        return
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        files.forEach { file ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 240.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatFileSize(file.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 输入卡上方的待发附件：形态与已发送消息里的附件一致（图片缩略图、文件卡片），
 * 每一条右上角多一个「×」取消上传/移除。
 *
 * 状态照 `DraftUpload` 的三态：
 * - 上传中：图片盖半透明底 + 进度圈，文件卡里写「上传中…」；这时草稿不能发送；
 * - 已就绪：不再额外提示（能发就说明传完了）；
 * - 失败：可重试的给「重试」入口（图片点覆盖层、文件卡里的小按钮），不可重试只写失败文案。
 * 「×」与「重试」分开：想删掉一个失败文件时不能顺手又触发一次上传。
 */
@OptIn(ExperimentalLayoutApi::class)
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
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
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

/** 待发图片：缩略图 + 上传态覆盖 + 右上角 ×。 */
@Composable
private fun DraftImagePreview(
    attachment: DraftAttachment,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val state by rememberDraftImage(attachment.id, attachment.file.bytes)
    Box(modifier = Modifier.size(96.dp)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            when (val current = state) {
                AttachmentImageState.Loading -> CircularProgressIndicator(modifier = Modifier.size(18.dp))
                AttachmentImageState.Failed -> Text(
                    text = stringResource(R.string.android_attachment_read_failed),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                is AttachmentImageState.Ready -> Image(
                    bitmap = current.bitmap,
                    contentDescription = attachment.file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        // 上传态盖一层：上传中转圈；失败时点覆盖层重试（只有可重试才给点击）。
        when (val upload = attachment.upload) {
            DraftUpload.Uploading -> UploadScrim {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp))
            }
            is DraftUpload.Failed -> UploadScrim(
                onClick = if (upload.retryable) {
                    { onRetry(attachment.id) }
                } else {
                    null
                },
            ) {
                if (upload.retryable) {
                    Text(text = stringResource(R.string.retry), color = Color.White)
                } else {
                    Text(
                        text = stringResource(R.string.upload_file_status_failed),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            is DraftUpload.Done -> Unit
        }
        RemoveBadge(
            onClick = { onRemove(attachment.id) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp),
        )
    }
}

/** 待发文件：与消息里同款的文件卡片（名字 + 大小/上传态），右侧 ×。 */
@Composable
private fun DraftFilePreview(
    attachment: DraftAttachment,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.widthIn(max = 200.dp)) {
                Text(
                    text = attachment.file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (val upload = attachment.upload) {
                    DraftUpload.Uploading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        // 14dp 是卡片内联状态的常用尺寸；保持 Material3 默认样式。
                        CircularProgressIndicator(modifier = Modifier.size(14.dp))
                        Text(
                            text = stringResource(R.string.android_uploading),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    is DraftUpload.Done -> Text(
                        text = formatFileSize(attachment.file.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is DraftUpload.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.upload_file_status_failed),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        // 不可重试的失败不给按钮：再传一次也会失败，摆个按钮是假控件。
                        if (upload.retryable) {
                            TextButton(
                                onClick = { onRetry(attachment.id) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(text = stringResource(R.string.retry))
                            }
                        }
                    }
                }
            }
            RemoveBadge(onClick = { onRemove(attachment.id) })
        }
    }
}

/** 图片上的上传态覆盖层：半透明底 + 居中内容；给了 [onClick] 才可点（重试用）。 */
@Composable
private fun UploadScrim(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(MaterialTheme.shapes.medium)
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

/** 图片右上角的「×」：半透明黑底白图标，保证在任何图片上都看得见。 */
@Composable
private fun RemoveBadge(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                onClickLabel = stringResource(R.string.android_remove),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_close_circle),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(14.dp),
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
