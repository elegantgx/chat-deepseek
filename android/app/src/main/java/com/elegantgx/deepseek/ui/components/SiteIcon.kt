package com.elegantgx.deepseek.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.elegantgx.deepseek.data.history.isWebUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** 站点图标通常只有几十 KB；上限只用来挡异常响应，避免把整页图片解进内存。 */
private const val MAX_ICON_BYTES = 2 * 1024 * 1024
private const val ICON_CACHE_BYTES = 8 * 1024 * 1024
private const val FAILED_CACHE_LIMIT = 512

private object SiteIconLoader {

    private val cache = object : LruCache<String, Bitmap>(ICON_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** 失败也缓存：列表滚动回来时不重复打同一个站点。 */
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    fun cached(url: String): Bitmap? = cache.get(url)

    fun load(url: String): Bitmap? {
        if (!isWebUrl(url) || url in failed) {
            return null
        }
        cache.get(url)?.let { return it }
        val bitmap = runCatching { download(url) }.getOrNull()
        if (bitmap == null) {
            if (failed.size >= FAILED_CACHE_LIMIT) {
                failed.clear()
            }
            failed.add(url)
        } else {
            cache.put(url, bitmap)
        }
        return bitmap
    }

    private fun download(url: String): Bitmap? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            // 有些站点的 favicon 会根据 UA 返回 403；用普通浏览器 UA，别让图标功能自己制造失败。
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
            )
        }
        return try {
            if (connection.responseCode !in 200..299) {
                null
            } else {
                val bytes = connection.inputStream.use { readLimited(it, MAX_ICON_BYTES) }
                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        } finally {
            connection.disconnect()
        }
    }
}


/**
 * 按上限读响应体。Kotlin 2.0 的 `InputStream.readBytes(estimatedSize)` 已弃用，
 * 而 `readBytes()` 没有上限；自己读既能保留 2MB 保护，也不会碰弃用 API。
 */
private fun readLimited(input: InputStream, limit: Int): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) {
            break
        }
        total += count
        if (total > limit) {
            return null
        }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

/**
 * 网页自己的站点图标（`site_icon`）。
 *
 * 有 URL 时异步加载并按调用方给的形状铺满；没有 URL、加载中或失败时画 [fallback]。
 * 缓存按位图字节数封顶，加载/解码都在 IO 线程；只接受 http(s)，和 Web 的 `SiteLogo` 一致。
 */
@Composable
fun SiteIcon(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    fallback: @Composable BoxScope.() -> Unit,
) {
    val safeUrl = url?.trim()?.takeIf(::isWebUrl)
    val bitmap by produceState<Bitmap?>(
        initialValue = safeUrl?.let(SiteIconLoader::cached),
        key1 = safeUrl,
    ) {
        if (value == null && safeUrl != null) {
            value = withContext(Dispatchers.IO) { SiteIconLoader.load(safeUrl) }
        }
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            fallback()
        }
    }
}
