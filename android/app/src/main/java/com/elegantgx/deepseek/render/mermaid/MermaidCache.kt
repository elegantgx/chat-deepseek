package com.elegantgx.deepseek.render.mermaid

import android.graphics.Bitmap
import java.io.File
import java.security.MessageDigest

/**
 * 缓存键：`hash(源码, 主题, 显示宽度px, density, 渲染器版本)`，与 `docs/android-render.md` §7 一致。
 *
 * 为什么用哈希而不是直接存源码：mermaid 源码可能很长、带换行与非法文件名字符；
 * 而磁盘缓存只需要一个稳定文件名，哈希同时把「源码当路径」的注入面也消掉了。
 */
internal object MermaidCacheKey {
    fun of(
        code: String,
        dark: Boolean,
        widthPx: Int,
        density: Float,
        rendererVersion: String = MermaidInfo.RENDERER_VERSION,
    ): String {
        // 字段之间用 NUL 分隔：避免 code 恰好把相邻字段拼成另一个合法输入（键碰撞）。
        val material = buildString(code.length + 64) {
            append(rendererVersion).append('\u0000')
            append(if (dark) "dark" else "light").append('\u0000')
            append(widthPx).append('\u0000')
            // Float.toString 是稳定格式；density 变了显示尺寸也变，必须进键。
            append(density.toString()).append('\u0000')
            append(code)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        val hex = CharArray(digest.size * 2)
        digest.forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xFF
            hex[index * 2] = HEX_DIGITS[value ushr 4]
            hex[index * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return String(hex)
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}

/**
 * 按字节数逐出的通用 LRU。
 *
 * 单独实现而不是直接用 `android.util.LruCache`：这里的逐出判据是「像素字节数」而非条目数，
 * 而且纯 Kotlin 实现可以在 JVM 单测里钉住逐出顺序（Android 的类在单测里只是 stub）。
 */
internal class ByteSizedLruCache<K : Any, V : Any>(
    private val maxBytes: Int,
    private val sizeOf: (V) -> Int,
) {
    // accessOrder = true：每次 get 会把条目挪到队尾，队头就是最久未用的。
    private val entries = LinkedHashMap<K, V>(16, 0.75f, true)
    private var totalBytes = 0

    @Synchronized
    fun get(key: K): V? = entries[key]

    @Synchronized
    fun put(key: K, value: V) {
        val newSize = sizeOf(value).coerceAtLeast(0)
        val previous = entries.put(key, value)
        if (previous != null) totalBytes -= sizeOf(previous)
        totalBytes += newSize
        // 逐出最久未用的条目，直到回到预算内。单个条目就超预算时它自己也会被逐出——
        // 调用方手里还有引用，画面不会因此消失，只是下次命中不了。
        while (totalBytes > maxBytes && entries.isNotEmpty()) {
            val eldest = entries.entries.iterator()
            val entry = eldest.next()
            eldest.remove()
            totalBytes -= sizeOf(entry.value)
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        totalBytes = 0
    }

    @Synchronized
    fun sizeBytes(): Int = totalBytes

    @Synchronized
    fun size(): Int = entries.size
}

/** 内存里的位图缓存，逐出看的是 Bitmap 的 `byteCount`（像素字节数）。 */
internal object MermaidImageCache {
    private val cache = ByteSizedLruCache<String, Bitmap>(MermaidInfo.MEMORY_CACHE_BYTES) { bitmap -> bitmap.byteCount }

    fun get(cacheKey: String): Bitmap? = cache.get(cacheKey)

    fun put(cacheKey: String, bitmap: Bitmap) = cache.put(cacheKey, bitmap)

    fun clear() = cache.clear()

    fun sizeBytes(): Int = cache.sizeBytes()
}

/**
 * 磁盘 PNG 缓存：`context.cacheDir/mermaid/<hash>.png`。
 *
 * 这里只搬字节，不解码位图（解码要 `BitmapFactory`，放在调用方的 IO 线程里做），
 * 所以这个类可以在 JVM 单测里用临时目录直接测。
 */
internal class MermaidDiskCache(private val directory: File) {
    fun fileFor(cacheKey: String): File = File(directory, "$cacheKey.png")

    fun read(cacheKey: String): ByteArray? {
        val file = fileFor(cacheKey)
        // 缓存读失败永远不算错误：返回 null 让上层重新渲染即可。
        return runCatching { if (file.isFile) file.readBytes() else null }.getOrNull()
    }

    fun write(cacheKey: String, pngBytes: ByteArray) {
        runCatching {
            if (!directory.isDirectory && !directory.mkdirs()) return
            // 先写临时文件再改名：写一半的 PNG 如果被下次当成缓存命中，会解码失败甚至画出半张图。
            val temp = File(directory, "$cacheKey.png.tmp")
            temp.writeBytes(pngBytes)
            val target = fileFor(cacheKey)
            target.delete()
            if (!temp.renameTo(target)) temp.delete()
        }
    }

    /** 总量超过 [maxBytes] 时按最后修改时间从旧到新删，直到回到预算内。 */
    fun prune(maxBytes: Long = MermaidInfo.DISK_CACHE_BYTES) {
        // 写到一半的临时文件（进程被杀/协程被取消）永远命中不了，顺手清掉。
        runCatching {
            directory.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".png.tmp") }
                ?.forEach { it.delete() }
        }
        val files = runCatching {
            directory.listFiles()?.filter { it.isFile && it.name.endsWith(".png") }
        }.getOrNull() ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= maxBytes) return@forEach
            val length = file.length()
            if (file.delete()) total -= length
        }
    }
}
