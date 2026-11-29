package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 归档 → 本地会话，逐条对照 `src/services/chat/history/toLocal.ts`。
 *
 * 片段在这里**一次性**转换成正式内容块（展示、请求、导出共用这一份），不保留原始消息副本。
 * 认不出、没有对应展示的片段（`TIP`、`CONTENT_RISK`、`PARTIAL_FILE_READ`、图搜）直接丢弃，
 * 不显示占位——它们进了消息树反而会污染之后的导出。
 */
class LocalSession(
    val session: ChatSession,
    /** 本会话目录下应存在的图片：ZIP 条目名 → 归档里的文件 ID。 */
    val images: Map<String, String>,
)

fun toLocalSession(file: SessionFile): LocalSession {
    val sorted = file.messages.sortedBy { it.id }
    val byWireId = LinkedHashMap<Long, Message>()
    val parents = LinkedHashMap<String, Ref>()
    val selected = LinkedHashMap<String, String>()

    for (message in sorted) {
        if (byWireId.containsKey(message.id)) {
            fail(BackupError.InvalidBranches)
        }
        val parent = message.parentId?.let { byWireId[it] ?: fail(BackupError.InvalidBranches) }
        // 根必须是提问；父子角色必须交替，否则消息树不成立。
        if (parent == null && message.role != ChatRole.USER) {
            fail(BackupError.InvalidBranches)
        }
        if (parent != null && (parent is Message.User) == (message.role == ChatRole.USER)) {
            fail(BackupError.InvalidBranches)
        }
        val json = when (message.role) {
            ChatRole.USER -> userJson(message)
            ChatRole.ASSISTANT -> assistantJson(message)
        }
        val local = Message.from(json)
        parents[local.id] = parent?.let { Ref.Id(it.id) } ?: Ref.Null
        // 先按 id 顺序假定每条父节点选中最后出现的子节点，再由下面的当前分支覆盖。
        if (parent != null) {
            selected[parent.id] = local.id
        }
        byWireId[message.id] = local
    }

    val root: Ref
    if (sorted.isEmpty()) {
        root = Ref.Null
    } else {
        var current = byWireId[file.currentMessageId] ?: fail(BackupError.InvalidBranches)
        // 当前消息就是用户停留的位置，后面即使还有消息也不继续展开。
        selected.remove(current.id)
        while (true) {
            val parentId = (parents[current.id] as? Ref.Id)?.value ?: break
            val parent = byWireId.values.firstOrNull { it.id == parentId }
                ?: fail(BackupError.InvalidBranches)
            selected[parent.id] = current.id
            current = parent
        }
        root = Ref.Id(current.id)
    }

    val messages = sorted.map { source ->
        val local = byWireId.getValue(source.id)
        local.withBranch(parents.getValue(local.id), selected[local.id])
    }
    val json = buildJsonObject {
        put("id", file.id)
        // 空标题按「新对话」显示，导出时还原为 null。
        put("title", file.title ?: "")
        put("createdAt", parseArchiveTime(file.insertedAt))
        put("updatedAt", parseArchiveTime(file.updatedAt))
        put("messages", JsonArray(messages.map { it.raw }))
        when (root) {
            Ref.Absent -> put("rootMessageId", JsonNull)
            Ref.Null -> put("rootMessageId", JsonNull)
            is Ref.Id -> put("rootMessageId", root.value)
        }
    }

    val images = LinkedHashMap<String, String>()
    for (message in file.messages) {
        for (fragment in message.fragments) {
            if (fragment !is Fragment.Files) {
                continue
            }
            for (entry in fragment.files) {
                if (!entry.isImage) {
                    continue
                }
                // 读取端把条目名规范为 NFC，引用也按同样规则比较。
                val path = entry.exportPath?.nfc() ?: continue
                // 图片只能在本会话目录下，同一条目不能对应不同文件。
                if (
                    !path.startsWith(sessionFilesDir(file.id)) ||
                    (images[path] ?: entry.id) != entry.id
                ) {
                    fail(BackupError.InvalidFiles)
                }
                images[path] = entry.id
            }
        }
    }
    return LocalSession(ChatSession.from(json), images)
}

private fun userJson(message: ChatMessage): JsonObject {
    val content = message.fragments.joinToString("") {
        if (it is Fragment.Request) it.content else ""
    }
    val files = message.fragments.flatMap {
        if (it is Fragment.Files) it.files else emptyList()
    }
    return Message.user(
        id = message.id.toString(),
        content = content,
        createdAt = parseArchiveTime(message.insertedAt),
        files = files.map { file ->
            Attachment.of(
                id = file.id,
                serverId = null,
                name = file.fileName,
                size = file.fileSize,
                isImage = file.isImage,
                // 图片身份来自归档；原件随后从 ZIP 读取后补充具体 MIME。
                mimeType = "",
            )
        },
    ).raw as JsonObject
}

private fun assistantJson(message: ChatMessage): JsonObject {
    val id = message.id.toString()
    val refused = message.status == ChatMessageStatus.CONTENT_FILTER
    val blocks = assistantBlocks(message.fragments, id)
        .let { all ->
            // 拒绝回复丢弃模型正文和思考，保留模板提示与工具步骤。
            if (!refused) {
                all
            } else {
                all.filter { block ->
                    block["type"]?.let { (it as? JsonPrimitive)?.content } != "thinking" &&
                        (block["type"]?.let { (it as? JsonPrimitive)?.content } != "text" ||
                            (block["isTemplate"] as? JsonPrimitive)?.content == "true")
                }
            }
        }
    return Message.assistant(
        id = id,
        createdAt = parseArchiveTime(message.insertedAt),
        model = null,
        thinking = message.thinkingEnabled,
        search = message.searchEnabled,
        prefix = false,
        status = replyStatus(message.status),
        blocks = blocks.map { com.elegantgx.deepseek.data.model.Block.from(it) },
    )
        .let { if (refused) it.withStopReason("refusal") else it }
        .raw as JsonObject
}

/** 统一为正式回复状态：失败不进入上下文，未完成的按已停止处理。 */
private fun replyStatus(status: ChatMessageStatus): String = when (status) {
    ChatMessageStatus.FINISHED, ChatMessageStatus.CONTENT_FILTER -> "done"
    ChatMessageStatus.FAILED,
    ChatMessageStatus.CONTEXT_LENGTH_EXCEEDED,
    ChatMessageStatus.TIMEOUT,
    -> "error"
    ChatMessageStatus.INCOMPLETE, ChatMessageStatus.WIP -> "stopped"
}

/**
 * 片段 → 内容块。普通搜索与边想边搜共用 `TOOL_SEARCH`，以同一回复里有没有打开/查找网页区分；
 * `READ_LINK` 把 URL、标题和签名存进工具结果，仅含签名的结果也保留。
 */
private fun assistantBlocks(fragments: List<Fragment>, messageId: String): List<JsonObject> {
    val searchKind = if (fragments.any { it is Fragment.ToolOpen || it is Fragment.ToolFind }) {
        "deep_search"
    } else {
        "search"
    }
    val blocks = ArrayList<JsonObject>()
    fragments.forEachIndexed outer@ { index, fragment ->
        val id = "history-$messageId-$index"
        when (fragment) {
            is Fragment.Response -> blocks += textBlock(fragment.content, template = false)
            is Fragment.TemplateResponse -> blocks += textBlock(fragment.content, template = true)
            is Fragment.Think -> blocks += buildJsonObject {
                put("type", "thinking")
                put("thinking", fragment.content)
                fragment.elapsedSecs?.let { put("elapsedSeconds", it) }
            }
            is Fragment.ToolSearch -> {
                blocks += toolUse(
                    id = id,
                    kind = searchKind,
                    input = buildJsonObject {
                        put("action", "search")
                        put("query", fragment.queries.firstOrNull() ?: "")
                        put("queries", JsonArray(fragment.queries.map(::JsonPrimitive)))
                    },
                )
                val status = fragment.status
                if (status != ToolStatus.WIP) {
                    blocks += buildJsonObject {
                        put("type", "web_search_tool_result")
                        put("tool_use_id", id)
                        put("kind", searchKind)
                        put(
                            "content",
                            JsonArray(
                                if (status == ToolStatus.FAILED) {
                                    listOf(searchError())
                                } else {
                                    fragment.results
                                        .filter { isWebUrl(it.url) }
                                        .map(::searchResult)
                                },
                            ),
                        )
                    }
                }
            }
            is Fragment.ToolOpen -> {
                val url = fragment.url
                if (url == null || !isWebUrl(url)) {
                    return@outer
                }
                blocks += toolUse(
                    id = id,
                    kind = "deep_search",
                    input = buildJsonObject {
                        put("action", "open_page")
                        put("url", url)
                    },
                )
                if (fragment.status != ToolStatus.WIP) {
                    blocks += fetchResultBlock(
                        toolUseId = id,
                        kind = "deep_search",
                        content = if (fragment.status == ToolStatus.FINISHED) {
                            fetched(url, fragment.title, fragment.publishedAt)
                        } else {
                            unavailableFetch()
                        },
                        signature = null,
                    )
                }
            }
            is Fragment.ToolFind -> {
                blocks += toolUse(
                    id = id,
                    kind = "deep_search",
                    input = buildJsonObject {
                        put("action", "find_in_page")
                        put("url", "")
                        put("pattern", fragment.pattern ?: "")
                    },
                )
                if (fragment.status != FindStatus.WIP) {
                    blocks += fetchResultBlock(
                        toolUseId = id,
                        kind = "deep_search",
                        content = if (fragment.status == FindStatus.FINISHED) {
                            fetched("", null, null)
                        } else {
                            unavailableFetch()
                        },
                        signature = null,
                    )
                }
            }
            is Fragment.ReadLink -> for ((resultIndex, result) in fragment.results.withIndex()) {
                val url = result.url?.takeIf(::isWebUrl) ?: ""
                if (url.isEmpty() && result.signature.isBlank()) {
                    continue
                }
                val toolId = "$id-$resultIndex"
                blocks += toolUse(
                    id = toolId,
                    kind = "read_link",
                    input = buildJsonObject {
                        put("action", "read_link")
                        put("url", url)
                    },
                )
                blocks += fetchResultBlock(
                    toolUseId = toolId,
                    kind = "read_link",
                    content = fetched(url, result.title, null),
                    signature = result.signature,
                )
            }
            else -> Unit
        }
    }
    return blocks
}

private fun textBlock(content: String, template: Boolean): JsonObject = buildJsonObject {
    put("type", "text")
    put("text", content)
    if (template) {
        put("isTemplate", true)
    }
}

/** 归档不带原调用 ID，以消息和片段位置生成稳定 ID，调用与结果共用。 */
private fun toolUse(id: String, kind: String, input: JsonObject): JsonObject = buildJsonObject {
    put("type", "server_tool_use")
    put("id", id)
    put("name", if (kind == "read_link") "deepseek_read_url" else "deepseek_web_search")
    put("input", input)
    put("kind", kind)
    put("caller", buildJsonObject { put("type", "direct") })
}

private fun fetchResultBlock(
    toolUseId: String,
    kind: String,
    content: JsonObject,
    signature: String?,
): JsonObject = buildJsonObject {
    put("type", "web_fetch_tool_result")
    put("tool_use_id", toolUseId)
    put("kind", kind)
    put("content", content)
    if (signature != null) {
        put("signature", signature)
    }
}

private fun fetched(url: String, title: String?, publishedAt: String?): JsonObject = buildJsonObject {
    put("type", "web_fetch_result")
    put("url", url)
    put(
        "content",
        buildJsonObject {
            put("type", "document")
            put(
                "source",
                buildJsonObject {
                    put("type", "text")
                    put("media_type", "text/plain")
                    put("data", "")
                },
            )
            put("title", title?.let(::JsonPrimitive) ?: JsonNull)
        },
    )
    put("published_at", publishedAt?.let(::JsonPrimitive) ?: JsonNull)
}

private fun unavailableFetch(): JsonObject = buildJsonObject {
    put("type", "web_fetch_tool_result_error")
    put("error_code", "unavailable")
}

private fun searchError(): JsonObject = buildJsonObject {
    put("type", "web_search_tool_result_error")
    put("error_code", "unavailable")
}

private fun searchResult(result: SearchResult): JsonObject = buildJsonObject {
    put("type", "web_search_result")
    put("url", result.url)
    put("title", result.title)
    put("snippet", result.snippet)
    put(
        "site_icon",
        (result.siteIcon?.takeIf(::isWebUrl))?.let(::JsonPrimitive) ?: JsonNull,
    )
    put("site_name", result.siteName?.let(::JsonPrimitive) ?: JsonNull)
    put("page_age", result.publishedAt?.let(::JsonPrimitive) ?: JsonNull)
    put("encrypted_content", "")
}
