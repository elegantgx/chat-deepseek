package com.elegantgx.deepseek.data.reply

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.FetchContent
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 会话 → `messages` 请求参数，对应 `src/services/chat/reply.ts` 的 `toRequestMessages`。
 *
 * 上下文规则都在这里，改它会影响首答、续写、重新生成与历史导入，四处必须一起验证：
 * - 只有「提问 + 已结束且有正文的回答」成对进上下文，失败、被拒绝、服务端模板提示都不回传；
 * - 历史里的思考块不回传，续写时只保留本轮非空白思考及其签名；
 * - 工具块只保留 `read_link` 的调用与结果，结果块原样回传以保留 `signature`（服务端解密后
 *   把网页拼回该轮提问末尾）；没有签名的读链接连调用带结果一起丢掉。
 *
 * [MessageParam] 是协议里的三种角色，`json()` 就是请求体 `messages` 数组里的一项。
 * 单独建模而不是直接拼字符串，是因为顺序、空文本过滤、空行拼接这些细节都要能被单测断言。
 */
sealed interface MessageParam {

    fun json(): JsonObject

    /** Chat Engine 扩展角色，插在对应提问前；服务端据此刷新本轮系统信息快照。 */
    data class LatestReminder(val content: String) : MessageParam {
        override fun json(): JsonObject = buildJsonObject {
            put("role", "latest_reminder")
            put("content", content)
        }
    }

    /** `content` 是纯文本（[JsonPrimitive]）或文件/文本块数组（[JsonArray]）。 */
    data class User(val content: JsonElement) : MessageParam {
        override fun json(): JsonObject = buildJsonObject {
            put("role", "user")
            put("content", content)
        }
    }

    /** 末尾的 assistant 会触发服务端继续生成，不需要 `prefix` 字段。 */
    data class Assistant(val blocks: List<JsonObject>) : MessageParam {
        override fun json(): JsonObject = buildJsonObject {
            put("role", "assistant")
            put("content", JsonArray(blocks))
        }
    }
}

/** 历史中会进入请求上下文的轮次：提问后紧跟可用回答的才保留。 */
fun contextRounds(history: List<Message>): List<Pair<Message.User, Message.Assistant>> {
    val rounds = ArrayList<Pair<Message.User, Message.Assistant>>()
    var index = 0
    while (index + 1 < history.size) {
        val user = history[index] as? Message.User
        val reply = (history[index + 1] as? Message.Assistant)?.takeIf { it.isUsableReply() }
        if (user != null && reply != null) {
            rounds += user to reply
            index += 2
        } else {
            index += 1
        }
    }
    return rounds
}

/**
 * 把会话转成请求的 messages：只保留「提问 + 有回答的回复」成对的轮次，最后接上本轮提问。
 * 失败或没有回答的轮次不进上下文。续写时末尾再带上本轮 assistant。
 *
 * [thinking] 缺省取 [prefix] 的思考开关；[latestReminder] 是本轮新取的快照（续写时由调用方
 * 沿用原回答的那份），按分支去重后插入。
 */
fun toRequestMessages(
    history: List<Message>,
    question: Message.User,
    prefix: Message.Assistant? = null,
    thinking: Boolean = prefix?.thinking ?: false,
    latestReminder: String? = null,
): List<MessageParam> {
    val messages = ArrayList<MessageParam>()
    var previousReminder: String? = null
    // 仅在当前分支首次出现或内容变化时插入快照；缺少快照的消息保持原有内容。
    fun appendReminder(reminder: String?) {
        if (reminder.isNullOrEmpty() || reminder == previousReminder) {
            return
        }
        messages += MessageParam.LatestReminder(reminder)
        previousReminder = reminder
    }

    for ((user, reply) in contextRounds(history)) {
        // 历史提问没有文字、附件也都没有 serverId 时，提问为空，连同回答一起省略。
        if (user.content.isEmpty() && user.files.toFileBlocks().isEmpty()) {
            continue
        }
        appendReminder(reply.latestReminder)
        messages += userParam(user)
        messages += assistantParam(reply.blocks, prefix = false, thinking = false)
    }
    appendReminder(latestReminder)
    messages += userParam(question)

    if (prefix?.prefix == true) {
        val assistant = assistantParam(prefix.blocks, prefix = true, thinking = thinking)
        // 没有非空白正文或有效思考时直接重发原问题，避免服务端拒绝空 Prefill。
        val usable = assistant.blocks.any { block ->
            (block.string("type") == "text" && !block.string("text").isNullOrBlank()) ||
                (block.string("type") == "thinking" && !block.string("thinking").isNullOrBlank())
        }
        if (usable) {
            messages += assistant
        }
    }
    return messages
}

/** 已结束或停止且有回答文本的回复才放进上下文；被安全拒绝的轮次不回传。 */
private fun Message.Assistant.isUsableReply(): Boolean =
    (status == ReplyStatus.DONE || status == ReplyStatus.STOPPED) &&
        stopReason != REFUSAL &&
        this.blocks.none { it is Block.Text && it.isTemplate } &&
        text.isNotEmpty()

/** 有文件时用内容块数组：先文件后文本，文件按 Files API 的 file_id 引用。 */
private fun userParam(user: Message.User): MessageParam.User {
    val files = user.files.toFileBlocks()
    if (files.isEmpty()) {
        return MessageParam.User(JsonPrimitive(user.content))
    }
    val content = buildJsonArray {
        files.forEach { add(it) }
        if (user.content.isNotEmpty()) {
            add(textParam(user.content))
        }
    }
    return MessageParam.User(content)
}

/** 文件按 Files API 的 file_id（附件的 serverId）引用：图片用 image 块，其余用 document 块。 */
private fun List<Attachment>.toFileBlocks(): List<JsonObject> = mapNotNull { file ->
    // 仍为空的 serverId 是本地没有原件的附件，不进入请求（与 `src/` 的 truthy 判断一致）。
    val serverId = file.serverId?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
    buildJsonObject {
        put("type", if (file.isImage) "image" else "document")
        put(
            "source",
            buildJsonObject {
                put("type", "file")
                put("file_id", serverId)
            },
        )
    }
}

/**
 * assistant 内容块按历史与续写场景转换：
 * - 历史思考及其签名不回传；开启思考时续写只保留本轮非空白思考及其签名；
 * - 文本块去掉 citations（服务端忽略）。相邻文本直接拼接，被思考或工具隔开的文本用空行连接；
 *   省略历史思考后仍保留其前后正文的空行；
 * - 工具调用和结果只保留 kind 为 read_link 的块，其他历史工具块不回传；
 * - 阅读链接结果原样回传，保留 signature。
 */
private fun assistantParam(
    blocks: List<Block>,
    prefix: Boolean,
    thinking: Boolean,
): MessageParam.Assistant {
    val content = ArrayList<JsonObject>()
    // 成功阅读的网页靠签名恢复正文；缺少有效签名时，调用与结果都不回传。
    val unsignedReadLinks = blocks.mapNotNull { block ->
        if (
            block is Block.FetchResult &&
            block.kind == READ_LINK &&
            block.content is FetchContent.Page &&
            block.signature.isNullOrBlank()
        ) {
            block.toolUseId
        } else {
            null
        }
    }.toSet()

    /** 正在拼接的文本块在 [content] 里的位置；遇到任何非文本块（含不回传的思考块）就结束 */
    var textSlot = -1
    var text: StringBuilder? = null
    fun flushText() {
        val buffer = text ?: return
        content[textSlot] = textParam(buffer.toString())
        text = null
        textSlot = -1
    }

    for (block in blocks) {
        // 空思考不改变续写位置，也不应把两段正文隔开，导致后端额外插入空行。
        if (prefix && thinking && block is Block.Thinking && block.thinking.isBlank()) {
            continue
        }
        if (block is Block.Text) {
            val buffer = text
            if (buffer != null) {
                buffer.append(block.text)
            } else {
                val builder = StringBuilder()
                if (content.lastOrNull()?.string("type") == "text") {
                    builder.append("\n\n")
                }
                builder.append(block.text)
                text = builder
                textSlot = content.size
                content += PLACEHOLDER
            }
            continue
        }
        flushText()
        if (prefix && thinking && block is Block.Thinking) {
            // 续写保留本轮思考，历史轮次的思考省略。
            content += buildJsonObject {
                put("type", "thinking")
                put("thinking", block.thinking)
                put("signature", block.signature.orEmpty())
            }
        } else if (
            block is Block.ServerToolUse &&
            block.kind == READ_LINK &&
            block.id !in unsignedReadLinks
        ) {
            content += buildJsonObject {
                put("type", "server_tool_use")
                put("id", block.id)
                put("name", block.name)
                block.input?.let { put("input", it) }
                put("kind", block.kind)
            }
        } else if (
            block is Block.FetchResult &&
            block.kind == READ_LINK &&
            block.toolUseId !in unsignedReadLinks
        ) {
            block.json?.let { content += it }
        }
    }
    flushText()
    return MessageParam.Assistant(
        content.filter { it.string("type") != "text" || !it.string("text").isNullOrEmpty() },
    )
}

private fun textParam(text: String): JsonObject = buildJsonObject {
    put("type", "text")
    put("text", text)
}

/** 文本块先占位、攒完整再写回，保持「相邻文本合并、位置不变」。 */
private val PLACEHOLDER: JsonObject = JsonObject(emptyMap())

private const val READ_LINK = "read_link"

private const val REFUSAL = "refusal"
