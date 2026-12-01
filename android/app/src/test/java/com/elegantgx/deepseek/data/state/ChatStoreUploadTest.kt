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

        assertTrue(store.send("这是什么", listOf(imageFile())))
        store.awaitIdle()

        val request = uploads.requests.single()
        assertEquals("f1", request.id)
        assertEquals("image/png", request.mimeType)
        assertNull(request.purpose, "图片不传 purpose，服务端按 MIME 判断")
        assertTrue(local.saved.containsKey("f1"), "原件要落一份，进程重启后才能补传")

        val id = store.state.value.activeId!!
        val question = store.session(id)!!.visibleMessages[0] as Message.User
        assertEquals("f1", question.files[0].serverId, "serverId 要写回消息")
        assertEquals(
            true,
            question.files[0].imageSizeChecked,
            "草稿附件上传时已经过缩放装饰器，可以声称已检查（与 store.ts 的 imageSizeChecked: isImage 对齐）",
        )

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

        assertTrue(store.send("", listOf(imageFile())))
        store.awaitIdle()

        val question = store.session(store.state.value.activeId!!)!!.visibleMessages[0] as Message.User
        assertEquals("", question.content)
        assertEquals(1, question.files.size)
    }

    @Test
    fun `草稿附件传不上去时留在输入框，发送被拒且不建会话`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads().apply { failure = ApiException(0, "network", "连不上服务器") }
        val source = FakeReplySource().apply { events = textEvents("不该走到这里") }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        store.setDraftText(null, "看图")
        assertNull(store.addDraftFiles(null, listOf(imageFile())))
        // 还在传：发送按钮点不动，也不建会话。
        assertFalse(store.send("看图"))
        assertTrue(store.state.value.sessions.isEmpty())
        store.awaitState { store.getDraft(null).attachments.single().upload is DraftUpload.Failed }

        // 传失败：文字与附件都还在草稿里（与 Web 的 `prepareDraftMessage` 同一条规则）。
        assertFalse(store.send("看图"))
        store.awaitIdle()

        val draft = store.getDraft(null)
        assertEquals("看图", draft.text, "发送失败不该清掉文字")
        val attachment = draft.attachments.single()
        val failed = attachment.upload as? DraftUpload.Failed ?: error("应为 Failed：${attachment.upload}")
        assertTrue(failed.retryable, "网络错误值得重试")
        assertTrue(store.state.value.sessions.isEmpty(), "发送被拒就不该建会话")
        assertTrue(source.bodies.isEmpty(), "附件没传上去就不该发请求")
        assertTrue(fake.docs.isEmpty(), "更不该落盘")
    }

    @Test
    fun `草稿附件重试成功后可以发送`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads().apply { failure = ApiException(0, "network", "连不上服务器") }
        val source = FakeReplySource().apply { events = textEvents("好了") }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        store.setDraftText(null, "看图")
        assertNull(store.addDraftFiles(null, listOf(imageFile())))
        store.awaitState { store.getDraft(null).attachments.single().upload is DraftUpload.Failed }
        assertFalse(store.send("看图"))

        uploads.failure = null
        store.retryDraftAttachment(null, "f1")
        store.awaitState { store.getDraft(null).attachments.single().upload is DraftUpload.Done }
        assertTrue(store.send("看图"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val reply = store.session(id)!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status)
        assertNull(reply.error)
        assertEquals(2, uploads.requests.size, "重试会重新上传一次")
        assertEquals("f1", (store.session(id)!!.visibleMessages[0] as Message.User).files[0].serverId)
        assertTrue(store.getDraft(null).isEmpty, "发送成功要清空草稿")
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

        store.send("看图", listOf(imageFile()))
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
        val refetched = (store.session(id)!!.visibleMessages[0] as Message.User).files[0]
        assertEquals("f1-v2", refetched.serverId)
        assertEquals(true, refetched.imageSizeChecked, "补传成功也要写回「已检查」")
    }

    @Test
    fun `回复上的重试入口能重新补传历史附件`() = runBlocking {
        // 草稿传不上去时根本发不出去（上一条测试），所以「upload 错 + 重试」只剩一条来源：
        // 从服务端读回的历史提问里有附件、本地有原件但没有 DeepSeek file_id，补传失败。
        val fake = FakeSessions()
        fake.docs["s1"] = linearDoc(
            "s1",
            listOf(
                buildJsonObject {
                    put("id", "q1")
                    put("role", "user")
                    put("content", "看图")
                    put(
                        "files",
                        JsonArray(
                            listOf(
                                buildJsonObject {
                                    put("id", "f9")
                                    put("serverId", null as String?)
                                    put("name", "旧图.png")
                                    put("size", 3)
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
                    put("status", "error")
                    put("prefix", true)
                    put(
                        "error",
                        buildJsonObject {
                            put("kind", "upload")
                            put("message", "")
                            put("retryable", true)
                        },
                    )
                },
            ),
        )
        val uploads = FakeUploads().apply { failure = ApiException(0, "network", "连不上服务器") }
        val local = MemoryFiles().apply { saved["f9"] = byteArrayOf(1, 2, 3) }
        val source = FakeReplySource().apply { events = textEvents("看到了") }
        val store = newStore(fake, source, uploads = uploads, localFiles = local)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()

        // 第一次重试：补传仍失败 → 还是 upload 错，用户可以再点。
        assertTrue(store.retryUpload("s1", "a1"))
        store.awaitIdle()
        val failedAgain = store.session("s1")!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.ERROR, failedAgain.status)
        assertEquals("upload", failedAgain.error!!.kind)
        assertTrue(source.bodies.isEmpty(), "附件没补齐就不该发请求")

        uploads.failure = null
        assertTrue(store.retryUpload("s1", failedAgain.id))
        store.awaitIdle()

        val reply = store.session("s1")!!.visibleMessages[1] as Message.Assistant
        assertEquals(ReplyStatus.DONE, reply.status)
        assertNull(reply.error)
        assertEquals(2, uploads.requests.size, "两次重试各补传一次")
        val question = store.session("s1")!!.visibleMessages[0] as Message.User
        assertEquals("f9", question.files.single().serverId, "补传成功要写回 serverId")
        assertEquals(true, question.files.single().imageSizeChecked, "补传也走缩放装饰器，标记为已检查")
        assertEquals("看到了", reply.text)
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

        assertTrue(store.send("再问一次"))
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
