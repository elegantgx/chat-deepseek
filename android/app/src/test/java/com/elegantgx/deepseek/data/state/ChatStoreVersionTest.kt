package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.reply.GenerationSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 切版本与续写的语义，对应 `src/services/chat/store.ts` 的
 * `selectMessageVersion` / `continueReply`。
 *
 * 切版本只改「选中的下一条」，续写是把同一条回复接着写完——两者都不新建消息（续写不新建，
 * 只把原回复重新置为 pending），所以断言重点是**树的选中位**与**块有没有接在后面**。
 */
class ChatStoreVersionTest {

    @Test
    fun `切版本只改选中位且不动更新时间`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("旧回答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("一个问题")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val oldReply = store.session(id)!!.visibleMessages[1] as Message.Assistant
        source.events = textEvents("新回答")
        assertTrue(store.regenerateReply(id))
        store.awaitIdle()

        val before = store.session(id)!!
        val updatedAt = before.updatedAt
        val questionId = before.visibleMessages[0].id

        assertTrue(store.selectMessageVersion(id, oldReply.id))
        val switched = store.session(id)!!
        assertEquals(oldReply.id, (switched.visibleMessages[1] as Message.Assistant).id)
        assertEquals(oldReply.id, switched.message(questionId)!!.selectedChildId)
        assertEquals(updatedAt, switched.updatedAt, "翻版本不该把会话顶到列表最前面")

        // 保存是异步的：不 awaitIdle 就读服务端那份，读到的是上一次快照。
        store.awaitIdle()
        val written = ChatSession.from(fake.docs[id]!!)
        assertEquals(oldReply.id, (written.visibleMessages[1] as Message.Assistant).id, "选中位要落盘")
        assertEquals(0, written.versionGroups()[oldReply.id]!!.index, "回到第 1 个版本")
    }

    @Test
    fun `切版本拒绝不在当前路径上的兄弟与未知消息`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("原始回答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("原始提问")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val oldReply = store.session(id)!!.visibleMessages[1] as Message.Assistant

        // 编辑首条提问 → 旧提问与旧回答整棵退到非当前分支。
        source.events = textEvents("编辑后的回答")
        assertTrue(store.editMessage(id, store.session(id)!!.visibleMessages[0].id, "改过的问题"))
        store.awaitIdle()

        val saves = fake.saves.size
        assertFalse(store.selectMessageVersion(id, "不存在"), "未知消息原样返回")
        assertFalse(
            store.selectMessageVersion(id, oldReply.id),
            "旧回答的父节点已经不在当前路径上，不能跨分支切",
        )
        assertEquals(saves, fake.saves.size, "被拒的切换不该落盘")
    }

    @Test
    fun `续写沿用原回复的块与快照并把新内容接在后面`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = linearDoc(
            "s1",
            listOf(question("q1", "写点什么"), stoppedReply("a1", "写到一半")),
            title = "旧会话",
        )
        val source = FakeReplySource().apply { events = textEvents("，接着写") }
        val store = newStore(fake, source)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        assertTrue(store.continueReply("s1", "a1"), "被停止的回复应该可以续写")
        store.awaitIdle()

        // 请求：快照沿用原回复那一份，原回答作为 prefill 一起发。
        val body = source.bodies.single()
        assertEquals("disabled", (body["thinking"] as JsonObject).str("type"))
        val messages = (body["messages"] as JsonArray).map { it as JsonObject }
        assertEquals(listOf("latest_reminder", "user", "assistant"), messages.map { it.str("role") })
        assertEquals("2026-11-29,星期日,,App,中文", messages[0].str("content"), "续写不换快照")
        val prefill = (messages[2]["content"] as JsonArray).single() as JsonObject
        assertEquals("text", prefill.str("type"))
        assertEquals("写到一半", prefill.str("text"), "原正文要作为 prefill 发出去")

        val reply = store.session("s1")!!.messages.last() as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status)
        assertEquals("end_turn", reply.stopReason, "续写结束后要更新结束原因")
        assertEquals("写到一半，接着写", reply.text, "新块追加在原块之后")
        assertEquals(2, reply.blocks.size, "续写是新块，不是拼进旧块")
        assertEquals("2026-11-29,星期日,,App,中文", reply.latestReminder, "快照沿用原回复")
        assertEquals("a1", reply.id, "续写不新建消息")

        val written = ChatSession.from(fake.docs["s1"]!!).messages.last() as Message.Assistant
        assertEquals("写到一半，接着写", written.text, "续写结果要落盘")
    }

    @Test
    fun `续写沿用原回复的开关而不是当前设置`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = linearDoc(
            "s1",
            listOf(question("q1", "问题"), stoppedReply("a1", "半句话", thinking = true)),
            title = "旧会话",
        )
        val source = FakeReplySource().apply { events = textEvents("后半句") }
        // 当前设置是「关思考」，但原回复记录了「开」——续写要按原回复，否则上下文对不上。
        val store = newStore(fake, source, settingsOf(GenerationSettings()))
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        assertTrue(store.continueReply("s1", "a1"))
        store.awaitIdle()

        val body = source.bodies.single()
        assertEquals("enabled", (body["thinking"] as JsonObject).str("type"))
    }

    @Test
    fun `续写拒绝不可续写、不是最后一条与生成中`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertFalse(store.continueReply("没有这个会话", "a1"))

        store.sendMessage("第一问")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val done = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertFalse(store.continueReply(id, done.id), "正常结束的回答没有可续写的东西")

        source.events = textEvents("第二答")
        store.sendMessage("第二问")
        store.awaitIdle()
        val firstAnswer = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertFalse(store.continueReply(id, firstAnswer.id), "只续写最后一条")
        assertFalse(store.continueReply(id, "不存在"))

        // 生成中：最后一条还在写，不能续写（也不能把别的回复当目标）。
        source.events = textEvents("慢慢写")
        source.hold = CompletableDeferred()
        assertTrue(store.sendMessage("第三问"))
        awaitCondition { id in store.state.value.streaming }
        val streamingId = store.session(id)!!.visibleMessages.last().id
        assertFalse(store.continueReply(id, streamingId), "生成中不续写")
        assertEquals(6, store.session(id)!!.messages.size, "被拒的续写不能加消息")

        store.stopReply(id)
        store.awaitIdle()
    }

    private fun question(id: String, content: String): JsonElement = buildJsonObject {
        put("id", id)
        put("role", "user")
        put("content", content)
        put("createdAt", 1)
    }

    /** 被停止的回复：`prefix=true` 才能续写，`status=stopped` 才允许。 */
    private fun stoppedReply(
        id: String,
        text: String,
        thinking: Boolean = false,
    ): JsonElement = buildJsonObject {
        put("id", id)
        put("role", "assistant")
        put("createdAt", 2)
        put("model", "deepseek-flash")
        put("thinking", thinking)
        put("search", false)
        put("prefix", true)
        put("status", "stopped")
        put("latestReminder", "2026-11-29,星期日,,App,中文")
        put(
            "blocks",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    },
                ),
            ),
        )
    }
}
