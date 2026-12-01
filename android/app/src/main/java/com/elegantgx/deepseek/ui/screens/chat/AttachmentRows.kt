package com.elegantgx.deepseek.ui.screens.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
 * 输入卡里的待发附件：一行文件名 + 上传状态，失败可重试时多一个「重试」，每行都能「移除」。
 *
 * 状态直接照 `DraftUpload` 的三态分：
 * - 上传中：16dp 的原生进度圈 + 「上传中…」，这时草稿不能发送；
 * - 已就绪：显示文件大小（能发就能看到是多大）；
 * - 失败：只有 `retryable` 才给「重试」——不可重试的再传一次也会失败，摆个按钮是假控件。
 * 重试与移除是两个独立按钮，不挂整行点击：想删掉一个失败文件时不能顺手又触发一次上传。
 */
@Composable
internal fun DraftAttachmentList(
    attachments: List<DraftAttachment>,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) {
        return
    }
    Column(modifier = modifier) {
        attachments.forEach { attachment ->
            val upload = attachment.upload
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 文件名与状态给一个权重撑开，两个按钮留在右侧；长文件名靠 weight 挤压，不挤按钮。
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = attachment.file.name)
                    DraftUploadStatus(upload = upload, bytes = attachment.file.size)
                }
                val failed = upload as? DraftUpload.Failed
                // 不可重试的失败不给按钮，见上面「假控件」的说明。
                if (failed?.retryable == true) {
                    TextButton(onClick = { onRetry(attachment.id) }) {
                        Text(text = stringResource(R.string.retry))
                    }
                }
                TextButton(onClick = { onRemove(attachment.id) }) {
                    Text(text = stringResource(R.string.android_remove))
                }
            }
        }
    }
}

/** 待发附件的状态行：上传中转圈 + 文案、就绪给大小、失败给文案。 */
@Composable
private fun DraftUploadStatus(upload: DraftUpload, bytes: Long) {
    when (upload) {
        DraftUpload.Uploading -> Row(verticalAlignment = Alignment.CenterVertically) {
            // 16dp 是原生进度圈的常用内联尺寸；不另调线宽与颜色，保持 Material3 默认。
            CircularProgressIndicator(modifier = Modifier.size(16.dp))
            Text(text = stringResource(R.string.android_uploading))
        }
        is DraftUpload.Done -> Text(text = formatFileSize(bytes))
        is DraftUpload.Failed -> Text(text = stringResource(R.string.upload_file_status_failed))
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
