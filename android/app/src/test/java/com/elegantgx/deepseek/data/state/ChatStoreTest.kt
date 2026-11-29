package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 会话外壳的竞态语义，对应 `src/services/chat/store.ts` 的列表/打开/改名/删除。
 *
 * 这些规则错的后果都不是报错，而是**悄悄丢数据或复活已删会话**：读取期间改名被旧快照覆盖、
 * 删除后又被在途保存写回、保存失败后标记丢了不再重试。假后端用 [CompletableDeferred]
 * 卡住具体的那一步，把时序钉死在测试里。
 */
class ChatStoreTest {

    @Test
    fun `列表只拉一次并按更新时间排序`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1", updatedAt = 1)
        fake.docs["s2"] = doc("s2", updatedAt = 2)
        val store = ChatStore(fake, this)

        store.init()
        store.init()

        assertEquals(1, fake.listCalls, "第二次 init 不该再打列表接口")
        assertTrue(store.state.value.ready)
        assertEquals(listOf("s2", "s1"), store.state.value.sessions.map { it.id })
    }

    @Test
    fun `列表失败置 initError 且可以重试`() = runBlocking {
        val fake = FakeSessions().apply { listError = IOException("断网") }
        val store = ChatStore(fake, this)

        store.init()
        assertTrue(store.state.value.initError)
        assertFalse(store.state.value.ready)

        fake.listError = null
        fake.docs["s1"] = doc("s1")
        store.init()
        assertTrue(store.state.value.ready)
        assertFalse(store.state.value.initError)
        assertEquals(1, store.state.value.sessions.size)
    }

    @Test
    fun `打开会话把遗留的生成中回复收尾并落盘`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc(
            "s1",
            updatedAt = 500,
            messages = listOf(pendingReply("a1")),
        )
        val store = ChatStore(fake, this)

        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()
        store.awaitIdle()

        val reply = store.session("s1")!!.messages.single() as Message.Assistant
        assertEquals(ReplyStatus.STOPPED, reply.status)
        assertEquals(500L, (reply.blocks.single() as Block.Thinking).endedAt, "收尾时间用会话的 updatedAt")
        assertEquals(1, fake.saves.size, "收尾改过内容，必须写回")
        assertEquals(ReplyStatus.STOPPED, savedReply(fake).status)
    }

    @Test
    fun `并发打开同一会话只读一次`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        fake.getGate = CompletableDeferred()
        val store = ChatStore(fake, this)
        store.init()

        store.selectSession("s1")
        val first = store.ensureSessionLoaded("s1")
        val second = store.ensureSessionLoaded("s1")
        assertSame(first, second, "同一会话的并发读取要合并")

        fake.getGate?.complete(Unit)
        first.join()
        assertEquals(1, fake.getCalls)
    }

    @Test
    fun `读取期间改名不被旧快照覆盖`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1", title = "旧标题")
        fake.getGate = CompletableDeferred()
        val store = ChatStore(fake, this)
        store.init()

        // 读取已发起，它拿到的会是改名前的快照。
        store.selectSession("s1")
        store.renameSession("s1", "新标题")
        fake.getGate?.complete(Unit)
        store.ensureSessionLoaded("s1").join()
        store.awaitIdle()

        assertEquals("新标题", store.session("s1")!!.title, "晚到的旧读取不能把标题盖回去")
        assertEquals("新标题", store.state.value.sessions.single().title)
        assertEquals("新标题", fake.saves.last().title)
    }

    @Test
    fun `已打开会话改名只走整包保存`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        store.renameSession("s1", "改名了")
        store.awaitIdle()

        assertEquals(0, fake.renameCalls, "已打开的会话不该另发一次改名请求")
        assertEquals("改名了", store.session("s1")!!.title)
        assertEquals("改名了", store.state.value.sessions.single().title)
        assertEquals("改名了", fake.saves.last().title)
    }

    @Test
    fun `未打开会话改名直接改服务端记录`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()

        store.renameSession("s1", "列表改名")
        store.awaitIdle()

        assertEquals(1, fake.renameCalls)
        assertEquals("列表改名", fake.docs.getValue("s1").title)
        assertEquals("列表改名", store.state.value.sessions.single().title)
        assertTrue(fake.saves.isEmpty(), "没打开过的会话不需要整包保存")
    }

    @Test
    fun `保存失败保留标记并可重试`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        fake.saveError = IOException("磁盘满了")
        store.renameSession("s1", "第一次")
        store.awaitIdle()
        assertTrue("s1" in store.state.value.sessionSaveErrors)
        assertEquals(1, fake.saves.size)

        fake.saveError = null
        store.retrySaveSessions()
        store.awaitIdle()

        assertFalse("s1" in store.state.value.sessionSaveErrors, "重试成功要清掉错误标记")
        assertEquals(2, fake.saves.size)
    }

    @Test
    fun `删除前等本会话的保存收尾`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        fake.saveGate = CompletableDeferred()
        store.renameSession("s1", "先保存")
        val removing = async { store.removeSession("s1") }
        yield()

        assertEquals(0, fake.deleteCalls, "在途保存没落地前不能删，否则那次保存会撞 404")
        assertEquals(1, fake.saves.size)

        fake.saveGate?.complete(Unit)
        assertTrue(removing.await())
        assertEquals(1, fake.deleteCalls)
        assertNull(store.session("s1"))
        assertTrue(store.state.value.sessions.isEmpty())
        assertNull(store.state.value.activeId)
    }

    @Test
    fun `删除失败保留会话并重新保存`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        fake.deleteError = IOException("删不掉")
        assertFalse(store.removeSession("s1"))
        store.awaitIdle()

        assertNotNull(store.session("s1"), "删除失败不能把会话从界面上抹掉")
        assertEquals(1, fake.deleteCalls)
        assertEquals(1, fake.saves.size, "删除失败后要把停止生成的最新状态存回去")
    }

    @Test
    fun `删除期间不再写回`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = ChatStore(fake, this)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        fake.deleteGate = CompletableDeferred()
        val removing = async { store.removeSession("s1") }
        fake.deleteStarted.await()
        val before = fake.saves.size

        store.renameSession("s1", "删除中改名")
        store.awaitIdle()
        assertEquals(before, fake.saves.size, "删除开始后任何修改都不该再落盘")

        fake.deleteGate?.complete(Unit)
        assertTrue(removing.await())
        assertNull(store.session("s1"))
    }

    @Test
    fun `缓存淘汰跳过未保存的会话`() = runBlocking {
        val fake = FakeSessions()
        for (index in 0..5) {
            fake.docs["s$index"] = doc("s$index", updatedAt = index.toLong())
        }
        val store = ChatStore(fake, this)
        store.init()

        store.selectSession("s0")
        store.ensureSessionLoaded("s0").join()
        fake.saveGate = CompletableDeferred()
        store.renameSession("s0", "还没保存上")

        for (index in 1..5) {
            store.selectSession("s$index")
            store.ensureSessionLoaded("s$index").join()
        }

        assertEquals(5, store.state.value.sessionCache.size)
        assertTrue(store.state.value.sessionCache.containsKey("s0"), "未保存的会话不能被淘汰")
        assertFalse(store.state.value.sessionCache.containsKey("s1"), "淘汰最久没访问的那条")

        fake.saveGate?.complete(Unit)
        store.awaitIdle()
        assertTrue(fake.saves.any { it.id == "s0" })
    }

    private fun pendingReply(id: String): JsonElement = Message.assistant(
        id = id,
        createdAt = 2,
        model = "deepseek-flash",
        status = ReplyStatus.STREAMING,
        blocks = listOf(Block.thinking("想", null, 100)),
    ).raw

    private fun doc(
        id: String,
        title: String = id,
        updatedAt: Long = 1,
        messages: List<JsonElement> = emptyList(),
    ): SessionDoc = SessionDoc.from(
        buildJsonObject {
            put("id", id)
            put("title", title)
            put("createdAt", 1)
            put("updatedAt", updatedAt)
            put("messages", JsonArray(messages))
            put("rootMessageId", JsonNull)
        },
    )

    private fun savedReply(fake: FakeSessions): Message.Assistant =
        ChatSession.from(fake.saves.last()).messages.single() as Message.Assistant

    /** 假后端：只实现状态层用到的那几个动作，并把需要卡住的时序做成 gate。 */
    private class FakeSessions : ChatSessions {

        val docs = LinkedHashMap<String, SessionDoc>()

        /** 每次保存传进来的快照；`saves.size` 就是「写了几次」。 */
        val saves = mutableListOf<SessionDoc>()

        var listCalls = 0
        var getCalls = 0
        var renameCalls = 0
        var deleteCalls = 0

        var listError: Throwable? = null
        var saveError: Throwable? = null
        var deleteError: Throwable? = null

        var getGate: CompletableDeferred<Unit>? = null
        var saveGate: CompletableDeferred<Unit>? = null
        var deleteGate: CompletableDeferred<Unit>? = null
        val deleteStarted = CompletableDeferred<Unit>()

        override suspend fun list(): List<ChatSummary> {
            listCalls += 1
            listError?.let { throw it }
            return docs.values.map { ChatSummary(it.id, it.title, it.createdAt, it.updatedAt) }
        }

        override suspend fun get(id: String): SessionDoc? {
            getCalls += 1
            // 先取快照再等闸门：模拟「请求发出后、数据回来前」被改名。
            val stored = docs[id]
            getGate?.await()
            return stored
        }

        override suspend fun save(doc: SessionDoc): Long {
            saves += doc
            saveGate?.await()
            saveError?.let { throw it }
            docs[doc.id] = doc
            return saves.size.toLong()
        }

        override suspend fun rename(id: String, title: String, now: Long): Boolean {
            renameCalls += 1
            val stored = docs[id] ?: return false
            docs[id] = stored.withTitle(title).withUpdatedAt(now)
            return true
        }

        override suspend fun delete(id: String) {
            deleteCalls += 1
            deleteStarted.complete(Unit)
            deleteGate?.await()
            deleteError?.let { throw it }
            docs.remove(id)
        }
    }
}
