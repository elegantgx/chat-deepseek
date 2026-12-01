package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.logText
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import com.elegantgx.deepseek.data.model.ReplyError
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 归档的读、写与两侧转换，对应 `src/services/chat/history/`。
 *
 * 判据分两类：**结构**（父 id 小于子 id、状态映射、模板保留）与**拒绝面**
 * （CRC、路径穿越、重复条目、版本、容器字段）。后者错的后果是把畸形文件当成功导入，
 * 用户的历史被半份数据替换——所以每条拒绝规则都要有一个「必须失败」的用例。
 */
class HistoryArchiveTest {

    // ---------- 归档 → 本地 ----------

    @Test
    fun `toLocal 还原当前分支并保留其它分支`() {
        val file = readSessionFile(
            archiveSession(
                id = "s1",
                current = 4,
                messages = listOf(
                    user(1, null, "第一问"),
                    assistant(2, 1, "第一答"),
                    user(3, 2, "追问"),
                    assistant(4, 3, "追问的答"),
                    assistant(5, 1, "另一版答"),
                ),
            ),
        )
        val local = toLocalSession(file)
        assertEquals(listOf("1", "2", "3", "4"), local.session.visibleMessages.map { it.id })
        assertEquals(Ref.Id("1"), local.session.root)
        // 根节点默认选中 id 最大的子节点（5），当前分支再把它改回 2。
        val root = local.session.messages.first { it.id == "1" }
        assertEquals("2", root.selectedChildId)
        // 非当前分支的节点仍在树里，切换版本时能回去。
        assertNotNull(local.session.message("5"))
        assertEquals(Ref.Id("1"), local.session.message("5")?.parent)
    }

    @Test
    fun `toLocal 拒绝断裂的树`() {
        // 父 id 大于子 id：排序后父还没出现过。
        val broken = readSessionFile(
            archiveSession(
                id = "s1",
                current = 1,
                messages = listOf(user(1, 2, "问"), user(2, null, "问二")),
            ),
        )
        assertEquals(
            BackupError.InvalidBranches,
            assertFailsWith<BackupException> { toLocalSession(broken) }.error,
        )
    }

    @Test
    fun `toLocal 拒绝同角色的父子`() {
        val broken = readSessionFile(
            archiveSession(
                id = "s1",
                current = 2,
                messages = listOf(user(1, null, "问"), user(2, 1, "又一个问")),
            ),
        )
        assertEquals(
            BackupError.InvalidBranches,
            assertFailsWith<BackupException> { toLocalSession(broken) }.error,
        )
    }

    @Test
    fun `toLocal 按状态映射并丢掉拒绝回复的正文与思考`() {
        val file = readSessionFile(
            archiveSession(
                id = "s1",
                current = 2,
                messages = listOf(
                    user(1, null, "问"),
                    assistant(
                        2,
                        1,
                        "被丢弃的正文",
                        status = "CONTENT_FILTER",
                        thinking = true,
                        extra = listOf(fragment("THINK", "content" to "思考", "elapsed_secs" to JsonNull)),
                    ),
                ),
            ),
        )
        val reply = toLocalSession(file).session.message("2") as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status)
        assertEquals("refusal", reply.stopReason)
        // 拒绝回复只剩模板提示（这里没有模板，于是块被清空）。
        assertTrue(reply.blocks.none { it is Block.Text })
        assertTrue(reply.blocks.none { it is Block.Thinking })
        assertEquals(false, reply.prefix)
        assertTrue(reply.thinking == true)
    }

    @Test
    fun `toLocal 丢弃没有展示的片段，但保留搜索与阅读链接`() {
        val file = readSessionFile(
            archiveSession(
                id = "s1",
                current = 2,
                messages = listOf(
                    user(1, null, "问"),
                    assistant(
                        2,
                        1,
                        "",
                        extra = listOf(
                            fragment("TIP", "content" to "提示", "style" to JsonPrimitive("INFO")),
                            fragment("RESPONSE", "content" to "答案"),
                            fragment("READ_LINK", "results" to JsonArray(listOf(
                                buildJsonObject {
                                    put("url", "https://example.com/a")
                                    put("title", "标题")
                                    put("signature", "sig")
                                },
                            ))),
                        ),
                    ),
                ),
            ),
        )
        val reply = toLocalSession(file).session.message("2") as Message.Assistant
        assertTrue(reply.blocks.any { it is Block.Text && it.text == "答案" })
        assertTrue(reply.blocks.any { it is Block.ServerToolUse && it.kind == "read_link" })
        assertTrue(reply.blocks.any { it is Block.FetchResult && it.signature == "sig" })
    }

    // ---------- 本地 → 归档 ----------

    @Test
    fun `toArchive 按父优先重新编号并指向最后一条消息`() {
        val session = linearSession(
            "s1",
            listOf(
                Message.user("u1", "问", 1_000),
                Message.assistant("a1", 2_000, status = ReplyStatus.DONE),
                Message.user("u2", "再问", 3_000),
                Message.assistant("a2", 4_000, status = ReplyStatus.DONE),
            ),
        )
        val file = toSessionFile(session) { null }
        assertEquals(listOf(1L, 2L, 3L, 4L), file.messages.map { it.id })
        assertEquals(listOf(null, 1L, 2L, 3L), file.messages.map { it.parentId })
        assertEquals(4L, file.currentMessageId)
        assertEquals(ChatMessageStatus.FINISHED, file.messages[0].status)
        assertEquals(0L, file.messages[0].accumulatedTokenUsage)
    }

    @Test
    fun `toArchive 映射状态并给错误回复补模板`() {
        val session = linearSession(
            "s1",
            listOf(
                Message.user("u1", "问", 1_000),
                Message.assistant("a1", 2_000, status = ReplyStatus.ERROR, blocks = emptyList())
                    .withError(ReplyError.of("http", "服务端炸了", status = 500)),
            ),
        )
        // 归档里的错误模板是「导出时界面上的话」：resolver 决定语言。
        val reply = toSessionFile(session, resolve = ::zhResolve) { null }.messages[1]
        assertEquals(ChatMessageStatus.FAILED, reply.status)
        val template = reply.fragments.filterIsInstance<Fragment.TemplateResponse>().single()
        assertEquals("服务器繁忙，请稍后再试", template.content)
    }

    @Test
    fun `归档错误模板随 resolver 语言变化`() {
        val session = linearSession(
            "s1",
            listOf(
                Message.user("u1", "问", 1_000),
                Message.assistant("a1", 2_000, status = ReplyStatus.ERROR, blocks = emptyList())
                    .withError(ReplyError.of("http", "服务端炸了", status = 500)),
            ),
        )
        // 同一个回复、同一个资源 id，resolver 不同 → 归档里落下的文字就不同。
        val a = toSessionFile(session, resolve = { text -> "A:${text.logText()}" }) { null }
        val b = toSessionFile(session, resolve = { text -> "B:${text.logText()}" }) { null }
        val templateA = a.messages[1].fragments.filterIsInstance<Fragment.TemplateResponse>().single()
        val templateB = b.messages[1].fragments.filterIsInstance<Fragment.TemplateResponse>().single()
        assertEquals("A:res:${R.string.completion_server_busy_toast}", templateA.content)
        assertEquals("B:res:${R.string.completion_server_busy_toast}", templateB.content)
        assertTrue(templateA.content != templateB.content, "两份归档的模板文案必须不同")
    }

    /** 测试用 resolver：模拟中文界面——500 错误取「服务器繁忙」那句，其余资源用 id 记账。 */
    private fun zhResolve(text: UiText): String = when (text) {
        is UiText.Raw -> text.text
        is UiText.Res -> when (text.id) {
            R.string.completion_server_busy_toast -> "服务器繁忙，请稍后再试"
            else -> "res:${text.id}"
        }
    }

    @Test
    fun `toArchive 剥掉引用标记并保留思考用时`() {
        val thinking = Block.from(
            buildJsonObject {
                put("type", "thinking")
                put("thinking", "想一想")
                put("startedAt", 1_000)
                put("endedAt", 2_500)
            },
        )
        val search = Block.from(
            buildJsonObject {
                put("type", "server_tool_use")
                put("id", "t1")
                put("name", "deepseek_web_search")
                put("kind", "search")
                put(
                    "input",
                    buildJsonObject {
                        put("action", "search")
                        put("query", "银河系")
                        put("queries", JsonArray(listOf(JsonPrimitive("银河系"))))
                    },
                )
            },
        )
        val session = linearSession(
            "s1",
            listOf(
                Message.user("u1", "问", 1_000),
                Message.assistant(
                    "a1",
                    2_000,
                    status = ReplyStatus.DONE,
                    blocks = listOf(thinking, search, Block.text("答案[citation:1]")),
                ),
            ),
        )
        val reply = toSessionFile(session) { null }.messages[1]
        val think = reply.fragments.filterIsInstance<Fragment.Think>().single()
        assertEquals(1.5, think.elapsedSecs ?: 0.0)
        val text = reply.fragments.filterIsInstance<Fragment.Response>().single()
        assertEquals("答案", text.content)
        val tools = reply.fragments.filterIsInstance<Fragment.ToolSearch>().single()
        assertEquals(listOf("银河系"), tools.queries)
        // 有调用、没有结果块：还没查完。
        assertEquals(ToolStatus.WIP, tools.status)
    }

    // ---------- ZIP ----------

    @Test
    fun `ZIP 往返保留条目顺序与图片原件`() {
        val image = byteArrayOf(1, 2, 3, 4)
        val session = linearSession(
            "s1",
            listOf(
                Message.user(
                    "u1",
                    "看图",
                    1_000,
                    files = listOf(Attachment.of("f1", null, "图.png", image.size.toLong(), true, "image/png")),
                ),
                Message.assistant("a1", 2_000, status = ReplyStatus.DONE, blocks = listOf(Block.text("好"))),
            ),
        )
        val archive = archiveOf(session, mapOf("f1" to image))
        val reader = ZipReader(ByteArrayZipSource(archive))
        assertEquals(
            listOf(MANIFEST_PATH, sessionPath("s1"), INDEX_PATH, imagePath("s1", "f1", "图.png")),
            reader.entries().map { it.path },
        )
        val imageEntry = reader.entries().last()
        assertTrue(imageEntry.let { reader.readBytes(it) }.contentEquals(image))
        val local = toLocalSession(readSessionFile(readJson(reader, reader.entries()[1])))
        assertEquals(mapOf(imagePath("s1", "f1", "图.png") to "f1"), local.images)
    }

    @Test
    fun `ZIP 正文被改动后读不出来`() {
        val archive = archiveOf(linearSession("s1", listOf(Message.user("u1", "问", 1_000))), emptyMap())
        // 找到第一个条目的数据区起点，改动一个字节（本地头 30 + 名字长度）。
        val nameLength = u16(archive, 26)
        val dataOffset = 30 + nameLength
        archive[dataOffset] = (archive[dataOffset] + 1).toByte()
        val reader = ZipReader(ByteArrayZipSource(archive))
        assertFailsWith<ArchiveException> { reader.readBytes(reader.entries()[0]) }
    }

    @Test
    fun `ZIP 拒绝路径穿越的条目名`() {
        val archive = archiveOf(linearSession("s1", listOf(Message.user("u1", "问", 1_000))), emptyMap())
        // 把两个头部里的会话条目名换成同样长度的穿越路径，模拟手工构造的坏包。
        val accepted = sessionPath("s1").toByteArray()
        val evil = "chat_sessions/../x.js".toByteArray()
        assertEquals(accepted.size, evil.size)
        replaceAll(archive, accepted, evil)
        assertFailsWith<ArchiveException> { ZipReader(ByteArrayZipSource(archive)).entries() }
    }

    @Test
    fun `ZIP 写出时拒绝重复条目与非法路径`() {
        val out = ByteArrayOutputStream()
        val writer = ZipWriter(out)
        writer.write("a.json", byteArrayOf(1))
        assertFailsWith<IllegalArgumentException> { writer.write("a.json", byteArrayOf(2)) }
        assertFailsWith<IllegalArgumentException> { writer.write("../b.json", byteArrayOf(3)) }
        assertFailsWith<IllegalArgumentException> { writer.write("c/./d.json", byteArrayOf(4)) }
    }

    // ---------- 清单与容器 ----------

    @Test
    fun `清单只接受当前版本`() {
        checkManifest(buildJsonObject { put("export_format_version", 3) })
        assertEquals(
            BackupError.NewerVersion,
            assertFailsWith<BackupException> {
                checkManifest(buildJsonObject { put("export_format_version", 4) })
            }.error,
        )
        assertEquals(
            BackupError.InvalidVersion,
            assertFailsWith<BackupException> {
                checkManifest(buildJsonObject { put("export_format_version", 2) })
            }.error,
        )
        assertEquals(
            BackupError.InvalidVersion,
            assertFailsWith<BackupException> {
                checkManifest(buildJsonObject { put("export_format_version", "3") })
            }.error,
        )
    }

    @Test
    fun `无法识别的片段被丢弃，容器字段不合法则整体失败`() {
        val file = archiveSession(
            id = "s1",
            current = 1,
            messages = listOf(
                user(
                    1,
                    null,
                    "问",
                    extra = listOf(
                        fragment("UNKNOWN_TYPE", "content" to "x"),
                        fragment("RESPONSE", "content" to "答"),
                    ),
                ),
            ),
        )
        // TIP 是合法片段（schema 保留），没有展示的转换在 toLocal 里才丢；UNKNOWN_TYPE 在这里就丢。
        val fragments = readSessionFile(file).messages.single().fragments
        assertEquals(2, fragments.size)
        assertTrue(fragments.any { it is Fragment.Request })
        assertTrue(fragments.any { it is Fragment.Response })

        val broken = archiveSession(
            id = "s1",
            current = 1,
            messages = listOf(
                buildJsonObject {
                    put("id", 1)
                    put("parent_id", JsonNull)
                    // 故意缺 role
                    put("status", "FINISHED")
                    put("thinking_enabled", false)
                    put("search_enabled", false)
                    put("accumulated_token_usage", 0)
                    put("inserted_at", "2026-11-11T02:33:23Z")
                    put("fragments", JsonArray(emptyList()))
                },
            ),
        )
        assertEquals(
            BackupError.Incomplete,
            assertFailsWith<BackupException> { readSessionFile(broken) }.error,
        )
    }

    @Test
    fun `时间必须是 UTC 秒级精度以上且日历成立`() {
        assertEquals(0L, parseArchiveTime("1970-01-01T00:00:00Z"))
        assertEquals(1_000L, parseArchiveTime("1970-01-01T00:00:01.000Z"))
        // 微秒精度接受并截断到毫秒。
        assertEquals(1_234L, parseArchiveTime("1970-01-01T00:00:01.234567Z"))
        for (bad in listOf("2026-02-30T00:00:00Z", "2026-11-11T02:33:23+08:00", "2026-11-11", "")) {
            assertFailsWith<BackupException>(bad) { parseArchiveTime(bad) }
        }
    }

    // ---------- helpers ----------

    private fun archiveOf(session: ChatSession, files: Map<String, ByteArray>): ByteArray =
        kotlinx.coroutines.runBlocking { exportArchive(listOf(session)) { files[it.id] } }

    private fun readJson(reader: ZipReader, entry: ZipEntry): JsonObject =
        kotlinx.serialization.json.Json.parseToJsonElement(
            String(reader.readBytes(entry), Charsets.UTF_8),
        ).jsonObject

    private fun archiveSession(id: String, current: Long, messages: List<JsonObject>): JsonObject =
        buildJsonObject {
            put("id", id)
            put("title", "会话 $id")
            put("pinned", false)
            put("current_message_id", current)
            put("inserted_at", "2026-11-11T02:33:23.270Z")
            put("updated_at", "2026-11-11T02:34:00Z")
            put("messages", JsonArray(messages))
        }

    private fun user(
        id: Long,
        parent: Long?,
        content: String,
        extra: List<JsonObject> = emptyList(),
    ): JsonObject = archiveMessage(
        id = id,
        parent = parent,
        role = "USER",
        status = "FINISHED",
        fragments = listOf(fragment("REQUEST", "content" to content)) + extra,
    )

    private fun assistant(
        id: Long,
        parent: Long?,
        content: String,
        status: String = "FINISHED",
        thinking: Boolean = false,
        extra: List<JsonObject> = emptyList(),
    ): JsonObject = archiveMessage(
        id = id,
        parent = parent,
        role = "ASSISTANT",
        status = status,
        fragments = buildList {
            if (content.isNotEmpty()) {
                add(fragment("RESPONSE", "content" to content))
            }
            addAll(extra)
        },
        thinking = thinking,
    )

    private fun archiveMessage(
        id: Long,
        parent: Long?,
        role: String,
        status: String,
        fragments: List<JsonObject>,
        thinking: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("parent_id", parent?.let(::JsonPrimitive) ?: JsonNull)
        put("role", role)
        put("status", status)
        put("thinking_enabled", thinking)
        put("search_enabled", false)
        put("accumulated_token_usage", 0)
        put("inserted_at", "2026-11-11T02:33:23.270Z")
        put("fragments", JsonArray(fragments))
    }

    private fun value(value: Any): JsonElement = when (value) {
        is JsonElement -> value
        is String -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Double -> JsonPrimitive(value)
        else -> error("不支持的值：$value")
    }

    private fun fragment(vararg pairs: Pair<String, Any>): JsonObject =
        buildJsonObject { pairs.forEach { (key, item) -> put(key, value(item)) } }

    private fun fragment(type: String, vararg pairs: Pair<String, Any>): JsonObject =
        buildJsonObject {
            put("type", type)
            pairs.forEach { (key, item) -> if (key != "type") put(key, value(item)) }
        }

    private fun linearSession(id: String, messages: List<Message>): ChatSession = ChatSession.from(
        buildJsonObject {
            put("id", id)
            put("title", "标题 $id")
            put("createdAt", 1_000)
            put("updatedAt", 2_000)
            put("messages", JsonArray(messages.map { it.raw }))
        },
    )

    private fun u16(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)

    private fun replaceAll(bytes: ByteArray, from: ByteArray, to: ByteArray) {
        var index = 0
        var replaced = 0
        while (index <= bytes.size - from.size) {
            var match = true
            for (offset in from.indices) {
                if (bytes[index + offset] != from[offset]) {
                    match = false
                    break
                }
            }
            if (match) {
                to.copyInto(bytes, index)
                replaced += 1
                index += from.size
            } else {
                index += 1
            }
        }
        assertTrue(replaced >= 2, "应当同时替换本地头与中央目录里的条目名")
    }
}
