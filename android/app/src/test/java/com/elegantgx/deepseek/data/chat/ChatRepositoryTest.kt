package com.elegantgx.deepseek.data.chat

import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.support.MockServerRule
import com.elegantgx.deepseek.support.jsonBody
import com.elegantgx.deepseek.support.jsonResponse
import com.elegantgx.deepseek.support.loggedInApi
import com.elegantgx.deepseek.support.sessionsPayload
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatRepositoryTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server
    private val json = Json

    @Test(timeout = 15_000)
    fun `创建提交整份会话并记下版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val api = server.loggedInApi()
        val repo = ChatRepository(api)
        server.enqueue(jsonResponse(201, stored(doc, 1)))

        assertEquals(1, repo.create(doc))

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/chats", request.path)
        val body = request.jsonBody()
        assertEquals(doc.json, body["session"]?.jsonObject, "POST 的 session 必须原样提交")
        assertNull(body["version"], "创建不带版本，版本由服务端从 1 起")
    }

    @Test(timeout = 15_000)
    fun `已有版本时保存走 PUT 并带上版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        repo.create(doc)
        server.takeRequest(2, TimeUnit.SECONDS)

        assertEquals(2, repo.save(doc))

        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/chats/s1", put.path)
        assertEquals(1, put.jsonBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    @Test(timeout = 15_000)
    fun `首次保存撞 409 时重读版本再更新`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(jsonResponse(409, """{"error":{"code":"version_conflict","message":"已存在"}}"""))
        server.enqueue(jsonResponse(200, stored(doc, 3)))
        server.enqueue(jsonResponse(200, stored(doc, 4)))

        assertEquals(4, repo.save(doc))

        val post = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", post.method)
        val get = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", get.method)
        assertEquals("/api/v1/chats/s1", get.path)
        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", put.method)
        assertEquals(3, put.jsonBody()["version"]?.jsonPrimitive?.content?.toInt(), "要用重读到的版本")
    }

    @Test(timeout = 15_000)
    fun `版本冲突抛出且不污染版本簿`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val api = server.loggedInApi()
        val repo = ChatRepository(api)
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(409, """{"error":{"code":"version_conflict","message":"已更新"}}"""))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        repo.create(doc)

        server.takeRequest(2, TimeUnit.SECONDS)

        val conflict = runCatching { repo.update(doc, 1) }.exceptionOrNull()
        assertTrue(conflict is ApiException && conflict.isConflict, "409 必须归一成版本冲突：$conflict")

        repo.save(doc)
        val retry = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", retry.method)
        assertEquals(1, retry.jsonBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    @Test(timeout = 15_000)
    fun `改名先读最新版本再整包写回`() = runBlocking {
        val web = json.parseToJsonElement(WEB_SESSION).jsonObject
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":5}"""))
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":6}"""))

        assertTrue(repo.rename("0b6f-web", "新标题", 2_000))

        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val body = put.jsonBody()
        assertEquals(5, body["version"]?.jsonPrimitive?.content?.toInt())
        val session = body["session"]!!.jsonObject
        assertEquals("新标题", session["title"]?.jsonPrimitive?.content)
        assertEquals(2_000, session["updatedAt"]?.jsonPrimitive?.content?.toLong())
        assertEquals(web["messages"], session["messages"])
        assertEquals(web["x-keep"], session["x-keep"])
    }

    @Test(timeout = 15_000)
    fun `会话不存在时 get 返回 null、rename 返回 false`() = runBlocking {
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(jsonResponse(404, """{"error":{"code":"chat_not_found","message":"会话不存在"}}"""))
        assertNull(repo.get("missing"))

        server.enqueue(jsonResponse(404, """{"error":{"code":"chat_not_found","message":"会话不存在"}}"""))
        assertFalse(repo.rename("gone", "t", 1))
    }

    @Test(timeout = 15_000)
    fun `删除时 404 视为已删除`() = runBlocking {
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(MockResponse().setResponseCode(404))

        repo.delete("gone")

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/chats/gone", request.path)
    }

    @Test(timeout = 15_000)
    fun `导入提交 sessions 数组并把本地版本重置为 1`() = runBlocking {
        val first = SessionDoc.empty("s1", "一", 1000)
        val second = SessionDoc.empty("s2", "二", 2000)
        val payload = sessionsPayload(first, second)
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(MockResponse().setResponseCode(204))

        repo.importAll(payload)

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/import", request.path)
        assertEquals(payload.byteLength.toString(), request.getHeader("Content-Length"))
        val sessions = request.jsonBody()["sessions"]!!.jsonArray
        assertEquals(listOf("s1", "s2"), sessions.map { it.jsonObject["id"]!!.jsonPrimitive.content })

        // 版本已按 payload.sessionIds 记成 1：下一次保存直接 PUT，不用先 GET。
        server.enqueue(jsonResponse(200, stored(first, 2)))
        assertEquals(2, repo.save(first))
        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/chats/s1", put.path)
        assertEquals(1, put.jsonBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    @Test(timeout = 15_000)
    fun `并发保存被串行化，第二次用递增后的版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(server.loggedInApi())
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        server.enqueue(jsonResponse(200, stored(doc, 3)))
        repo.create(doc)
        server.takeRequest(2, TimeUnit.SECONDS)

        listOf(async { repo.save(doc) }, async { repo.save(doc) }).awaitAll()

        val first = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val second = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals(1, first.jsonBody()["version"]?.jsonPrimitive?.content?.toInt())
        assertEquals(2, second.jsonBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    private fun stored(doc: SessionDoc, version: Long): String =
        """{"session":${doc.json},"version":$version}"""

    private companion object {

                const val WEB_SESSION = """
{
  "id": "web-1",
  "title": "网页建的会话",
  "createdAt": 1700000000000,
  "updatedAt": 1700000001000,
  "rootMessageId": "m1",
  "messages": [
    {
      "id": "m1",
      "role": "assistant",
      "createdAt": 1700000000100,
      "parentId": null,
      "blocks": [{"type": "text", "text": "你好", "futureField": 1}],
      "unknownMessageKey": "trace"
    }
  ],
  "x-keep": {"a": 1}
}
"""
    }
}
