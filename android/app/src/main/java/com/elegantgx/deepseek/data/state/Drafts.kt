package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.files.isAcceptedExt
import com.elegantgx.deepseek.data.files.uploadPurpose
import com.elegantgx.deepseek.data.text.UiText

/**
 * 输入框草稿，对应 `src/services/chat/drafts.ts`。
 *
 * 草稿只活在内存里（网页端同样只活在本页面内），键是会话 id，`null` 是「新对话」的草稿：
 * 在欢迎页打一半字、切到某个会话、再切回来，那段字还在。发送成功后草稿由会话接管，
 * 删除会话或整库替换历史时连同还没发的附件一起丢掉。
 *
 * 与网页端的分工差别只有一处：网页端的 `DraftAttachment` 持有浏览器给的 `File`，另生成一个
 * 本地 id 作附件 id；Android 这边 `OutgoingFile` 本来就带着 id（服务端按它保存原件），
 * 所以直接用那个 id，不再另发一个。
 */

/** 草稿附件的上传进度，对应 `attachments.ts` 的 `UploadTask`。 */
sealed interface DraftUpload {

    /** 已选中、正在排队或上传中：这时的草稿不能发送。 */
    data object Uploading : DraftUpload

    /** 拿到服务端附件 id，可以发送；发送时由消息接管，不再属于草稿。 */
    data class Done(val serverId: String) : DraftUpload

    /** 上传失败。[retryable] 决定界面给不给重试入口（与 `isRetryableApiError` 同一判据）。 */
    data class Failed(val retryable: Boolean) : DraftUpload
}

/** 输入框里的一张附件：[id] 也是服务端原件的 id。 */
data class DraftAttachment(
    val id: String,
    val file: OutgoingFile,
    val upload: DraftUpload = DraftUpload.Uploading,
)

/** 一个键上的草稿：文字 + 附件。空草稿不占位子（见 `ChatStore.updateDraft`）。 */
data class Draft(
    val text: String = "",
    val attachments: List<DraftAttachment> = emptyList(),
) {

    val isEmpty: Boolean get() = text.isEmpty() && attachments.isEmpty()

    /**
     * 发送按钮与实际提交共用这一条规则（`drafts.ts` 的 `prepareDraftMessage`）：
     * 有内容，且全部附件都已上传成功；否则返回 null。
     *
     * 少一条都不行：界面上按钮是灰的，`sendMessage` 也会再挡一次——两边用同一个函数，
     * 不会出现「按钮亮着、点下去却没反应」。
     */
    fun prepare(): PreparedDraft? {
        val content = text.trim()
        if (content.isEmpty() && attachments.isEmpty()) {
            return null
        }
        val files = attachments.map { attachment ->
            val done = attachment.upload as? DraftUpload.Done ?: return null
            PreparedFile(attachment.id, done.serverId, attachment.file)
        }
        return PreparedDraft(content, files)
    }
}

/** 一次可以提交的草稿：文字已 trim，附件的服务端 id 一定非空。 */
class PreparedDraft(val text: String, val files: List<PreparedFile>)

class PreparedFile(val id: String, val serverId: String, val file: OutgoingFile)

/**
 * 选中文件时的拒绝原因，对应 `validateFiles` 返回的 TranslationMessage。
 *
 * 文案是数据层的 [UiText]：这里只说是哪句（复用生成的 `strings_web.xml` 里那三条），
 * 由界面层的 snackbar 按当前语言取。数据层不碰 `Context`，JVM 单测仍只断言类型与参数。
 */
sealed class DraftError(val message: UiText) {

    data object UnsupportedFormat : DraftError(UiText.res(R.string.upload_unsupported_format))

    data class TooLarge(val sizeMb: Int) :
        DraftError(UiText.res(R.string.upload_max_mb_size, "size" to sizeMb))

    data class TooMany(val count: Int) :
        DraftError(UiText.res(R.string.upload_max_files, "count" to count))
}

/** 单文件上限，与 Files API 一致（`MAX_SIZE_MB`）。 */
const val MAX_SIZE_MB = 64

/** 按 user_data 上传的文件（纯文本、代码、表格、电子书）原文件上限更小。 */
const val MAX_USER_DATA_SIZE_MB = 32

/** 一个草稿最多挂的附件数（`MAX_COUNT`）。 */
const val MAX_DRAFT_FILES = 50

/** 同时上传的附件数（`attachments.ts` 的 `MAX_CONCURRENT`）。 */
const val MAX_CONCURRENT_UPLOADS = 3

/**
 * 添加前校验：格式 → 大小 → 数量，任一不满足即**整批**不添加（`validateFiles`）。
 * 逐条放过会让用户面对「9 个传上去了、第 10 个没传」这种半截状态。
 */
fun validateDraftFiles(files: List<OutgoingFile>, currentCount: Int): DraftError? {
    if (files.any { !isAcceptedExt(it.name) }) {
        return DraftError.UnsupportedFormat
    }
    val oversized = files.firstOrNull { it.size > maxSizeMb(it) * 1024L * 1024L }
    if (oversized != null) {
        return DraftError.TooLarge(maxSizeMb(oversized))
    }
    if (currentCount + files.size > MAX_DRAFT_FILES) {
        return DraftError.TooMany(MAX_DRAFT_FILES)
    }
    return null
}

/**
 * 体积上限按上传时的 purpose 区分：走 user_data 的 32MB，其余（含图片）64MB。
 * 网页端同一个判断在 `getMaxSizeMB` 里。
 */
fun maxUploadMb(name: String, isImage: Boolean): Int =
    if (uploadPurpose(name, isImage) == "user_data") MAX_USER_DATA_SIZE_MB else MAX_SIZE_MB

private fun maxSizeMb(file: OutgoingFile): Int = maxUploadMb(file.name, file.isImage)
