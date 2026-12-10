package com.elegantgx.deepseek.data.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MessageModelTest {

    private val json = Json

    @Test
    fun `读一遍不改任何键`() {
        val original = fixture()
        val session = ChatSession.from(original)

        session.messages.forEach { message ->
            message.id
            message.parent
            message.selectedChildId
            if (message is Message.Assistant) {
                message.blocks.forEach { it.type }
                message.usage?.inputTokens
            }
        }

        assertEquals(original, session.json)
        assertEquals(original, session.doc.json)
    }

    @Test
    fun `改标题保留会话级未知键`() {
        val renamed = ChatSession.from(fixture()).withTitle("改名后")

        assertEquals("改名后", renamed.title)
        assertEquals(fixture()["schemaHint"], renamed.json["schemaHint"])
        assertEquals("u1", renamed.json["rootMessageId"]?.jsonPrimitive?.content)
        assertEquals(5, renamed.messages.size)
    }

    @Test
    fun `改消息内容保留消息级与块级未知键`() {
        val session = ChatSession.from(fixture())
        val reply = assertIs<Message.Assistant>(session.messages[1])
        val blocks = reply.blocks
        val text = assertIs<Block.Text>(blocks[1])

        val edited = reply.withBlocks(
            blocks.map {
                if (it === text) text.withText("改过的正文") else it
            },
        )
        val updated = session.withMessages(session.messages.map { if (it.id == reply.id) edited else it })

        val saved = json.parseToJsonElement(updated.json.toString()).jsonObject
        val savedReply = saved["messages"]!!.jsonArray[1].jsonObject
        assertEquals("trace-a1", savedReply["unknownMessageKey"]!!.jsonPrimitive.content)
        val savedText = savedReply["blocks"]!!.jsonArray[1].jsonObject
        assertEquals("改过的正文", savedText["text"]!!.jsonPrimitive.content)
        assertEquals("block-extra", savedText["futureField"]!!.jsonPrimitive.content)
        assertEquals(
            "enc",
            savedReply["blocks"]!!.jsonArray[3].jsonObject["content"]!!.jsonArray[0]
                .jsonObject["encrypted_content"]!!.jsonPrimitive.content,
        )
        assertEquals("s1", saved["id"]!!.jsonPrimitive.content)
        assertEquals("keep", saved["schemaHint"]!!.jsonObject["flag"]!!.jsonPrimitive.content)
    }

    @Test
    fun `新建消息的键与 Web 端一致`() {
        val attachment = Attachment.of(
            id = "f1",
            serverId = null,
            name = "a.png",
            size = 16,
            isImage = true,
            mimeType = "image/png",
            imageSizeChecked = true,
        )
        val user = Message.user(id = "u9", content = "在吗", createdAt = 1_700_000_002_000, files = listOf(attachment))
        assertEquals(setOf("id", "role", "content", "files", "createdAt"), user.raw.jsonObject.keys)
        assertEquals(
            setOf("id", "serverId", "imageSizeChecked", "name", "size", "isImage", "mimeType"),
            user.files[0].json.keys,
        )

        val reply = Message.assistant(id = "a9", createdAt = 1_700_000_002_100, model = null)
        assertEquals(
            setOf("id", "role", "createdAt", "model", "prefix", "status", "blocks"),
            reply.raw.jsonObject.keys,
        )
        assertEquals(JsonNull, reply.raw.jsonObject["model"])

        val flagged = Message.assistant(id = "a10", createdAt = 1, thinking = false, search = false)
        assertEquals(false, flagged.thinking)
        assertEquals(false, flagged.search)
    }

    @Test
    fun `未知角色与未知块原样写回`() {
        val session = ChatSession.from(fixture())
        val other = session.messages[4]
        val block = assertIs<Block.Raw>(assertIs<Message.Assistant>(session.messages[1]).blocks[5])

        assertEquals(fixture()["messages"]!!.jsonArray[4], other.raw)
        assertEquals(fixture()["messages"]!!.jsonArray[1].jsonObject["blocks"]!!.jsonArray[5], block.raw)

        val reply = assertIs<Message.Assistant>(session.messages[1])
        val rewritten = reply.withBlocks(reply.blocks)
        assertEquals(
            fixture()["messages"]!!.jsonArray[1].jsonObject["blocks"],
            rewritten.raw.jsonObject["blocks"],
        )
    }

    private fun fixture(): JsonObject = json.parseToJsonElement(FIXTURE).jsonObject

    private companion object {

                val FIXTURE = """
        {
          "id": "s1", "title": "测试会话", "createdAt": 1700000000000, "updatedAt": 1700000001000, "rootMessageId": "u1",
          "schemaHint": {"flag": "keep"},
          "messages": [
            {
              "id": "u1", "role": "user", "content": "你好",
              "files": [
                {
                  "id": "f1", "serverId": null, "imageSizeChecked": true, "name": "a.png", "size": 16, "isImage": true, "mimeType": "image/png", "sha256": "future"
                }
              ],
              "createdAt": 1700000000000, "parentId": null, "selectedChildId": "a1", "traceId": "unknown-user-key"
            },
            {
              "id": "a1", "role": "assistant", "createdAt": 1700000000100, "model": "deepseek-flash", "thinking": true, "search": true, "prefix": true, "status": "done", "stopReason": "end_turn", "parentId": "u1", "selectedChildId": null, "unknownMessageKey": "trace-a1",
              "blocks": [
                {
                  "type": "thinking", "thinking": "先想一想", "signature": "sig", "startedAt": 1700000000100, "endedAt": 1700000000900
                },
                {
                  "type": "text", "text": "总结：可用。",
                  "citations": [
                    {
                      "type": "web_search_result_location", "url": "https://example.com/a", "title": null, "cited_text": "引文", "encrypted_index": ""
                    }
                  ],
                  "futureField": "block-extra"
                },
                {
                  "type": "server_tool_use", "id": "srvtoolu_rl_1_abc", "name": "deepseek_read_url",
                  "input": {"action": "read_link", "url": "https://example.com/a"},
                  "caller": {"type": "direct"},
                  "kind": "read_link"
                },
                {
                  "type": "web_search_tool_result", "tool_use_id": "srvtoolu_s_1_abc", "kind": "search",
                  "content": [
                    {
                      "type": "web_search_result", "title": "Kotlin", "url": "https://kotlinlang.org", "image_url": "https://img.example.com/k.png", "snippet": "官方文档", "site_icon": null, "site_name": "Kotlin", "encrypted_content": "enc", "page_age": null
                    }
                  ]
                },
                {
                  "type": "web_fetch_tool_result", "tool_use_id": "srvtoolu_rl_1_abc", "kind": "read_link", "signature": "sig",
                  "content": {
                    "type": "web_fetch_result", "url": "https://example.com/a",
                    "content": {
                      "type": "document",
                      "source": {"type": "text", "media_type": "text/plain", "data": "页面"},
                      "title": "示例"
                    },
                    "published_at": "2026-01-01"
                  }
                },
                {
                  "type": "future_block",
                  "payload": {"x": 1}
                }
              ],
              "usage": {
                "input_tokens": 10, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 5, "output_tokens": 20,
                "server_tool_use": {"web_search_requests": 1, "tool_search": 0}
              },
              "stopDetails": {"type": "refusal", "category": null, "explanation": null}
            },
            {
              "id": "u2", "role": "user", "content": "继续",
              "files": [],
              "createdAt": 1700000002000, "parentId": "a1", "selectedChildId": "a2"
            },
            {
              "id": "a2", "role": "assistant", "createdAt": 1700000002100, "model": "deepseek-v4-pro", "prefix": true, "status": "error", "parentId": "u2",
              "blocks": [],
              "error": {
                "kind": "network", "message": "断网", "status": 0,
                "localMessage": {"key": "x"},
                "retryable": true
              }
            },
            {"id": "z1", "role": "tool", "content": "未来角色", "parentId": "a1"}
          ]
        }
        """.trimIndent()
    }
}
