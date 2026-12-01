package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.FetchContent
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.SearchItem
import com.elegantgx.deepseek.data.model.string
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.logText

/**
 * 本地会话 → 归档，逐条对照 `src/services/chat/history/toArchive.ts`。
 *
 * 导出的是**当前正式消息**：正文、思考用时、模板标识、阅读链接签名、搜索状态与查找词。
 * 引用改由正文外的来源表示，正文里的 `[citation:N]` 在用过联网能力的回合会被剥掉——
 * 归档的 `RESPONSE` 是「答案本身」，不是渲染用的 markdown。
 */

/** 返回图片原件在 ZIP 里的条目名；无原件或非图片附件返回 null，仅导出元数据。 */
typealias ExportImage = (Attachment) -> String?

/** 把数据层的 [UiText] 落成文字；界面导出时传入按当前语言取值的实现。 */
typealias ResolveText = (UiText) -> String

/**
 * 不传 resolver 的调用方（测试/内部工具）用的固定投影：`Raw` 原样，`Res` 记资源 id。
 * 真实导出永远由界面传入 resolver，归档里写的就是用户当时看到的语言。
 */
val FIXED_TEXT_RESOLVER: ResolveText = { it.logText() }

private val CITATION = Regex("\\[citation:\\d+]")

fun toSessionFile(
    original: ChatSession,
    resolve: ResolveText = FIXED_TEXT_RESOLVER,
    exportImage: ExportImage,
): SessionFile {
    val session = original.normalized()
    val (ordered, ids) = numberMessages(session.messages)
    fun wireId(message: Message): Long = ids[message.id] ?: fail(BackupError.InvalidBranches)

    // 提问的开关取首个回答的请求设置（归档里提问自己没有开关）。
    val firstReply = LinkedHashMap<String, Message.Assistant>()
    for (message in ordered) {
        val parent = message.parent.id
        if (message is Message.Assistant && parent != null && parent !in firstReply) {
            firstReply[parent] = message
        }
    }

    val messages = ordered.map { message ->
        val reply = if (message is Message.Assistant) message else firstReply[message.id]
        val user = message is Message.User
        ChatMessage(
            id = wireId(message),
            parentId = message.parent.id?.let { ids[it] },
            role = if (user) ChatRole.USER else ChatRole.ASSISTANT,
            status = if (user) ChatMessageStatus.FINISHED else replyStatus(message as Message.Assistant),
            thinkingEnabled = reply?.thinking ?: false,
            searchEnabled = reply?.search ?: false,
            accumulatedTokenUsage = if (user) 0 else contextTokens(message as Message.Assistant),
            insertedAt = archiveTime(message.createdAt),
            fragments = if (user) {
                userFragments(message as Message.User, exportImage)
            } else {
                assistantFragments(message as Message.Assistant, resolve)
            },
        )
    }

    val current = session.visibleMessages.lastOrNull()
    return SessionFile(
        id = session.id,
        title = session.title.ifEmpty { null },
        // 格式要求非空；空会话没有消息可指向，写 0。
        currentMessageId = current?.let(::wireId) ?: 0,
        insertedAt = archiveTime(session.createdAt),
        updatedAt = archiveTime(session.updatedAt),
        messages = messages,
    )
}

fun toIndexEntry(file: SessionFile): SessionIndexEntry = SessionIndexEntry(
    id = file.id,
    title = file.title,
    messageCount = file.messages.size.toLong(),
    insertedAt = file.insertedAt,
    updatedAt = file.updatedAt,
)

private fun userFragments(message: Message.User, exportImage: ExportImage): List<Fragment> {
    val files = message.files.map { file ->
        FileEntry(
            id = file.id,
            fileName = file.name,
            fileSize = file.size,
            tokenUsage = null,
            insertedAt = archiveTime(message.createdAt),
            exportPath = exportImage(file),
            isImage = file.isImage,
            width = null,
            height = null,
        )
    }
    return buildList {
        if (files.isNotEmpty()) {
            add(Fragment.Files(files))
        }
        add(Fragment.Request(message.content))
    }
}

private fun assistantFragments(
    message: Message.Assistant,
    resolve: ResolveText,
): List<Fragment> {
    val blocks = message.blocks
    val results = LinkedHashMap<String, Block>()
    for (block in blocks) {
        when (block) {
            is Block.SearchResult -> results[block.toolUseId] = block
            is Block.FetchResult -> results[block.toolUseId] = block
            else -> Unit
        }
    }
    val usedWeb = blocks.any { it is Block.ServerToolUse }
    val fragments = ArrayList<Fragment>()
    // 相邻同类正文合并成一段；服务端模板单独保留。思考或工具调用会打断合并。
    var template: Boolean? = null
    val text = StringBuilder()

    fun flush() {
        if (template == null) {
            return
        }
        val content = text.toString()
        fragments += if (template == true) {
            Fragment.TemplateResponse(content)
        } else {
            Fragment.Response(content)
        }
        template = null
        text.setLength(0)
    }

    for (block in blocks) {
        if (block is Block.Text) {
            if (template != null && template != block.isTemplate) {
                flush()
            }
            if (template == null) {
                template = block.isTemplate
            }
            text.append(if (usedWeb) CITATION.replace(block.text, "") else block.text)
            continue
        }
        val converted = when (block) {
            is Block.Thinking -> if (block.thinking.isEmpty()) {
                emptyList()
            } else {
                listOf(Fragment.Think(block.thinking, elapsedOf(block)))
            }
            is Block.ServerToolUse -> toolFragments(block, results[block.id])
            else -> emptyList()
        }
        if (converted.isNotEmpty()) {
            flush()
            fragments += converted
        }
    }
    flush()

    // 错误、拒绝提示作为模板保存，导入后仍不进上下文；正常的空回复不补造提示。
    val hasTemplate = blocks.any { it is Block.Text && it.isTemplate }
    if (
        (message.status == "error" && message.error != null) ||
        (!hasTemplate && message.stopReason == "refusal")
    ) {
        describeReply(message)?.let { fragments += Fragment.TemplateResponse(resolve(it)) }
    }
    return fragments
}

private fun elapsedOf(block: Block.Thinking): Double? {
    block.elapsedSeconds?.let { return it }
    val start = block.startedAt
    val end = block.endedAt
    return if (start == null || end == null) null else (end - start) / 1000.0
}

private fun toolFragments(tool: Block.ServerToolUse, result: Block?): List<Fragment> {
    val input = tool.input ?: return emptyList()
    return when (input.string("action")) {
        "search" -> {
            val items = (result as? Block.SearchResult)?.items ?: emptyList()
            val status = when {
                result !is Block.SearchResult -> ToolStatus.WIP
                items.any { it is SearchItem.Failure } -> ToolStatus.FAILED
                else -> ToolStatus.FINISHED
            }
            listOf(
                Fragment.ToolSearch(
                    queries = tool.queries,
                    results = items.filterIsInstance<SearchItem.Result>().map { item ->
                        SearchResult(
                            url = item.url,
                            title = item.title,
                            snippet = item.snippet,
                            publishedAt = parseLooseTime(item.pageAge)?.let(::archiveTime),
                            siteName = item.siteName,
                            siteIcon = item.siteIcon,
                        )
                    },
                    status = status,
                    stageId = null,
                    groupId = null,
                ),
            )
        }
        // 成功结果的 URL / 标题用于展示，加密页面签名原样保存供后续请求恢复上下文。
        "read_link" -> {
            val fetch = result as? Block.FetchResult
            val page = fetch?.content as? FetchContent.Page
            val signature = fetch?.signature
            if (fetch != null && fetch.kind == "read_link" && page != null && !signature.isNullOrBlank()) {
                val url = page.url.ifEmpty { input.string("url").orEmpty() }.ifEmpty { null }
                listOf(
                    Fragment.ReadLink(
                        listOf(ReadLinkResult(url = url, title = page.title, signature = signature)),
                    ),
                )
            } else {
                emptyList()
            }
        }
        else -> {
            val content = (result as? Block.FetchResult)?.content
            val page = content as? FetchContent.Page
            val status = when {
                content == null -> ToolStatus.WIP
                page != null -> ToolStatus.FINISHED
                else -> ToolStatus.FAILED
            }
            if (input.string("action") == "find_in_page") {
                // 导出只区分三态（没有 NO_RESULT，那是展示态）。
                val find = when (status) {
                    ToolStatus.WIP -> FindStatus.WIP
                    ToolStatus.FINISHED -> FindStatus.FINISHED
                    ToolStatus.FAILED -> FindStatus.FAILED
                }
                listOf(Fragment.ToolFind(find, input.string("pattern"), null, null))
            } else {
                listOf(
                    Fragment.ToolOpen(
                        status = status,
                        url = input.string("url")?.ifEmpty { null } ?: page?.url?.ifEmpty { null },
                        title = page?.title,
                        snippet = if (page != null) "" else null,
                        siteName = null,
                        publishedAt = page?.let { parseLooseTime(it.publishedAt)?.let(::archiveTime) },
                        stageId = null,
                        groupId = null,
                    ),
                )
            }
        }
    }
}

private fun replyStatus(message: Message.Assistant): ChatMessageStatus {
    if (message.stopReason == "refusal") {
        return ChatMessageStatus.CONTENT_FILTER
    }
    return when (message.status) {
        "done" -> if (message.stopReason == "max_tokens") {
            ChatMessageStatus.INCOMPLETE
        } else {
            ChatMessageStatus.FINISHED
        }
        "stopped" -> ChatMessageStatus.INCOMPLETE
        "error" -> ChatMessageStatus.FAILED
        else -> ChatMessageStatus.WIP
    }
}

/** 最近一次请求的输入（含缓存）与输出之和，即这一条结束时的上下文 token。 */
private fun contextTokens(message: Message.Assistant): Long {
    val usage = message.usage ?: return 0
    return (usage.inputTokens ?: 0) +
        (usage.cacheCreationInputTokens ?: 0) +
        (usage.cacheReadInputTokens ?: 0) +
        (usage.outputTokens ?: 0)
}

/** 消息按父节点优先重新编号为 1…n，保证 `parent_id` 小于 `id`。 */
private fun numberMessages(messages: List<Message>): Pair<List<Message>, Map<String, Long>> {
    val byId = messages.associateBy { it.id }
    val ids = LinkedHashMap<String, Long>()
    val ordered = ArrayList<Message>(messages.size)

    fun visit(message: Message, depth: Int) {
        if (ids.containsKey(message.id)) {
            return
        }
        val parentId = message.parent.id
        if (parentId != null) {
            // 父节点缺失或成环时数据已损坏。
            val parent = byId[parentId]
            if (parent == null || depth >= messages.size) {
                fail(BackupError.InvalidBranches)
            }
            visit(parent, depth + 1)
        }
        ordered += message
        ids[message.id] = ordered.size.toLong()
    }

    messages.forEach { visit(it, 0) }
    return ordered to ids
}
