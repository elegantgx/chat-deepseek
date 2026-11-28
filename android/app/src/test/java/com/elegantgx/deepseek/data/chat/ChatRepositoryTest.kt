package com.elegantgx.deepseek.data.chat

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.ServerTarget
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 会话 CRUD 的语义照 `src/services/chat/db.ts`：版本只在内存、同一会话串行、
 * 409 不静默覆盖、创建撞 409 时重读后按更新走。
 *
 * 还有一条更重要的：**整包往返不能丢字段**。`PUT` 是替换不是合并，Kotlin 不认识的消息字段
 * 一旦被解析再序列化就会消失，而数据是 Web 与 Android 双向共用的。第 7 个用例拿一份
 * Web 会写出来的会话做对照。
 */
class ChatRepositoryTest {

    private val server = MockWebServer()
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test(timeout = 15_000)
    fun `列表映射成摘要`() = runBlocking {
        val api = loggedIn()
        server.enqueue(jsonResponse(200, """{"chats":[{"id":"s1","title":"昨天","createdAt":1,"updatedAt":2}]}"""))

        val list = ChatRepository(api).list()

        assertEquals(1, list.size)
        assertEquals(ChatSummary("s1", "昨天", 1, 2), list.single())
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", request.method)
        assertEquals("/api/v1/chats", request.path)
    }

    @Test(timeout = 15_000)
    fun `创建提交整份会话并记下版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val api = loggedIn()
        val repo = ChatRepository(api)
        server.enqueue(jsonResponse(201, stored(doc, 1)))

        assertEquals(1, repo.create(doc))

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", request.method)
        assertEquals("/api/v1/chats", request.path)
        val body = request.bodyBody()
        assertEquals(doc.json, body["session"]?.jsonObject, "POST 的 session 必须原样提交")
        assertNull(body["version"], "创建不带版本，版本由服务端从 1 起")
    }

    @Test(timeout = 15_000)
    fun `已有版本时保存走 PUT 并带上版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        repo.create(doc)
        server.takeRequest(2, TimeUnit.SECONDS)

        assertEquals(2, repo.save(doc))

        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/chats/s1", put.path)
        assertEquals(1, put.bodyBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    @Test(timeout = 15_000)
    fun `首次保存撞 409 时重读版本再更新`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(loggedIn())
        // POST 409：上一次创建其实已经成功，只是响应丢了。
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
        assertEquals(3, put.bodyBody()["version"]?.jsonPrimitive?.content?.toInt(), "要用重读到的版本")
    }

    @Test(timeout = 15_000)
    fun `版本冲突抛出且不污染版本簿`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val api = loggedIn()
        val repo = ChatRepository(api)
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(409, """{"error":{"code":"version_conflict","message":"已更新"}}"""))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        repo.create(doc)

        server.takeRequest(2, TimeUnit.SECONDS)

        val conflict = runCatching { repo.update(doc, 1) }.exceptionOrNull()
        assertTrue(conflict is ApiException && conflict.isConflict, "409 必须归一成版本冲突：$conflict")

        // 冲突后不该拿服务端的新版本冒充已保存：下一次仍然用 1，由上层决定先 get 再合并。
        repo.save(doc)
        val retry = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("PUT", retry.method)
        assertEquals(1, retry.bodyBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    @Test(timeout = 15_000)
    fun `会话不存在时 get 返回 null`() = runBlocking {
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(404, """{"error":{"code":"chat_not_found","message":"会话不存在"}}"""))

        assertNull(repo.get("missing"))
    }

    @Test(timeout = 15_000)
    fun `整包往返保留未建模的字段`() = runBlocking {
        val web = json.parseToJsonElement(WEB_SESSION).jsonObject
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":7}"""))
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":8}"""))

        val loaded = assertNotNull(repo.get("0b6f-web"))
        assertEquals(web, loaded.json, "读出来不能丢任何键")

        repo.save(loaded)
        val get = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", get.method)
        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val body = put.bodyBody()
        assertEquals(web, body["session"]?.jsonObject, "写回去必须还是同一份 JSON")
        assertEquals(7, body["version"]?.jsonPrimitive?.content?.toInt(), "按 GET 拿到的版本更新")
    }

    @Test(timeout = 15_000)
    fun `改名先读最新版本再整包写回`() = runBlocking {
        val web = json.parseToJsonElement(WEB_SESSION).jsonObject
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":5}"""))
        server.enqueue(jsonResponse(200, """{"session":$WEB_SESSION,"version":6}"""))

        assertTrue(repo.rename("0b6f-web", "新标题", 2_000))

        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val put = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val body = put.bodyBody()
        assertEquals(5, body["version"]?.jsonPrimitive?.content?.toInt())
        val session = body["session"]!!.jsonObject
        assertEquals("新标题", session["title"]?.jsonPrimitive?.content)
        assertEquals(2_000, session["updatedAt"]?.jsonPrimitive?.content?.toLong())
        // 只动这两项，消息与未知键保持不变。
        assertEquals(web["messages"], session["messages"])
        assertEquals(web["x-keep"], session["x-keep"])
    }

    @Test(timeout = 15_000)
    fun `改名时会话已不存在返回 false`() = runBlocking {
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(404, """{"error":{"code":"chat_not_found","message":"会话不存在"}}"""))

        assertFalse(repo.rename("gone", "t", 1))
    }

    @Test(timeout = 15_000)
    fun `删除时 404 视为已删除`() = runBlocking {
        val repo = ChatRepository(loggedIn())
        server.enqueue(MockResponse().setResponseCode(404))

        repo.delete("gone")

        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/chats/gone", request.path)
    }

    @Test(timeout = 15_000)
    fun `并发保存被串行化，第二次用递增后的版本`() = runBlocking {
        val doc = SessionDoc.empty("s1", "新对话", 1000)
        val repo = ChatRepository(loggedIn())
        server.enqueue(jsonResponse(201, stored(doc, 1)))
        server.enqueue(jsonResponse(200, stored(doc, 2)))
        server.enqueue(jsonResponse(200, stored(doc, 3)))
        repo.create(doc)
        server.takeRequest(2, TimeUnit.SECONDS)

        listOf(async { repo.save(doc) }, async { repo.save(doc) }).awaitAll()

        val first = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val second = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals(1, first.bodyBody()["version"]?.jsonPrimitive?.content?.toInt())
        assertEquals(2, second.bodyBody()["version"]?.jsonPrimitive?.content?.toInt())
    }

    /** 登录一次把 CSRF 放进内存，后面的请求就不会各自先打一发 `/auth/me`，断言里好数请求。 */
    private suspend fun loggedIn(): ApiClient {
        server.enqueue(
            jsonResponse(
                200,
                """{"user":{"id":"u1","username":"owner"},"csrf":"csrf-1","expiresAt":9}""",
            ),
        )
        val api = ApiClient(
            target = ServerTarget.Remote(server.url("/").toString().trimEnd('/')),
            http = OkHttpClient(),
            cookies = CookieJar.NO_COOKIES,
        )
        api.login("owner", "pw")
        // 把登录请求本身取走，后面的断言才能从业务请求开始数。
        server.takeRequest(2, TimeUnit.SECONDS)
        return api
    }

    private fun stored(doc: SessionDoc, version: Long): String =
        """{"session":${doc.json},"version":$version}"""

    private fun jsonResponse(code: Int, body: String): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun RecordedRequest.bodyBody(): JsonObject =
        json.parseToJsonElement(body.readUtf8()).jsonObject

    private companion object {

        /**
         * 一份 Web 端会写出来的会话：含分支字段、思考/文本块、引用、用量与一个没人认识的键。
         * 用途是证明「不认识的字段会被原样带回去」，所以 `x-keep` 与 `unknownBlockField` 是故意的。
         */
        const val WEB_SESSION = """
{
  "id": "0b6f-web",
  "title": "网页建的会话",
  "createdAt": 1700000000000,
  "updatedAt": 1700000001000,
  "rootMessageId": "m1",
  "messages": [
    {
      "id": "m1",
      "role": "user",
      "content": "你好",
      "files": [
        {
          "id": "f1",
          "serverId": null,
          "name": "a.png",
          "size": 12,
          "isImage": true,
          "mimeType": "image/png"
        }
      ],
      "createdAt": 1700000000000,
      "parentId": null,
      "selectedChildId": "m2"
    },
    {
      "id": "m2",
      "role": "assistant",
      "createdAt": 1700000000500,
      "model": "deepseek-flash",
      "thinking": false,
      "search": false,
      "prefix": true,
      "status": "done",
      "parentId": "m1",
      "blocks": [
        {
          "type": "text",
          "text": "你好",
          "citations": [
            {"url": "https://example.com/a", "title": "示例", "cited_text": "示例正文"}
          ]
        },
        {"type": "thinking", "thinking": "想想", "signature": "sig", "startedAt": 1, "endedAt": 2},
        {"type": "web_search_tool_result", "tool_use_id": "t1", "content": [], "unknownBlockField": 1}
      ],
      "stopReason": "end_turn",
      "stopDetails": {"type": "end_turn", "futureField": true},
      "usage": {
        "inputTokens": 3,
        "cacheCreationInputTokens": 0,
        "cacheReadInputTokens": 0,
        "outputTokens": 2
      }
    }
  ],
  "x-keep": {"a": 1, "b": [1, 2, 3]}
}
"""
    }
}
