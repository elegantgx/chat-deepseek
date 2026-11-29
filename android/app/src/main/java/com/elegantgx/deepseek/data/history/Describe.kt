package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.Message

/**
 * 回复出错或未正常结束时展示的提示，对应 `src/services/chat/describe.ts`。
 *
 * 导出会把这段文案写进 `TEMPLATE_RESPONSE`：导入端没有结构化错误，只能靠这段文字说明
 * 「这条为什么是失败的」。Android 没有 i18n，文案就是中文（`src/i18n/zh.ts` 的同一批字符串）；
 * 网页端导出时写的是它当时的界面语言——归档记录的是「当时看到的话」，不是可翻译的 key。
 */
fun describeReply(reply: Message.Assistant): String? {
    val error = reply.error
    if (reply.status == "error" && error != null) {
        // 历史补传错误刷新后仍需说明原因，恢复沿用附件卡片或重新生成。
        if (error.kind == "upload") {
            return error.message.ifEmpty { "上传失败" }
        }
        if (error.kind == "network") {
            return "网络异常，请检查你的网络状况"
        }
        val status = error.status
        return when {
            status == 401 -> "API Key 无效或已被删除，请更换后重试"
            status == 402 -> "账户余额不足，请充值后重试"
            status == 429 -> "请求过于频繁，请稍后再试"
            (status ?: 0) >= 500 -> "服务器繁忙，请稍后再试"
            else -> error.message.ifEmpty { null }
        }
    }
    val template = templateText(reply)
    // 归档不带结构化错误，错误文案保存在模板中，仍按错误提示展示。
    if (reply.status == "error" && template.isNotEmpty()) {
        return template
    }
    if (reply.stopReason == "refusal") {
        return template.ifEmpty { "你好，这个问题我暂时无法回答，让我们换个话题再聊聊吧。" }
    }
    if (template.isNotEmpty()) {
        return template
    }
    return null
}

private fun templateText(reply: Message.Assistant): String =
    reply.blocks.joinToString("") { block ->
        if (block is Block.Text && block.isTemplate) block.text else ""
    }
