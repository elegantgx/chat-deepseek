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
    fun `中间追加分支不破坏原分支，根分支追加会切换根节点`() {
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
        assertEquals(listOf("u1", "u1b", "a1b"), second.visibleMessages.map { it.id })
        assertIs<Message.Assistant>(second.message("a1"))
        val restored = second.selectVersion("a1")
        assertEquals(listOf("u1", "a1"), restored.visibleMessages.map { it.id })
        assertEquals(Ref.Id("u1"), restored.root)
        assertEquals(listOf("u1", "u1b", "a1b"), restored.selectVersion("u1b").visibleMessages.map { it.id })

        val fresh = restored.appendBranch(
            null,
            listOf(Message.user("u2", "另一条", 30), Message.assistant("a2", 40)),
        )
        assertEquals(Ref.Id("u2"), fresh.root)
        assertEquals(listOf("u2", "a2"), fresh.visibleMessages.map { it.id })
        assertEquals(6, fresh.messages.size)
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

        val toFirst = base.selectVersion("a1")
        assertEquals(listOf("u1", "a1", "u2", "a2"), toFirst.visibleMessages.map { it.id })

        assertEquals(toFirst.json, toFirst.selectVersion("u2b").json)

        assertEquals(toFirst.json, toFirst.selectVersion("missing").json)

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
