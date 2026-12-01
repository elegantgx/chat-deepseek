package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.files.OutgoingFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 删除会话 / 清空历史时，App 私有目录（`files/attachments`）里原件的清理。
 *
 * 服务端会清掉独占附件，但本地那几份字节不会自己消失（见产品文档 §12.3 的已知缺口）。
 * 判据是「删完之后本地还剩哪些原件」，不是调了几次 delete；删除失败必须一个字节都不动。
 */
class ChatStoreDeleteTest {

    private fun imageFile(id: String = "f1") =
        OutgoingFile(id, "图.png", isImage = true, mimeType = "image/png", bytes = byteArrayOf(1, 2, 3))

    /** 一份带附件的历史提问：「会话不在内存里」时只能靠 GET 补读来知道它用了哪些原件。 */
    private fun sessionWithAttachment(id: String, fileId: String) = linearDoc(
        id,
        listOf(
            buildJsonObject {
                put("id", "$id-q1")
                put("role", "user")
                put("content", "看图")
                put(
                    "files",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", fileId)
                                put("serverId", fileId)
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
        ),
    )

    @Test
    fun `删会话时清掉它已经落盘的本地原件`() = runBlocking {
        val fake = FakeSessions()
        val local = MemoryFiles()
        val store = newStore(
            fake,
            FakeReplySource().apply { events = textEvents("看到了") },
            localFiles = local,
        )
        store.init()
        store.newChat()
        assertTrue(store.send("这是什么", listOf(imageFile())))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        assertTrue(local.saved.containsKey("f1"), "发送时先落一份原件，进程重启后才能补传")

        assertTrue(store.removeSession(id))
        assertTrue(local.saved.isEmpty(), "会话删了，它独占的原件也该清掉")
        assertTrue("f1" !in fake.deletedFiles, "删原件不是删服务端文件：服务端自己会清独占附件")
    }

    @Test
    fun `没打开过的会话也能按服务端记录清原件`() = runBlocking {
        // 从抽屉列表删老会话是最常见的情形：详情不在缓存里，本地原件却还留着。
        val fake = FakeSessions()
        fake.docs["s1"] = sessionWithAttachment("s1", "f9")
        val local = MemoryFiles().apply { saved["f9"] = byteArrayOf(1) }
        val store = newStore(fake, localFiles = local)
        store.init()

        assertTrue(store.removeSession("s1"))
        assertTrue(local.saved.isEmpty(), "补读会话详情后要能清掉它的原件")
        assertTrue(fake.getCalls > 0, "缓存里没有详情时才补读，不额外打请求就无从知道用了哪些附件")
    }

    @Test
    fun `删除失败时本地原件留着`() = runBlocking {
        val fake = FakeSessions()
        val local = MemoryFiles()
        val store = newStore(
            fake,
            FakeReplySource().apply { events = textEvents("看到了") },
            localFiles = local,
        )
        store.init()
        store.newChat()
        assertTrue(store.send("这是什么", listOf(imageFile())))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        fake.deleteError = IOException("删不掉")
        assertFalse(store.removeSession(id))
        assertTrue(local.saved.containsKey("f1"), "会话还在，原件不能丢")
    }

    @Test
    fun `别的已加载会话还引用同一个原件时不删`() = runBlocking {
        // 附件 id 在正常流程里只属于一个会话；这里防的是「引用判定只看被删会话」的写法，
        // 免得某天出现共享引用时把别人还在用的原件删掉。
        val fake = FakeSessions()
        fake.docs["s1"] = sessionWithAttachment("s1", "f9")
        fake.docs["s2"] = sessionWithAttachment("s2", "f9")
        val local = MemoryFiles().apply { saved["f9"] = byteArrayOf(1) }
        val store = newStore(fake, localFiles = local)
        store.init()
        store.ensureSessionLoaded("s2").join()

        assertTrue(store.removeSession("s1"))
        assertTrue(local.saved.containsKey("f9"), "s2 还在用这个 id，原件要留着")
    }

    @Test
    fun `清空全部历史会清空本地原件`() = runBlocking {
        val fake = FakeSessions()
        val local = MemoryFiles()
        val store = newStore(
            fake,
            FakeReplySource().apply { events = textEvents("看到了") },
            localFiles = local,
        )
        store.init()
        store.newChat()
        assertTrue(store.send("这是什么", listOf(imageFile())))
        store.awaitIdle()
        assertTrue(local.saved.isNotEmpty())

        store.clearHistory()
        assertTrue(local.saved.isEmpty(), "整库清空后旧会话一件不剩，原件也不该留")
    }
}
