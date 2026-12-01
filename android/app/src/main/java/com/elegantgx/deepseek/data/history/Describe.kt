package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.text.UiText

/**
 * 回复出错或未正常结束时展示的提示，对应 `src/services/chat/describe.ts`。
 *
 * 导出会把这段文案写进 `TEMPLATE_RESPONSE`：导入端没有结构化错误，只能靠这段文字说明
 * 「这条为什么是失败的」。归档记录的是**「当时看到的话」**，不是可翻译的 key——所以这里
 * 返回 [UiText]，由导出链路传入的 resolver 按用户导出时看到的界面语言落成文字
 * （见 `ToArchive`/`ExportArchive`；界面在 `DataManageScreen` 用 `LocalContext` 构造 resolver）。
 */
fun describeReply(reply: Message.Assistant): UiText? {
    val error = reply.error
    if (reply.status == "error" && error != null) {
        // 历史补传错误刷新后仍需说明原因，恢复沿用附件卡片或重新生成。
        if (error.kind == "upload") {
            return error.message.takeIf { it.isNotEmpty() }?.let(UiText::raw)
                ?: UiText.res(R.string.upload_file_status_failed)
        }
        if (error.kind == "network") {
            return UiText.res(R.string.common_network_error_toast)
        }
        val status = error.status
        return when {
            status == 401 -> UiText.res(R.string.reply_invalid_api_key)
            status == 402 -> UiText.res(R.string.reply_insufficient_balance)
            status == 429 -> UiText.res(R.string.reply_rate_limited)
            (status ?: 0) >= 500 -> UiText.res(R.string.completion_server_busy_toast)
            else -> error.message.takeIf { it.isNotEmpty() }?.let(UiText::raw)
        }
    }
    val template = templateText(reply)
    // 归档不带结构化错误，错误文案保存在模板中，仍按错误提示展示（模板是原样文本，Raw）。
    if (reply.status == "error" && template.isNotEmpty()) {
        return UiText.raw(template)
    }
    if (reply.stopReason == "refusal") {
        return if (template.isEmpty()) {
            UiText.res(R.string.reply_refused)
        } else {
            UiText.raw(template)
        }
    }
    if (template.isNotEmpty()) {
        return UiText.raw(template)
    }
    return null
}

private fun templateText(reply: Message.Assistant): String =
    reply.blocks.joinToString("") { block ->
        if (block is Block.Text && block.isTemplate) block.text else ""
    }
