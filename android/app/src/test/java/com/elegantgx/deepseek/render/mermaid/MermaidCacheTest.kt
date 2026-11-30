package com.elegantgx.deepseek.render.mermaid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 缓存三层：键的稳定性（同输入同键、换主题/宽度/密度/版本就换键）、
 * 内存 LRU 的字节逐出顺序、磁盘 PNG 的读写与按时间清理。
 *
 * 缓存键错会直接导致「深色里出现浅色图」「换宽后看到旧尺寸的糊图」，
 * 所以每个参与键的字段都要有一条「变了键就变」的断言。
 */
class MermaidCacheTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // ---------- 缓存键 ----------

    @Test
    fun `相同输入得到稳定的 64 位十六进制键`() {
        val first = MermaidCacheKey.of("flowchart TD\nA-->B", dark = false, widthPx = 945, density = 2.625f)
        val second = MermaidCacheKey.of("flowchart TD\nA-->B", dark = false, widthPx = 945, density = 2.625f)
        assertEquals(first, second)
        assertTrue("键应是 sha-256 十六进制串", Regex("[0-9a-f]{64}").matches(first))
    }

    @Test
    fun `任何参与渲染的字段变了键都会变`() {
        val base = MermaidCacheKey.of("flowchart TD\nA-->B", dark = false, widthPx = 945, density = 2.625f)
        assertNotEquals(base, MermaidCacheKey.of("flowchart TD\nA-->C", false, 945, 2.625f))
        assertNotEquals(base, MermaidCacheKey.of("flowchart TD\nA-->B", true, 945, 2.625f))
        assertNotEquals(base, MermaidCacheKey.of("flowchart TD\nA-->B", false, 946, 2.625f))
        assertNotEquals(base, MermaidCacheKey.of("flowchart TD\nA-->B", false, 945, 3f))
        assertNotEquals(base, MermaidCacheKey.of("flowchart TD\nA-->B", false, 945, 2.625f, "another-version"))
    }

    @Test
    fun `空源码也能算出合法键`() {
        val key = MermaidCacheKey.of("", dark = false, widthPx = 945, density = 2.625f)
        assertTrue(Regex("[0-9a-f]{64}").matches(key))
        assertNotEquals(key, MermaidCacheKey.of(" ", dark = false, widthPx = 945, density = 2.625f))
    }

    // ---------- 内存 LRU ----------

    @Test
    fun `超出字节预算时逐出最久未使用的条目`() {
        val cache = ByteSizedLruCache<String, String>(maxBytes = 100) { it.length }
        cache.put("a", "x".repeat(40))
        cache.put("b", "y".repeat(40))
        assertEquals(80, cache.sizeBytes())
        // 访问 a，让 b 变成最久未用。
        cache.get("a")
        cache.put("c", "z".repeat(60))
        assertNull("b 应被逐出", cache.get("b"))
        assertEquals(100, cache.sizeBytes())
        assertEquals("x".repeat(40), cache.get("a"))
        assertEquals("z".repeat(60), cache.get("c"))
    }

    @Test
    fun `同键覆盖会按新大小重算预算`() {
        val cache = ByteSizedLruCache<String, String>(maxBytes = 100) { it.length }
        cache.put("a", "x".repeat(60))
        cache.put("a", "y".repeat(10))
        assertEquals(10, cache.sizeBytes())
        assertEquals(1, cache.size())
    }

    @Test
    fun `单个条目超预算时会被逐出但不影响调用方已拿到的引用`() {
        val cache = ByteSizedLruCache<String, String>(maxBytes = 50) { it.length }
        val oversized = "x".repeat(100)
        cache.put("big", oversized)
        assertEquals(0, cache.sizeBytes())
        assertNull(cache.get("big"))
        assertEquals(100, oversized.length)
    }

    @Test
    fun `失败 key 集合容量有限且淘汰最旧的`() {
        val failed = BoundedKeySet(maxEntries = 2)
        failed.add("a")
        failed.add("b")
        failed.add("c")
        assertFalse(failed.contains("a"))
        assertTrue(failed.contains("b"))
        assertTrue(failed.contains("c"))
        failed.clear()
        assertFalse(failed.contains("b"))
    }

    // ---------- 磁盘缓存 ----------

    @Test
    fun `磁盘缓存写入后能原样读出`() {
        val cache = MermaidDiskCache(temporaryFolder.newFolder("mermaid"))
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        cache.write("key1", png)
        assertTrue(cache.fileFor("key1").isFile)
        assertArrayEqualsBytes(png, cache.read("key1"))
        // 重复写覆盖旧内容。
        val updated = byteArrayOf(9, 9, 9)
        cache.write("key1", updated)
        assertArrayEqualsBytes(updated, cache.read("key1"))
    }

    @Test
    fun `缺失的缓存读成 null 而不是抛异常`() {
        val cache = MermaidDiskCache(temporaryFolder.newFolder("empty"))
        assertNull(cache.read("missing"))
    }

    @Test
    fun `按最后修改时间清理超预算的缓存`() {
        val directory = temporaryFolder.newFolder("prune")
        val cache = MermaidDiskCache(directory)
        cache.write("old", ByteArray(100))
        cache.write("middle", ByteArray(100))
        cache.write("newest", ByteArray(100))
        // 显式设置时间，避免同一毫秒内创建导致顺序不稳定。
        cache.fileFor("old").setLastModified(1_000L)
        cache.fileFor("middle").setLastModified(2_000L)
        cache.fileFor("newest").setLastModified(3_000L)

        cache.prune(maxBytes = 150)

        assertFalse("最旧的先删", cache.fileFor("old").exists())
        assertFalse("还不够预算，第二旧也删", cache.fileFor("middle").exists())
        assertTrue("最新的保留", cache.fileFor("newest").exists())
    }

    @Test
    fun `清理不会碰非 png 文件`() {
        val directory = temporaryFolder.newFolder("junk")
        val cache = MermaidDiskCache(directory)
        cache.write("only", ByteArray(10))
        val junk = File(directory, "junk.txt")
        junk.writeText("keep me")
        cache.prune(maxBytes = 0)
        assertFalse(cache.fileFor("only").exists())
        assertTrue("只清理 .png", junk.exists())
    }

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray?) {
        assertTrue("缓存内容应能读出", actual != null)
        assertEquals(expected.toList(), actual!!.toList())
    }
}
