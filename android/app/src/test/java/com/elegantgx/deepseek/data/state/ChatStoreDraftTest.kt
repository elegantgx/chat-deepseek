package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.model.Message
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 草稿的语义，对应 `src/services/chat/drafts.ts`。
 *
 * 判据是**界面能看到的东西**：按会话分开的文字、附件上传到什么状态、能不能发、删掉之后
 * 服务端原件有没有跟着走。草稿不上传、不落盘，也不进会话 JSON——这几条错了会表现为
 * 「切个会话字没了」或者「草稿里的附件变成服务端垃圾」。
 */
class ChatStoreDraftTest {

    private fun file(id: String, name: String = "图.png") = OutgoingFile(
        id = id,
        name = name,
        isImage = name.endsWith(".png"),
        mimeType = if (name.endsWith(".png")) "image/png" else "text/plain",
        bytes = byteArrayOf(1, 2, 3),
    )

    @Test
    fun `文字按会话分开，空草稿不占位子`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = newStore(fake)
        store.init()

        store.setDraftText(null, "新对话的草稿")
        store.setDraftText("s1", "会话里的草稿")

        assertEquals("新对话的草稿", store.getDraft(null).text)
        assertEquals("会话里的草稿", store.getDraft("s1").text)
        assertEquals(setOf(null, "s1"), store.state.value.drafts.keys)

        store.setDraftText("s1", "")
        assertEquals(1, store.state.value.drafts.size, "空草稿要把这个键丢掉")
        assertFalse("s1" in store.state.value.drafts)
    }

    @Test
    fun `选中附件立刻上传，没传完不许发，发完清空草稿`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads()
        val source = FakeReplySource().apply { events = textEvents("收到了") }
        val store = newStore(fake, source, uploads = uploads)
        store.init()
        store.newChat()

        store.setDraftText(null, "这是什么")
        assertNull(store.addDraftFiles(null, listOf(file("f1"))))
        assertEquals(DraftUpload.Uploading, store.getDraft(null).attachments.single().upload)
        assertFalse(store.sendMessage(null), "上传没完成就不能发送")
        assertTrue(store.state.value.sessions.isEmpty(), "被拒的发送不该建会话")

        store.awaitState { store.getDraft(null).attachments.single().upload is DraftUpload.Done }
        assertTrue(store.sendMessage(null))
        store.awaitIdle()

        // 上传是在选中时做的，发送时不该再传一遍（与 Web 的 UploadTask 复用同一判据）。
        assertEquals(1, uploads.requests.size)
        val id = store.state.value.activeId!!
        val question = store.session(id)!!.visibleMessages[0] as Message.User
        assertEquals("f1", question.files.single().serverId, "草稿拿到的 serverId 要进消息")
        assertTrue(store.getDraft(null).isEmpty, "发送成功要清掉草稿")
    }

    @Test
    fun `已有会话里带附件再发一轮：直接用草稿拿到的 serverId，原件也落了盘`() = runBlocking {
        val fake = FakeSessions()
        val uploads = FakeUploads()
        val local = MemoryFiles()
        val source = FakeReplySource().apply { events = textEvents("第一答") }
        val store = newStore(fake, source, uploads = uploads, localFiles = local)
        store.init()
        store.newChat()
        assertTrue(store.send("第一问"))
        store.awaitIdle()
        val id = store.state.value.activeId!!

        source.events = textEvents("第二答")
        store.setDraftText(id, "第二问")
        assertNull(store.addDraftFiles(id, listOf(file("f2"))))
        store.awaitState { store.getDraft(id).attachments.single().upload is DraftUpload.Done }
        assertTrue(store.sendMessage(id))
        store.awaitIdle()

        val question = store.session(id)!!.visibleMessages[2] as Message.User
        assertEquals("f2", question.files.single().serverId, "发送时不该再传一遍，直接用草稿的 id")
        assertEquals(1, uploads.requests.size)
        // 上传发生在选中时，原件要在第一次真正用到附件时落盘，之后 file_id 失效才能重传。
        assertTrue(local.saved.containsKey("f2"), "原件没落盘")
        assertTrue(store.getDraft(id).isEmpty)
    }

    @Test
    fun `整批校验：表外后缀、数量与体积上限`() = runBlocking {
        val store = newStore(FakeSessions())
        store.init()

        val heic = store.addDraftFiles(null, listOf(file("a", "拍的照片.heic")))
        assertTrue(heic is DraftError.UnsupportedFormat, "实际 $heic")
        assertTrue(store.getDraft(null).isEmpty, "被拒的文件不该进草稿")

        val tooMany = store.addDraftFiles(null, (1..51).map { file("f$it", "笔记$it.txt") })
        assertEquals(DraftError.TooMany(MAX_DRAFT_FILES), tooMany)
        assertTrue(store.getDraft(null).isEmpty, "整批拒绝，不能只进 50 个")

        // 体积上限按 purpose 分：纯文本/代码走 user_data 的 32MB，图片与 PDF 之类 64MB。
        assertEquals(32, maxUploadMb("笔记.txt", isImage = false))
        assertEquals(32, maxUploadMb("表格.xlsx", isImage = false))
        assertEquals(64, maxUploadMb("图.png", isImage = true))
        assertEquals(64, maxUploadMb("文档.pdf", isImage = false))

        // 真超限时整批拒绝，报的是这个文件适用的那个上限。
        val oversized = OutgoingFile(
            id = "big",
            name = "大文件.txt",
            isImage = false,
            mimeType = "text/plain",
            bytes = ByteArray(32 * 1024 * 1024 + 1),
        )
        assertEquals(DraftError.TooLarge(32), store.addDraftFiles(null, listOf(oversized)))
        assertTrue(store.getDraft(null).isEmpty)
    }

    @Test
    fun `移除草稿附件会删掉服务端原件，文字留下`() = runBlocking {
        val fake = FakeSessions()
        val store = newStore(fake, FakeReplySource().apply { events = textEvents("x") })
        store.init()

        store.setDraftText(null, "留着")
        store.addDraftFiles(null, listOf(file("f1")))
        store.awaitState { store.getDraft(null).attachments.single().upload is DraftUpload.Done }

        store.removeDraftAttachment(null, "f1")
        awaitCondition { fake.deletedFiles.contains("f1") }

        assertEquals("留着", store.getDraft(null).text, "删附件不该动文字")
        assertTrue(store.getDraft(null).attachments.isEmpty())
    }

    @Test
    fun `删除会话连它没发出去的草稿一起丢`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = newStore(fake)
        store.init()

        store.setDraftText("s1", "还没发的草稿")
        store.addDraftFiles("s1", listOf(file("f1")))
        store.awaitState { store.getDraft("s1").attachments.single().upload is DraftUpload.Done }

        assertTrue(store.removeSession("s1"))
        awaitCondition { fake.deletedFiles.contains("f1") }
        assertNull(store.state.value.drafts["s1"], "会话没了，草稿也没地方可去")
    }

    @Test
    fun `整库替换历史会清空所有草稿并收回已上传的附件`() = runBlocking {
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1")
        val store = newStore(fake)
        store.init()

        store.setDraftText(null, "新对话草稿")
        store.setDraftText("s1", "会话草稿")
        store.addDraftFiles("s1", listOf(file("f1")))
        store.awaitState { store.getDraft("s1").attachments.single().upload is DraftUpload.Done }

        store.clearHistory()

        assertTrue(store.state.value.drafts.isEmpty(), "旧历史没了，旧草稿不能留着")
        awaitCondition { fake.deletedFiles.contains("f1") }
    }
}
