package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.Ref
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
 * 编辑提问的语义，对应 `src/services/chat/store.ts` 的 `editMessage`。
 *
 * 与重新生成的区别：新提问挂在**旧提问的父节点**下，所以是「分支上的同级」而不是「回答的兄弟」；
 * 旧提问、旧回答和它们后面的整棵子树都必须留着，否则用户切回旧版本时上下文就断了。
 */
class ChatStoreEditTest {

    @Test
    fun `编辑首条提问变成新根分支且旧分支保留`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("原始回答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("原始问题"))
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val original = store.session(id)!!.visibleMessages
        val oldQuestion = original[0] as Message.User
        val oldAnswer = original[1] as Message.Assistant

        source.events = textEvents("编辑后的回答")
        assertTrue(store.editMessage(id, oldQuestion.id, "  改过的问题  "))
        store.awaitIdle()

        val session = store.session(id)!!
        assertEquals(4, session.messages.size, "旧问答 + 新问答，谁都不能被覆盖")
        val edited = session.visibleMessages[0] as Message.User
        assertEquals("改过的问题", edited.content, "编辑内容要去掉首尾空白")
        assertEquals(Ref.Null, edited.parent, "首条提问没有父节点，新版本就是新的根分支")
        assertEquals(Ref.Id(edited.id), session.root, "编辑首条提问就是换根")
        assertEquals(
            oldAnswer.id,
            session.messages.first { it.id == oldQuestion.id }.selectedChildId,
            "旧提问仍指向它自己的回答：切换根分支靠 rootMessageId，不动它的选中位",
        )
        assertEquals("原始回答", (session.messages.first { it.id == oldAnswer.id } as Message.Assistant).text)
        assertEquals(2, session.visibleMessages.size, "新分支只有一轮")
        assertEquals(edited.id, (session.visibleMessages[1] as Message.Assistant).parent.id)

        val versions = session.versionGroups()[edited.id]!!
        assertEquals(listOf(oldQuestion.id, edited.id), versions.ids, "两条提问互为版本")
        assertEquals(1, versions.index)

        // 切回旧版本等价于 Web 上点提问的 1/2：整棵树换回旧问题 + 旧回答。
        val back = session.selectVersion(oldQuestion.id)
        assertEquals(oldQuestion.id, (back.visibleMessages[0] as Message.User).id, "能切回旧提问")
        assertEquals("原始回答", (back.visibleMessages[1] as Message.Assistant).text)

        // 落盘那一份重开后同样是「新版本在前、旧版本还在」。
        val written = ChatSession.from(fake.docs[id]!!)
        assertEquals(4, written.messages.size)
        assertEquals("改过的问题", (written.visibleMessages[0] as Message.User).content)
        assertEquals(2, written.versionGroups()[edited.id]!!.ids.size)
    }

    @Test
    fun `编辑中间一条提问只带它之前的历史`() = runBlocking {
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
        val second = store.session(id)!!.visibleMessages[2] as Message.User
        val oldAnswerId = (store.session(id)!!.visibleMessages[3] as Message.Assistant).id

        source.events = textEvents("改问后的回答")
        assertTrue(store.editMessage(id, second.id, "改过的第二问"))
        store.awaitIdle()

        val messages = (source.bodies.last()["messages"] as JsonArray).map { it as JsonObject }
        assertEquals(
            listOf("latest_reminder", "user", "assistant", "user"),
            messages.map { it.str("role") },
            "只带被编辑提问之前的历史，旧提问与它的回答都不能进上下文",
        )
        assertEquals("第一问", messages[1].str("content"))
        assertEquals("改过的第二问", messages[3].str("content"))
        val session = store.session(id)!!
        assertEquals(6, session.messages.size, "旧提问与旧回答都留着")
        assertEquals(4, session.visibleMessages.size)
        assertEquals(
            "第二答",
            (session.messages.first { it.id == oldAnswerId } as Message.Assistant).text,
            "旧提问的回答仍在树上",
        )
    }

    @Test
    fun `编辑保留附件且允许只改文字为空`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = linearDoc(
            "s1",
            listOf(
                buildJsonObject {
                    put("id", "q1")
                    put("role", "user")
                    put("content", "这张图里是什么")
                    put(
                        "files",
                        JsonArray(
                            listOf(
                                buildJsonObject {
                                    put("id", "f1")
                                    put("serverId", "file-123")
                                    put("name", "图.png")
                                    put("size", 1234)
                                    put("isImage", true)
                                    put("mimeType", "image/png")
                                    put("futureField", "不能丢")
                                },
                            ),
                        ),
                    )
                    put("createdAt", 1)
                },
                buildJsonObject {
                    put("id", "a1")
                    put("role", "assistant")
                    put("createdAt", 2)
                    put("status", "done")
                    put("blocks", JsonArray(emptyList<JsonElement>()))
                },
            ),
        )
        val source = FakeReplySource().apply { events = textEvents("新回答") }
        val store = newStore(fake, source)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        assertTrue(store.editMessage("s1", "q1", "   "), "有附件的提问可以只改文字为空")
        store.awaitIdle()

        val session = store.session("s1")!!
        val edited = session.visibleMessages[0] as Message.User
        assertEquals("", edited.content)
        assertEquals(1, edited.files.size, "附件要跟着编辑走")
        assertEquals("file-123", edited.files[0].serverId)
        assertEquals("不能丢", (edited.files[0].json["futureField"] as? kotlinx.serialization.json.JsonPrimitive)?.content)
        assertEquals(4, session.messages.size, "旧提问与旧回答仍留着")
    }

    @Test
    fun `空白、非提问、找不到与生成中都拒绝编辑`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("答") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertFalse(store.editMessage("没有这个会话", "q", "x"))

        store.sendMessage("一个问题")
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val path = store.session(id)!!.visibleMessages
        val question = path[0] as Message.User
        val reply = path[1]

        assertFalse(store.editMessage(id, reply.id, "改回答"), "编辑的是提问，不是回答")
        assertFalse(store.editMessage(id, "不存在", "x"))
        assertFalse(store.editMessage(id, question.id, "   "), "没有附件时不能清空")
        assertEquals(2, store.session(id)!!.messages.size, "被拒的调用不能留下痕迹")

        source.hold = CompletableDeferred()
        source.events = textEvents("慢慢写")
        assertTrue(store.regenerateReply(id))
        awaitCondition { id in store.state.value.streaming }
        assertFalse(store.editMessage(id, question.id, "生成中改问题"), "生成中不给改")
        store.stopReply(id)
        store.awaitIdle()
        assertEquals(3, store.session(id)!!.messages.size)
    }
}
