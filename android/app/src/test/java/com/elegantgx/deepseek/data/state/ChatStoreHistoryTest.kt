package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.history.BackupError
import com.elegantgx.deepseek.data.history.BackupException
import com.elegantgx.deepseek.data.history.ByteArrayZipSource
import com.elegantgx.deepseek.data.history.ZipWriter
import com.elegantgx.deepseek.data.history.exportArchive
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatStoreHistoryTest {

    private val png = byteArrayOf(
        0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3,
    )

    @Test
    fun `导入替换全部会话并给附件换新 ID`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["old"] = doc("old")
        val uploads = FakeUploads()
        val staging = MemoryFiles()
        val store = newStore(fake, uploads = uploads, stagingFiles = staging)
        store.init()

        val count = store.importHistory(
            ByteArrayZipSource(archiveOf(sessionWithImage(), mapOf("f-old" to png))),
        )

        assertEquals(1, count)
        assertEquals(1, fake.imported.size)
        assertEquals(setOf("s-import"), fake.docs.keys)
        val imported = ChatSession.from(fake.docs.getValue("s-import"))
        val file = (imported.messages.first { it is Message.User } as Message.User).files.single()
        assertNotEquals("f-old", file.id)
        assertNull(file.serverId)
        // 与 Web 的 remapStagedIDs 一致：换新 id 后 serverId 归零，标记也清零；
        // 之后补传走缩放装饰器，成功时 saveServerIds 会写回 true。
        assertEquals(false, file.imageSizeChecked)
        // MIME 从原件字节识别后回填，上传时也用它。
        assertEquals("image/png", file.mimeType)

        val request = uploads.requests.single()
        assertEquals("图.png", request.name)
        assertTrue(request.bytes.contentEquals(png))
        assertNull(request.purpose)

        // 暂存清空（含落盘原件），正式原件目录没有被写进导入的东西。
        assertTrue(staging.saved.isEmpty())
        assertEquals(listOf("s-import"), store.state.value.sessions.map { it.id })
        assertNull(store.state.value.activeId)
        assertTrue(store.state.value.sessionCache.isEmpty())
        assertFalse(store.state.value.importingHistory)
    }

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `磁盘暂存会话经 commit 后与内存模式一致，且提交后清空会话文件`() = runBlocking {
        val archive = archiveOf(sessionWithImage(), mapOf("f-old" to png))
        val sessionsDir = temp.newFolder("sessions")

        // 磁盘分支：会话写进 sessions/，commit 只靠文件与摘要。
        val diskFake = FakeSessions()
        val diskUploads = FakeUploads()
        val diskStore = newStore(
            diskFake,
            ids = idGenerator("disk-"),
            uploads = diskUploads,
            stagingDir = sessionsDir,
        )
        diskStore.init()
        assertEquals(1, diskStore.importHistory(ByteArrayZipSource(archive)))
        assertEquals(0, sessionsDir.listFiles()!!.size, "commit 后暂存会话文件应被 reset 清空")

        // 内存分支：同样的 id 序列，便于逐字节比较换 ID 后的会话。
        val memoryFake = FakeSessions()
        val memoryUploads = FakeUploads()
        val memoryStore = newStore(memoryFake, ids = idGenerator("disk-"), uploads = memoryUploads)
        memoryStore.init()
        assertEquals(1, memoryStore.importHistory(ByteArrayZipSource(archive)))

        assertEquals(
            memoryFake.docs.getValue("s-import").json,
            diskFake.docs.getValue("s-import").json,
            "磁盘与内存暂存提交出的会话必须一致",
        )
        assertEquals(
            memoryUploads.requests.single().id,
            diskUploads.requests.single().id,
            "附件换 ID 的分配顺序必须一致",
        )
        assertEquals(listOf("s-import"), diskStore.state.value.sessions.map { it.id })
        assertTrue(diskStore.state.value.sessionCache.isEmpty())
        assertFalse(diskStore.state.value.importingHistory)
    }

    @Test
    fun `导入失败时旧数据不动并清理刚上传的文件`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["old"] = doc("old")
        fake.importError = IOException("服务端炸了")
        val uploads = FakeUploads()
        val staging = MemoryFiles()
        val store = newStore(fake, uploads = uploads, stagingFiles = staging)
        store.init()

        val failure = failureOf {
            store.importHistory(
                ByteArrayZipSource(archiveOf(sessionWithImage(), mapOf("f-old" to png))),
            )
        }
        assertTrue(failure is IOException, failure.toString())

        assertEquals(setOf("old"), fake.docs.keys)
        assertEquals(listOf("old"), store.state.value.sessions.map { it.id })
        // 只删刚上传的那一个，旧附件（如果存在）不受影响。
        assertEquals(uploads.requests.single().id, fake.deletedFiles.single())
        assertTrue(staging.saved.isEmpty())
        assertFalse(store.state.value.importingHistory)
    }

    @Test
    fun `格式不对时不锁写也不打断正在生成的回答`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = textEvents("答")
            hold = CompletableDeferred()
        }
        val store = newStore(fake, source)
        store.init()
        assertTrue(store.send("问"))
        awaitCondition { store.state.value.streaming.isNotEmpty() }
        val progress = store.state.value

        val bad = ByteArrayOutputStream().also { out ->
            ZipWriter(out).apply {
                write("not-a-manifest.json", byteArrayOf(1, 2, 3))
                finish()
            }
        }.toByteArray()
        val failure = failureOf { store.importHistory(ByteArrayZipSource(bad)) }
        assertTrue(failure is BackupException, failure.toString())
        assertEquals(BackupError.Unrecognized, (failure as BackupException).error)
        // 生成没被打断，历史也没被替换。
        assertTrue(store.state.value.streaming.isNotEmpty())
        assertEquals(progress.sessions, store.state.value.sessions)
        assertFalse(store.state.value.importingHistory)

        source.hold!!.complete(Unit)
        store.awaitIdle()
    }

    @Test
    fun `导入期间一切写动作都被拒绝`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["old"] = doc("old")
        fake.importGate = CompletableDeferred()
        val store = newStore(fake)
        store.init()
        val job = async {
            store.importHistory(ByteArrayZipSource(archiveOf(sessionWithImage())))
        }
        fake.importStarted.await()

        assertTrue(store.state.value.importingHistory)
        assertFalse(store.send("新消息"))
        assertFalse(store.removeSession("old"))
        store.renameSession("old", "改名")
        store.selectSession("old")
        assertFalse(store.regenerateReply("old"))
        assertEquals("old", store.state.value.sessions.single().title)
        assertNull(store.state.value.activeId)

        fake.importGate!!.complete(Unit)
        assertEquals(1, job.await())
        assertEquals("s-import", store.state.value.sessions.single().id)
        assertFalse(store.state.value.importingHistory)
    }

    @Test
    fun `清空历史逐条删除会话并清空附件`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["a"] = doc("a")
        fake.docs["b"] = doc("b")
        val store = newStore(fake)
        store.init()

        store.clearHistory()

        assertTrue(fake.docs.isEmpty())
        assertEquals(2, fake.deleteCalls)
        assertEquals(1, fake.deleteAllFilesCalls)
        assertTrue(store.state.value.sessions.isEmpty())
        assertFalse(store.state.value.importingHistory)
    }

    @Test
    fun `导出的归档能再次导入且内容不变`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = sessionWithImage("s1").doc
        val local = MemoryFiles()
        local.save("f-old", png)
        val store = newStore(fake, localFiles = local)
        store.init()

        val archive = store.exportHistory()
        assertTrue(
            archive.name.matches(Regex("deepseek_data-\\d{4}-\\d{2}-\\d{2}\\.zip")),
            archive.name,
        )

        val fake2 = FakeSessions()
        val uploads2 = FakeUploads()
        val store2 = newStore(fake2, uploads = uploads2)
        store2.init()
        val exported = ByteArrayOutputStream()
        archive.writeTo(exported)
        archive.discard()
        assertEquals(1, store2.importHistory(ByteArrayZipSource(exported.toByteArray())))

        val restored = ChatSession.from(fake2.docs.getValue("s1"))
        assertEquals(2, restored.messages.size)
        val user = restored.messages.first() as Message.User
        assertEquals("看图", user.content)
        val attachment = user.files.single()
        assertEquals("图.png", attachment.name)
        // 导入只把它传到自建服务端；DeepSeek 的 file_id 在第一次用到时才换（网页端同样如此）。
        assertNull(attachment.serverId)
        assertEquals("image/png", attachment.mimeType)
        val reply = restored.messages.last() as Message.Assistant
        assertEquals("好", reply.text)
        assertEquals(ReplyStatus.DONE, reply.status)
        assertTrue(uploads2.requests.single().bytes.contentEquals(png))
    }

    @Test
    fun `导出落到临时文件后能写回且文件可清理`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = sessionWithImage("s1").doc
        val local = MemoryFiles()
        local.save("f-old", png)
        val exportDir = temp.newFolder("export")
        val store = newStore(fake, localFiles = local, exportDir = exportDir)
        store.init()

        val archive = store.exportHistory()
        val files = exportDir.listFiles().orEmpty()
        assertEquals(1, files.size, "导出应先落一个临时文件")
        assertEquals(files.single().length(), archive.size)

        val exported = ByteArrayOutputStream()
        archive.writeTo(exported)
        archive.discard()
        assertEquals(0, exportDir.listFiles().orEmpty().size, "写回后临时文件应删除")

        val fake2 = FakeSessions()
        val store2 = newStore(fake2)
        store2.init()
        assertEquals(1, store2.importHistory(ByteArrayZipSource(exported.toByteArray())))
        assertEquals(setOf("s1"), fake2.docs.keys)
    }

    @Test
    fun `导出时会话消失则整次失败`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = sessionWithImage("s1").doc
        fake.docs["gone"] = doc("gone")
        val store = newStore(fake)
        store.init()
        // 模拟「读取详情期间会话被删」：列表快照里还有它，但 GET 已经 404。
        fake.docs.remove("gone")

        val failure = failureOf { store.exportHistory() }
        assertTrue(failure is IllegalStateException, failure.toString())
    }

    // ---------- helpers ----------

        private suspend fun failureOf(block: suspend () -> Unit): Throwable = try {
        block()
        throw AssertionError("这次调用应当失败")
    } catch (e: Throwable) {
        if (e is AssertionError) throw e else e
    }

    private fun idGenerator(prefix: String): () -> String {
        val counter = AtomicInteger()
        return { "$prefix${counter.incrementAndGet()}" }
    }

    private suspend fun archiveOf(
        session: ChatSession,
        files: Map<String, ByteArray> = emptyMap(),
    ): ByteArray = exportArchive(listOf(session)) { files[it.id] }

    private fun sessionWithImage(id: String = "s-import"): ChatSession = ChatSession.from(
        buildJsonObject {
            put("id", id)
            put("title", "导入的会话")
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
                                Attachment.of("f-old", null, "图.png", png.size.toLong(), true, "image/png"),
                            ),
                        ).raw,
                        Message.assistant(
                            "a1",
                            2_000,
                            status = ReplyStatus.DONE,
                            blocks = listOf(Block.text("好")),
                        ).raw,
                    ),
                ),
            )
        },
    )
}
