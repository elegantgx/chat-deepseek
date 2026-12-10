package com.elegantgx.deepseek.data.files

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalFilesTest {

    private lateinit var dir: File
    private lateinit var store: DirLocalFiles

    @BeforeTest
    fun setUp() {
        dir = Files.createTempDirectory("local-files").toFile()
        store = DirLocalFiles(dir)
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `写入读回与删除`() = runBlocking {
        val bytes = ByteArray(1024) { (it % 251).toByte() }
        store.save("f1", bytes)
        assertContentEquals(bytes, store.load("f1"))

        store.save("f1", byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), store.load("f1"))
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") }, "临时文件必须收掉")

        store.delete("f1")
        assertNull(store.load("f1"))
    }

    @Test
    fun `不存在的附件读回 null`() = runBlocking {
        assertNull(store.load("nope"))
    }

    @Test
    fun `清空会删掉全部原件但留下目录`() = runBlocking {
        store.save("f1", byteArrayOf(1))
        store.save("f2", byteArrayOf(2))
        store.clear()
        assertNull(store.load("f1"))
        assertNull(store.load("f2"))
        assertTrue(dir.isDirectory, "目录要留着，下一次发送还要往里写")
        store.save("f3", byteArrayOf(3))
        assertContentEquals(byteArrayOf(3), store.load("f3"))
    }

    @Test
    fun `id 不能穿越目录`() {
        assertFailsWith<IllegalArgumentException> { runBlocking { store.save("../evil", byteArrayOf(1)) } }
        assertFailsWith<IllegalArgumentException> { runBlocking { store.load("a/b") } }
        assertEquals(0, dir.listFiles()!!.size)
    }
}
