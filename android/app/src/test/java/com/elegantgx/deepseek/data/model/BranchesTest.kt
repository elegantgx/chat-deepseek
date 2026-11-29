package com.elegantgx.deepseek.data.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 分支算法必须与 `src/services/chat/branches.ts` 逐条对齐：同一份会话在 Web 与 Android 之间来回切换、
 * 各存一次，都不能出现「多出一条根分支」「切版本切丢后续对话」「版本序号错位」。
 */
class BranchesTest {

    private val json = Json

    @Test
    fun `线性会话规范化成单分支`() {
        val linear = linear(listOf(Message.user("u1", "问题", 10), Message.assistant("a1", 20)))

        assertEquals(Ref.Absent, linear.root)
        assertEquals(listOf("u1", "a1"), linear.visibleMessages.map { it.id })

        val branched = linear.normalized()

        assertEquals(Ref.Id("u1"), branched.root)
        assertEquals(Ref.Null, branched.messages[0].parent)
        assertEquals("a1", branched.messages[0].selectedChildId)
        assertEquals(Ref.Id("u1"), branched.messages[1].parent)
        assertNull(branched.messages[1].selectedChildId)
        assertEquals(listOf("u1", "a1"), branched.visibleMessages.map { it.id })

        // 已经是分支树时不能再改一次。
        assertEquals(branched.json, branched.normalized().json)
    }

    @Test
    fun `空会话规范化为空树`() {
        val empty = linear(emptyList()).normalized()
        assertEquals(Ref.Null, empty.root)
        assertTrue(empty.messages.isEmpty())
        assertTrue(empty.visibleMessages.isEmpty())
    }

    @Test
    fun `显式空根表示空树`() {
        val session = ChatSession.from(
            json.parseToJsonElement(
                """{"id":"s","title":"","createdAt":1,"updatedAt":1,"rootMessageId":null,
                   "messages":[{"id":"u1","role":"user","content":"q","files":[],"createdAt":1}]}""",
            ).jsonObject,
        )
        assertEquals(Ref.Null, session.root)
        // 保留所有消息（不删数据），但当前可见路径为空，与 Web 端一致。
        assertEquals(1, session.messages.size)
        assertTrue(session.visibleMessages.isEmpty())
        assertEquals(session.json, session.normalized().json)
    }

    @Test
    fun `在中间追加分支不破坏原分支`() {
        val base = ChatSession.empty("s", "t", 1).appendBranch(
            null,
            listOf(Message.user("u1", "问题", 10), Message.assistant("a1", 20)),
        )
        val second = base.appendBranch(
            "u1",
            listOf(Message.user("u1b", "换个问法", 30), Message.assistant("a1b", 40)),
        )

        assertEquals(listOf("u1", "a1", "u1b", "a1b"), second.messages.map { it.id })
        assertEquals("u1b", second.message("u1")?.selectedChildId)
        assertEquals("a1b", second.message("u1b")?.selectedChildId)
        assertEquals(listOf("u1", "u1b", "a1b"), second.visibleMessages.map { it.id })
        // 旧分支原样还在，仍可从 Web 端切回去。
        assertIs<Message.Assistant>(second.message("a1"))

        val restored = second.selectVersion("a1")
        assertEquals(listOf("u1", "a1"), restored.visibleMessages.map { it.id })
        assertEquals(Ref.Id("u1"), restored.root)

        val again = restored.selectVersion("u1b")
        assertEquals(listOf("u1", "u1b", "a1b"), again.visibleMessages.map { it.id })
    }

    @Test
    fun `追加根分支会切换根节点`() {
        val base = ChatSession.empty("s", "t", 1).appendBranch(
            null,
            listOf(Message.user("u1", "问题", 10), Message.assistant("a1", 20)),
        )
        val fresh = base.appendBranch(
            null,
            listOf(Message.user("u2", "另一条", 30), Message.assistant("a2", 40)),
        )

        assertEquals(Ref.Id("u2"), fresh.root)
        assertEquals(listOf("u2", "a2"), fresh.visibleMessages.map { it.id })
        assertEquals(4, fresh.messages.size)
        // 旧根分支的消息没被删，只是不再被选中。
        assertEquals(Ref.Null, fresh.message("u1")?.parent)
    }

    @Test
    fun `只允许切当前路径上节点的兄弟版本`() {
        val base = ChatSession.empty("s", "t", 1)
            .appendBranch(null, listOf(Message.user("u1", "问", 10), Message.assistant("a1", 20)))
            .appendBranch("a1", listOf(Message.user("u2", "追问", 30), Message.assistant("a2", 40)))
            .appendBranch("u1", listOf(Message.user("u1b", "改问", 50), Message.assistant("a1b", 60)))
            .appendBranch("a1b", listOf(Message.user("u2b", "另一条追问", 70), Message.assistant("a2b", 80)))

        assertEquals(listOf("u1", "u1b", "a1b", "u2b", "a2b"), base.visibleMessages.map { it.id })

        // a1 与 u1b 是兄弟，切回去会带上 a1 自己选中的后续分支。
        val toFirst = base.selectVersion("a1")
        assertEquals(listOf("u1", "a1", "u2", "a2"), toFirst.visibleMessages.map { it.id })

        // u2b 的父节点 a1b 已经不在当前路径上，不能直接切过去（否则树会断链）。
        assertEquals(toFirst.json, toFirst.selectVersion("u2b").json)

        // 不存在的消息同样不动。
        assertEquals(toFirst.json, toFirst.selectVersion("missing").json)

        // 从 a1 分支切回 u1b 分支，后续对话完整恢复。
        assertEquals(listOf("u1", "u1b", "a1b", "u2b", "a2b"), toFirst.selectVersion("u1b").visibleMessages.map { it.id })
    }

    @Test
    fun `版本分组按父节点归并`() {
        val base = ChatSession.empty("s", "t", 1)
            .appendBranch(null, listOf(Message.user("u1", "问", 10), Message.assistant("a1", 20)))
            .appendBranch("u1", listOf(Message.user("u1b", "改问", 30), Message.assistant("a1b", 40)))

        val groups = base.versionGroups()
        assertEquals(Versions(listOf("u1"), 0), groups["u1"])
        assertEquals(Versions(listOf("a1", "u1b"), 0), groups["a1"])
        assertEquals(Versions(listOf("a1", "u1b"), 1), groups["u1b"])
        assertEquals(Versions(listOf("a1b"), 0), groups["a1b"])

        // 线性会话里每条消息自成一组，不能把相邻消息当成版本。
        val linear = linear(listOf(Message.user("x1", "a", 1), Message.assistant("x2", 2)))
        assertEquals(Versions(listOf("x1"), 0), linear.versionGroups()["x1"])
        assertEquals(Versions(listOf("x2"), 0), linear.versionGroups()["x2"])
    }

    @Test
    fun `分支操作保留未知键`() {
        val original = json.parseToJsonElement(
            """{"id":"s","title":"t","createdAt":1,"updatedAt":1,"futureSessionKey":{"a":1},
               "messages":[
                 {"id":"u1","role":"user","content":"问","files":[],"createdAt":10,"futureMessageKey":"keep"},
                 {"id":"a1","role":"assistant","createdAt":20,"status":"done","prefix":true,"blocks":[],"futureReplyKey":true}
               ]}""",
        ).jsonObject

        val next = ChatSession.from(original)
            .appendBranch("u1", listOf(Message.user("u1b", "改问", 30), Message.assistant("a1b", 40)))

        val saved = json.parseToJsonElement(next.json.toString()).jsonObject
        assertEquals(JsonPrimitive(1), saved["futureSessionKey"]!!.jsonObject["a"])
        assertEquals(
            "keep",
            saved["messages"]!!.jsonArray[0].jsonObject["futureMessageKey"]!!.jsonPrimitive.content,
        )
        assertEquals(
            true,
            saved["messages"]!!.jsonArray[1].jsonObject["futureReplyKey"]!!.jsonPrimitive.content.toBoolean(),
        )
        assertEquals(JsonNull, saved["messages"]!!.jsonArray[0].jsonObject["parentId"])
        assertEquals(
            "u1b",
            saved["messages"]!!.jsonArray[0].jsonObject["selectedChildId"]!!.jsonPrimitive.content,
        )
    }

    private fun linear(messages: List<Message>): ChatSession = ChatSession.from(
        json.parseToJsonElement("""{"id":"s","title":"t","createdAt":1,"updatedAt":1,"messages":[]}""").jsonObject,
    ).withMessages(messages)
}
