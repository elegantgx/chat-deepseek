package com.elegantgx.deepseek.data.history

import com.elegantgx.deepseek.data.files.DirLocalFiles
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.state.MemoryFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `HistoryStaging` 的磁盘暂存、MIME 回填、换 ID 与流式请求体。 */
class HistoryStagingTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3,
    )

    @Test
    fun `会话逐个写成文件，请求体按顺序流式产出且长度精确`() = runBlockingTest {
        val (staging, sessionsDir) = diskStaging()

        staging.addSession(session("s1", "f1"))
        staging.addSession(session("s2", "f2"))

        assertEquals(listOf("s1", "s2"), staging.summaries.map { it.id })
        assertFalse(staging.isEmpty)
        // 文件名是递增序号，会话 id 只留在内存映射里。
        assertEquals(listOf("0.json", "1.json"), sessionsDir.listFiles()!!.map { it.name }.sorted())

        val payload = staging.importPayload()
        val bytes = ByteArrayOutputStream().also { payload.writeTo(it) }.toByteArray()
        assertEquals(payload.byteLength, bytes.size.toLong(), "byteLength 必须等于真实字节数")
        assertEquals(listOf("s1", "s2"), payload.sessionIds)

        val sessions = decodeSessions(bytes)
        assertEquals(listOf("s1", "s2"), sessions.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test
    fun `updateTypes 会写回会话文件`() = runBlockingTest {
        val (staging, _) = diskStaging()
        staging.addSession(session("s1", "f-mime"))

        staging.updateTypes(mapOf("f-mime" to "image/png"), setOf("s1"))

        val attachment = attachmentOf(decodeSessions(encode(staging)).single())
        assertEquals("image/png", attachment.jsonObject["mimeType"]!!.jsonPrimitive.content)
    }

    @Test
    fun `remap 换新 ID 并返回上传清单与 MIME，文件里同步写回`() = runBlockingTest {
        val ids = AtomicInteger()
        val store = DirLocalFiles(temp.newFolder("attachments"))
        val staging = HistoryStaging(store, { "new-${ids.incrementAndGet()}" }, temp.newFolder("sessions"))
        staging.addFile("f-old", png)
        staging.addSession(session("s1", "f-old"))

        val remap = staging.remap()

        val file = remap.files.single()
        assertEquals("f-old", file.originalId)
        assertNotEquals("f-old", file.id)
        assertEquals("图.png", file.name)
        assertTrue(file.isImage)
        // MIME 以会话里的值为准（本用例原件是 octet-stream，remap 不猜类型）。
        assertEquals("application/octet-stream", remap.mimeTypes[file.id])

        val attachment = attachmentOf(decodeSessions(encode(staging)).single())
        assertEquals(file.id, attachment.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("application/octet-stream", attachment.jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, attachment.jsonObject["serverId"])
        assertFalse(attachment.jsonObject["imageSizeChecked"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `reset 清掉会话文件与附件暂存`() = runBlockingTest {
        val (staging, sessionsDir) = diskStaging()
        staging.addFile("f-old", png)
        staging.addSession(session("s1", "f-old"))

        staging.reset()

        assertTrue(staging.isEmpty)
        assertTrue(staging.summaries.isEmpty())
        assertTrue(sessionsDir.listFiles()!!.isEmpty())
        assertEquals(emptyList(), staging.importPayload().sessionIds)
    }

    @Test
    fun `没有目录时退化为内存暂存`() {
        val staging = HistoryStaging(MemoryFiles(), { "mem-1" })
        staging.addSession(session("m1", "f1"))

        assertFalse(staging.isEmpty)
        assertEquals(listOf("m1"), staging.summaries.map { it.id })
        val bytes = encode(staging)
        assertEquals(staging.importPayload().byteLength, bytes.size.toLong())
        assertEquals("m1", decodeSessions(bytes).single().jsonObject["id"]!!.jsonPrimitive.content)
    }

    // ---------- helpers ----------

    private suspend fun diskStaging(): Pair<HistoryStaging, File> {
        val ids = AtomicInteger()
        val store = DirLocalFiles(temp.newFolder("attachments"))
        val sessionsDir = temp.newFolder("sessions")
        val staging = HistoryStaging(store, { "new-${ids.incrementAndGet()}" }, sessionsDir)
        return staging to sessionsDir
    }

    private fun encode(staging: HistoryStaging): ByteArray =
        ByteArrayOutputStream().also { staging.importPayload().writeTo(it) }.toByteArray()

    private fun decodeSessions(bytes: ByteArray) =
        Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject["sessions"]!!.jsonArray

    private fun attachmentOf(session: kotlinx.serialization.json.JsonElement) =
        session.jsonObject["messages"]!!.jsonArray
            .first { it.jsonObject["role"]?.jsonPrimitive?.content == "user" }
            .jsonObject["files"]!!.jsonArray.single()

    private fun session(
        id: String,
        fileId: String,
        mimeType: String = "application/octet-stream",
    ): ChatSession = ChatSession.from(
        buildJsonObject {
            put("id", id)
            put("title", "会话 $id")
            put("createdAt", 1_000)
            put("updatedAt", 2_000)
            put(
                "messages",
                JsonArray(
                    listOf(
                        Message.user(
                            "u1",
                            "看图",
                            1_000,
                            files = listOf(
                                Attachment.of(fileId, null, "图.png", png.size.toLong(), true, mimeType),
                            ),
                        ).raw,
                    ),
                ),
            )
        },
    )

    /** 断言里用得到的小包装：`runBlocking` 在 JUnit4 测试里不能直接当表达式返回非 Unit。 */
    private fun runBlockingTest(block: suspend () -> Unit) {
        kotlinx.coroutines.runBlocking { block() }
    }
}
