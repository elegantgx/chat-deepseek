package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.stream.ContentBlock
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 发送 + 流式生成的语义，对应 `src/services/chat/store.ts` 的 `sendMessage`/`streamReply`。
 *
 * 这里验的是**状态层自己的行为**：什么时候落盘、迟到的标题算不算、停止后还能不能写、
 * 删除与收尾谁先谁后。服务端认不认我们拼的请求体，由真机 K 段回答，这里不冒充。
 */
class ChatStoreStreamTest {

    @Test
    fun `发送后立刻挂上提问与占位回复并发出请求`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { startGate = CompletableDeferred() }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("  你好  "))
        val id = store.state.value.activeId ?: error("没有当前会话")
        awaitCondition { source.bodies.isNotEmpty() }

        val messages = store.session(id)!!.visibleMessages
        assertEquals(2, messages.size)
        assertEquals("你好", (messages[0] as Message.User).content, "提交前要去掉首尾空白")
        val reply = messages[1] as Message.Assistant
        assertEquals(ReplyStatus.PENDING, reply.status, "请求还没回来时是 pending")
        assertNotNull(reply.latestReminder, "请求发出前就要挂上本轮快照")
        assertTrue(id in store.state.value.streaming)
        assertTrue(store.state.value.sessions.any { it.id == id }, "新会话要立刻进列表")

        val body = source.bodies.single()
        assertEquals("deepseek-flash", body.str("model"))
        assertEquals("该助手为DeepSeek，由深度求索公司创造。", body.str("system"))
        assertEquals("disabled", (body["thinking"] as JsonObject).str("type"))
        assertEquals("high", (body["safety_check"] as JsonObject).str("level"))
        assertEquals(1, (body["tools"] as JsonArray).size, "搜索关闭时只有读链接")
        assertTrue(body.containsKey("title"), "新会话没有标题，要请求自动标题")
        assertEquals(
            listOf("latest_reminder", "user"),
            (body["messages"] as JsonArray).map { (it as JsonObject).str("role") },
            "第一轮是快照 + 本轮提问",
        )

        store.stopReply(id)
        store.awaitIdle()
    }

    @Test
    fun `流式增量写进回复且只在开始与收尾落盘`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = textEvents("海", "洋", title = "潮汐")
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("潮汐是什么"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val session = store.session(id)!!
        val reply = session.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status)
        assertEquals("海洋", reply.text)
        assertEquals("end_turn", reply.stopReason)
        assertEquals("潮汐", session.title, "正常结束且会话无标题时采用服务端标题")
        assertEquals("潮汐", store.state.value.sessions.single().title, "列表元数据要同步更新")
        assertFalse(id in store.state.value.streaming)

        // 发送时一次、拿到快照后一次、收尾一次；中间的增量不落盘。
        assertEquals(3, fake.saves.size, "流式增量不该逐个整包保存")
        val written = ChatSession.from(fake.saves.last())
        assertEquals(ReplyStatus.DONE, (written.visibleMessages[1] as Message.Assistant).status)
    }

    @Test
    fun `非正常结束不取标题`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = textEvents("不用", title = "不该用", stop = StopReason.TOOL_USE)
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("试试")
        store.awaitIdle()

        val session = store.session(store.state.value.activeId!!)!!
        assertEquals("", session.title, "工具往返的轮次不能拿标题")
        assertEquals(ReplyStatus.DONE, (session.visibleMessages[1] as Message.Assistant).status)
    }

    @Test
    fun `手动改名后到达的标题被忽略`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            startGate = CompletableDeferred()
            events = textEvents("回答", title = "服务端标题")
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("问题")
        val id = store.state.value.activeId!!
        awaitCondition { source.bodies.isNotEmpty() }
        store.renameSession(id, "我自己起的")

        source.startGate?.complete(Unit)
        store.awaitIdle()

        assertEquals("我自己起的", store.session(id)!!.title)
        assertEquals("我自己起的", store.state.value.sessions.single().title)
    }

    @Test
    fun `停止生成按 stopped 收尾并落盘`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = textEvents("写到一半")
            hold = CompletableDeferred()
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("写点什么")
        val id = store.state.value.activeId!!
        store.awaitState { (it.sessionCache[id]?.visibleMessages?.lastOrNull() as? Message.Assistant)?.text == "写到一半" }

        store.stopReply(id)
        store.awaitIdle()

        val reply = store.session(id)!!.visibleMessages.last() as Message.Assistant
        assertEquals(ReplyStatus.STOPPED, reply.status)
        assertEquals("写到一半", reply.text, "已经收到的正文要留下")
        assertFalse(id in store.state.value.streaming)
        val written = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertEquals(ReplyStatus.STOPPED, written.status, "停止要落盘")
    }

    @Test
    fun `生成中删除先停流且删除后不再写回`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = textEvents("正在写")
            hold = CompletableDeferred()
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("会被删掉的问题")
        val id = store.state.value.activeId!!
        store.awaitState { (it.sessionCache[id]?.visibleMessages?.lastOrNull() as? Message.Assistant)?.text == "正在写" }

        assertTrue(store.removeSession(id))
        assertNull(store.session(id))
        assertNull(store.state.value.activeId, "删掉当前会话要回到欢迎页")
        assertFalse(id in store.state.value.streaming, "删除后不能还标着生成中")
        assertTrue(fake.deletedIds.contains(id))
        assertTrue(fake.savedAfterDelete.isEmpty(), "删除之后的收尾保存会把已删会话写活")
    }

    @Test
    fun `网络错误归网络且不带状态码`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { failure = ApiException(0, "network", "连不上服务器") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("在吗")
        store.awaitIdle()

        val reply = store.session(store.state.value.activeId!!)!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.ERROR, reply.status)
        assertEquals("network", reply.error!!.kind)
        assertNull(reply.error!!.status)
        assertEquals("连不上服务器", reply.error!!.message)
    }

    @Test
    fun `HTTP 错误归 http 并保留状态码`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { failure = ApiException(401, "unauthorized", "请先登录") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("在吗")
        store.awaitIdle()

        val error = (store.session(store.state.value.activeId!!)!!.visibleMessages[1] as Message.Assistant).error!!
        assertEquals("http", error.kind)
        assertEquals(401, error.status)
        assertEquals("请先登录", error.message)
    }

    @Test
    fun `中断但已有结束原因时按正常结束`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = listOf(
                StreamEvent.BlockStart(0, ContentBlock.Text("", emptyList())),
                StreamEvent.BlockDelta(0, Delta.Text("完整回答")),
                StreamEvent.MessageDelta(StopReason.END_TURN, null, null),
            )
            failure = ApiException(0, "interrupted", "")
        }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        store.sendMessage("一个问题")
        store.awaitIdle()

        val reply = store.session(store.state.value.activeId!!)!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status, "只差 message_stop 的流按正常结束")
        assertNull(reply.error)
        assertEquals("完整回答", reply.text)
    }

    @Test
    fun `思考与搜索开关进入请求体并记在回复上`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { startGate = CompletableDeferred() }
        val store = newStore(
            fake,
            source,
            settings = GenerationSettings(thinking = true, search = true, locale = "en-US"),
        )
        store.init()
        store.newChat()

        store.sendMessage("hi")
        awaitCondition { source.bodies.isNotEmpty() }

        val body = source.bodies.single()
        assertEquals("enabled", (body["thinking"] as JsonObject).str("type"))
        val tools = (body["tools"] as JsonArray).map { (it as JsonObject).str("name") }
        assertEquals(listOf("deepseek_read_url", "deepseek_web_search"), tools)
        val reply = store.session(store.state.value.activeId!!)!!.visibleMessages[1] as Message.Assistant
        assertEquals(true, reply.thinking, "回复要记下本轮思考开关")
        assertEquals(true, reply.search)
        assertTrue(reply.latestReminder!!.contains(",App,English"), "平台槽与语言要跟着 locale 走")

        store.stopReply(store.state.value.activeId!!)
        store.awaitIdle()
    }

    @Test
    fun `第二轮把上一轮的问答成对放进上下文`() = runBlocking {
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

        assertEquals(2, source.bodies.size)
        val messages = (source.bodies[1]["messages"] as JsonArray).map { it as JsonObject }
        assertEquals(
            listOf("latest_reminder", "user", "assistant", "user"),
            messages.map { it.str("role") },
            "历史问答成对进上下文，快照只留一份",
        )
        assertEquals("第一问", messages[1].str("content"))
        assertEquals("第二问", messages[3].str("content"))
        val assistant = messages[2]["content"] as JsonArray
        assertEquals("第一答", ((assistant.single() as JsonObject).str("text")))
        assertEquals(4, store.session(id)!!.visibleMessages.size)
    }

    @Test
    fun `空内容、未加载完、生成中都拒绝提交`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { hold = CompletableDeferred() }
        val store = newStore(fake, source)

        assertFalse(store.sendMessage("还没加载完"), "列表没加载完不能发")
        store.init()
        store.newChat()
        assertFalse(store.sendMessage("   "), "空白内容不能发")

        assertTrue(store.sendMessage("第一条"))
        val id = store.state.value.activeId!!
        assertFalse(store.sendMessage("第二条"), "生成中不排队，直接拒绝")

        store.stopReply(id)
        store.awaitIdle()
        assertEquals(2, store.session(id)!!.visibleMessages.size, "被拒的提交不能留下半条消息")
    }

    private fun textEvents(
        vararg parts: String,
        title: String? = null,
        stop: StopReason = StopReason.END_TURN,
    ): List<StreamEvent> {
        val events = mutableListOf<StreamEvent>(
            StreamEvent.BlockStart(0, ContentBlock.Text("", emptyList())),
        )
        parts.forEach { events += StreamEvent.BlockDelta(0, Delta.Text(it)) }
        events += StreamEvent.BlockStop(0)
        events += StreamEvent.MessageDelta(stop, null, null, title)
        events += StreamEvent.MessageStop
        return events
    }

    private suspend fun awaitCondition(predicate: () -> Boolean) {
        withTimeout(5_000) {
            while (!predicate()) {
                delay(1)
            }
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}
