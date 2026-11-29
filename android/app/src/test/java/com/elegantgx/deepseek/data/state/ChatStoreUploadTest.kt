package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.ApiException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 附件上传的语义，对应 `src/services/chat/store.ts` 的 `prepareFiles` / `retryUpload` /
 * `reuploadInvalidatedFiles`。
 *
 * 判据都是「发出去的请求长什么样」与「会话里留下的 serverId 对不对」——上传本身在真机上验，
 * 这里用假上传器把失败、失效、重试这些分支控住。
 */
class ChatStoreUploadTest {

    private fun imageFile(id: String = "f1") =
        OutgoingFile(id, "图.png", isImage = true, mimeType = "image/png", bytes = byteArrayOf(1, 2, 3))

    @Test
    fun `发送带附件时先上传再把 file_id 放进请求并落盘`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads()
        val local = MemoryFiles()
        val source = FakeReplySource().apply { events = textEvents("看到了") }
        val store = newStore(fake, source, uploads = uploads, localFiles = local)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("这是什么", listOf(imageFile())))
        store.awaitIdle()

        val request = uploads.requests.single()
        assertEquals("f1", request.id)
        assertEquals("image/png", request.mimeType)
        assertNull(request.purpose, "图片不传 purpose，服务端按 MIME 判断")
        assertTrue(local.saved.containsKey("f1"), "原件要落一份，进程重启后才能补传")

        val id = store.state.value.activeId!!
        val question = store.session(id)!!.visibleMessages[0] as Message.User
        assertEquals("f1", question.files[0].serverId, "serverId 要写回消息")
        assertEquals(true, question.files[0].imageSizeChecked, "上传成功的图片才算检查过")

        val body = source.bodies.single()
        val user = (body["messages"] as JsonArray)[1] as JsonObject
        val blocks = user["content"] as JsonArray
        assertEquals(2, blocks.size, "先文件后文本")
        val image = blocks[0] as JsonObject
        assertEquals("image", image.str("type"))
        assertEquals("f1", (image["source"] as JsonObject).str("file_id"))
        assertEquals("这是什么", (blocks[1] as JsonObject).str("text"))

        val written = ChatSession.from(fake.docs[id]!!).visibleMessages[0] as Message.User
        assertEquals("f1", written.files[0].serverId, "serverId 要落盘")
        assertEquals(ReplyStatus.DONE, (store.session(id)!!.visibleMessages[1] as Message.Assistant).status)
    }

    @Test
    fun `只有附件没有文字也能发送`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("图里有猫") }
        val store = newStore(fake, source)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("", listOf(imageFile())))
        store.awaitIdle()

        val question = store.session(store.state.value.activeId!!)!!.visibleMessages[0] as Message.User
        assertEquals("", question.content)
        assertEquals(1, question.files.size)
    }

    @Test
    fun `上传失败记 upload 且可按可重试性区分`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads().apply { failure = ApiException(0, "network", "连不上服务器") }
        val source = FakeReplySource().apply { events = textEvents("不该走到这里") }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        assertTrue(store.sendMessage("看图", listOf(imageFile())))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val reply = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.ERROR, reply.status)
        assertEquals("upload", reply.error!!.kind)
        assertEquals(true, reply.error!!.retryable, "网络错误值得重试")
        assertEquals("", reply.error!!.message, "与 Web 一致：文案留给界面，不存上游原文")
        assertNull((store.session(id)!!.visibleMessages[0] as Message.User).files[0].serverId)
        assertTrue(source.bodies.isEmpty(), "附件没补齐就不该发请求")
    }

    @Test
    fun `重试上传成功后正常收尾`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads().apply { failure = ApiException(0, "network", "连不上服务器") }
        val source = FakeReplySource().apply { events = textEvents("好了") }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        store.sendMessage("看图", listOf(imageFile()))
        store.awaitIdle()
        val id = store.state.value.activeId!!
        val failed = store.session(id)!!.visibleMessages[1] as Message.Assistant

        uploads.failure = null
        assertTrue(store.retryUpload(id, failed.id))
        store.awaitIdle()

        val reply = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertEquals(failed.id, reply.id, "重试沿用原来那条回复")
        assertEquals(ReplyStatus.DONE, reply.status)
        assertNull(reply.error)
        assertEquals(2, uploads.requests.size, "重试会重新上传一次")
        assertEquals("f1", (store.session(id)!!.visibleMessages[0] as Message.User).files[0].serverId)
    }

    @Test
    fun `file_id 失效时清掉 serverId 并自动重发一次`() = runBlocking {
        val fake = FakeSessions()
        var version = 0
        val uploads = FakeUploads().apply { serverId = { "${it.id}-v${++version}" } }
        val source = FakeReplySource().apply {
            events = textEvents("重发成功")
            queue += ApiException(
                400,
                "invalid_request",
                "messages.1.content.0.source.file_id: invalid file_id",
            )
        }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        store.sendMessage("看图", listOf(imageFile()))
        store.awaitIdle()

        assertEquals(2, uploads.requests.size, "失效后要重新上传")
        assertEquals(2, source.bodies.size, "失效后要重发一次请求")
        val first = fileIdOf(source.bodies[0])
        val second = fileIdOf(source.bodies[1])
        assertEquals("f1-v1", first)
        assertEquals("f1-v2", second, "重发必须用新上传的 id")

        val id = store.state.value.activeId!!
        val reply = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status, "重发成功就按正常结束")
        assertEquals(2, store.session(id)!!.messages.size, "重发不该产生新消息")
        assertEquals("f1-v2", (store.session(id)!!.visibleMessages[0] as Message.User).files[0].serverId)
    }

    @Test
    fun `没有本地原件的附件只展示不进入请求`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("看不到图") }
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
                                    put("id", "gone")
                                    put("serverId", null as String?)
                                    put("name", "旧图.png")
                                    put("size", 10)
                                    put("isImage", true)
                                    put("mimeType", "image/png")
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
                    put("prefix", true)
                    put(
                        "blocks",
                        JsonArray(
                            listOf(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", "图里有猫")
                                },
                            ),
                        ),
                    )
                },
            ),
            title = "旧会话",
        )
        val store = newStore(fake, source)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        assertTrue(store.sendMessage("再问一次"))
        store.awaitIdle()

        val body = source.bodies.single()
        val messages = body["messages"] as JsonArray
        // 历史里那张只有元数据的图片不该出现文件块：这一轮只剩文本（没有快照，所以提问在第一条）。
        assertEquals(4, messages.size, "历史一轮 + 本轮快照 + 新提问")
        assertEquals("这张图里是什么", (messages[0] as JsonObject).str("content"))
        assertTrue(body.toString().contains("再问一次"))
        assertFalse(body.toString().contains("file_id"), "没有 serverId 的附件不能进请求")
    }

    private fun fileIdOf(body: JsonObject): String? {
        val user = (body["messages"] as JsonArray)
            .map { it as JsonObject }
            .first { it.str("role") == "user" }
        val blocks = user["content"] as? JsonArray ?: return null
        return ((blocks[0] as JsonObject)["source"] as? JsonObject)?.str("file_id")
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content
}
