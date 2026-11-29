package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
import com.elegantgx.deepseek.data.reply.GenerationSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 重新生成的语义，对应 `src/services/chat/store.ts` 的 `regenerateReply`。
 *
 * 这是第一处**往树上加兄弟**的动作：写错一个字段，用户就会看到「旧回答消失」或
 * 「Web 端 1/2 对不上」。所以断言集中在树的形状上，而不是「有回复回来了」。
 */
class ChatStoreRegenerateTest {

    @Test
    fun `重新生成在原问题下加兄弟版本且旧回答不动`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("第一答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("潮汐为什么涨落"))
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val first = store.session(id)!!.visibleMessages
        val question = first[0] as Message.User
        val old = first[1] as Message.Assistant
        assertEquals("", store.session(id)!!.title, "上一轮没有带标题")

        source.events = textEvents("第二答", title = "潮汐")
        assertTrue(store.regenerateReply(id))
        store.awaitIdle()

        val session = store.session(id)!!
        assertEquals(3, session.messages.size, "新版本是兄弟，不是覆盖旧回答")
        val fresh = session.messages.single { it.id != question.id && it.id != old.id }
            as Message.Assistant
        assertEquals("第二答", fresh.text)
        assertEquals(Ref.Id(question.id), fresh.parent, "新回复挂在同一个提问下")
        // 会话是不可变的：改完之后要重读，手里那个 question 还是改之前的快照。
        val questionAfter = session.messages.single { it.id == question.id }
        assertEquals(fresh.id, questionAfter.selectedChildId, "选中位要切到新版本")
        assertEquals("第一答", (session.messages.single { it.id == old.id } as Message.Assistant).text)
        assertEquals(fresh.id, (session.visibleMessages[1] as Message.Assistant).id, "当前路径看到新版本")
        assertEquals("潮汐", session.title, "会话没标题时，重新生成也要请求并采用自动标题")

        // 落盘的树重新打开后，可见路径仍是新版本，版本组里两个回答互为兄弟。
        val written = ChatSession.from(fake.docs[id]!!)
        assertEquals(3, written.messages.size)
        assertEquals("第二答", (written.visibleMessages[1] as Message.Assistant).text)
        val versions = written.versionGroups()[fresh.id]!!
        assertEquals(listOf(old.id, fresh.id), versions.ids, "同一提问下的两条回答是一组版本")
        assertEquals(1, versions.index, "当前选中的是第 2 个版本")
    }

    @Test
    fun `重新生成只把提问之前的问答放进上下文`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("第一答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("第一问")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        source.events = textEvents("第二答")
        store.sendMessage("第二问")
        store.awaitIdle()

        source.events = textEvents("第二问的另一个回答")
        assertTrue(store.regenerateReply(id))
        store.awaitIdle()

        val messages = (source.bodies.last()["messages"] as JsonArray).map { it as JsonObject }
        assertEquals(
            listOf("latest_reminder", "user", "assistant", "user"),
            messages.map { it.str("role") },
            "重新生成只带本轮提问之前的历史，不能把被替换的那个回答也塞进去",
        )
        assertEquals("第一问", messages[1].str("content"))
        assertEquals("第二问", messages[3].str("content"))
        assertEquals("第一答", ((messages[2]["content"] as JsonArray).single() as JsonObject).str("text"))
        assertEquals(5, store.session(id)!!.messages.size, "两轮 + 一个新版本")
        assertEquals(4, store.session(id)!!.visibleMessages.size, "可见路径不变长")
    }

    @Test
    fun `重新生成用当前开关而不是照抄旧回答`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("第一答") }
        val settings = settingsOf(GenerationSettings())
        val store = newStore(fake, source, settings)
        store.init()
        store.newChat()

        store.sendMessage("第一问")
        store.awaitIdle()
        val id = store.state.value.activeId!!

        settings.value = GenerationSettings(thinking = true, search = true)
        source.events = textEvents("开思考的回答")
        assertTrue(store.regenerateReply(id))
        store.awaitIdle()

        val body = source.bodies.last()
        assertEquals("enabled", (body["thinking"] as JsonObject).str("type"))
        val tools = (body["tools"] as JsonArray).map { (it as JsonObject).str("name") }
        assertEquals(listOf("deepseek_read_url", "deepseek_web_search"), tools)
        val fresh = store.session(id)!!.messages.last() as Message.Assistant
        assertEquals(true, fresh.thinking, "新回复要记下本轮开关")
        assertEquals(true, fresh.search)
        assertTrue(fresh.latestReminder!!.contains(",App,"), "每轮各取一次快照")
    }

    @Test
    fun `会话已有标题就不再请求标题`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("第一答", title = "潮汐") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("潮汐是什么")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        assertEquals("潮汐", store.session(id)!!.title)

        source.events = textEvents("第二答")
        assertTrue(store.regenerateReply(id))
        store.awaitIdle()

        assertFalse(source.bodies.last().containsKey("title"), "已有标题就不该再要一次")
        assertEquals("潮汐", store.session(id)!!.title, "标题不能被后来的回答改掉")
    }

    @Test
    fun `非回答、找不到的消息、空会话与生成中都拒绝重新生成`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertFalse(store.regenerateReply("没有这个会话"), "会话不在缓存里不能动手")

        store.sendMessage("一个问题")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val question = store.session(id)!!.visibleMessages[0]

        assertFalse(store.regenerateReply(id, question.id), "提问不是回答，不能在它下面加兄弟")
        assertFalse(store.regenerateReply(id, "不存在"), "找不到的消息不能猜")
        assertEquals(2, store.session(id)!!.messages.size, "被拒的调用不能留下半条消息")

        // 生成中再点一次：直接拒绝，不能出现两条同时进行的流。
        source.events = textEvents("慢慢写")
        source.hold = CompletableDeferred()
        assertTrue(store.regenerateReply(id))
        awaitCondition { id in store.state.value.streaming }
        assertFalse(store.regenerateReply(id), "生成中不排队")
        assertEquals(3, store.session(id)!!.messages.size)

        store.stopReply(id)
        store.awaitIdle()
        assertNull(store.session(id)!!.messages[2].selectedChildId)
    }

    @Test
    fun `空会话与只有提问的会话都拒绝`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["empty"] = doc("empty", messages = emptyList())
        fake.docs["asking"] = doc(
            "asking",
            messages = listOf(
                buildJsonObject {
                    put("id", "q1")
                    put("role", "user")
                    put("content", "只有提问，没有回答")
                    put("createdAt", 1)
                },
            ),
        )
        val store = newStore(fake)
        store.init()

        store.selectSession("empty")
        store.ensureSessionLoaded("empty").join()
        assertFalse(store.regenerateReply("empty"), "空会话没有可替换的回答")

        store.selectSession("asking")
        store.ensureSessionLoaded("asking").join()
        assertFalse(store.regenerateReply("asking"), "最后一条是提问时没有东西可重新生成")
        assertEquals(1, store.session("asking")!!.messages.size, "被拒的调用不能加占位回复")
    }
}
