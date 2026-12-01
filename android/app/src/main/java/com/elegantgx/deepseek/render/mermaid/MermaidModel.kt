package com.elegantgx.deepseek.render.mermaid

import android.graphics.Bitmap

/**
 * Mermaid 离屏管线的常量与数据模型。
 *
 * [MermaidInfo.RENDERER_VERSION] 参与缓存键：改了 `assets/mermaid/index.html` 的桥协议、
 * 栅格化方式或升级 mermaid 版本都必须加一，否则旧 PNG 会继续命中，用户看到的还是旧渲染。
 */
internal object MermaidInfo {
    // v2：generator 强制 htmlLabels=false，避免 WebView 光栅化 foreignObject 时丢标签；
    // 旧 PNG 缓存必须失效。
    const val RENDERER_VERSION = "mermaid-11.10.1-png-2"

    const val ASSET_URL = "file:///android_asset/mermaid/index.html"
    const val ASSET_DIRECTORY = "file:///android_asset/mermaid/"

    /** canvas 单边上限（`docs/android-render.md` §7）：再大在手机屏幕上没有收益。 */
    const val MAX_DIMENSION_PX = 4000

    /** 另外限总面积：4000×4000 的 ARGB_8888 是 64MB，低端机解码时就 OOM。 */
    const val MAX_PIXEL_AREA = 6_000_000

    const val PAGE_LOAD_TIMEOUT_MS = 10_000L
    const val RENDER_TIMEOUT_MS = 15_000L

    const val MEMORY_CACHE_BYTES = 24 * 1024 * 1024
    const val DISK_CACHE_BYTES = 64L * 1024 * 1024
    const val DISK_CACHE_DIRECTORY = "mermaid"
}

/**
 * 失败分类。UI 一律降级为「原代码块 + 图表渲染失败」，
 * 分类只用于日志定位与「同一失败不重试」的记忆粒度，不直接展示给用户。
 */
internal enum class MermaidFailure(val kind: String) {
    EmptyCode("empty"),
    ParseError("parse"),
    MeasureFailed("measure"),
    EncodeFailed("encode"),
    EmptyResult("empty_result"),
    PageLoad("page_load"),
    Timeout("timeout"),
    WebViewUnavailable("webview_unavailable"),
    DecodeFailed("decode"),
    JsError("js_error"),
    Unknown("unknown"),
    ;

    companion object {
        /** JS 回报的 kind → 分类；不认识的一律 Unknown（页面升级与原生版本错位时不至于崩）。 */
        fun fromKind(kind: String?): MermaidFailure = entries.firstOrNull { it.kind == kind } ?: Unknown
    }
}

/**
 * 一次渲染请求。[code] 由调用方 sanitize 后传入，[displayWidthPx] 已是物理像素，
 * [density] 用来把 SVG 的内容尺寸换算成物理像素（与 Web 的 max-width 行为对齐）。
 */
internal class MermaidRequest(
    val cacheKey: String,
    val code: String,
    val dark: Boolean,
    val displayWidthPx: Int,
    val density: Float,
)

internal sealed interface MermaidRenderOutcome {
    /** 同时带 [pngBytes]：内存缓存要 Bitmap，磁盘缓存直接写原始 PNG，避免再编码一次。 */
    class Success(val bitmap: Bitmap, val pngBytes: ByteArray) : MermaidRenderOutcome

    class Failure(val failure: MermaidFailure, val message: String? = null) : MermaidRenderOutcome
}

/**
 * 有界的失败 key 集合：同一张图（同源码/主题/宽度）失败过一次就不再反复拉 WebView，
 * 否则列表滚动回来时每次重组都会再失败一次。超过容量按插入顺序淘汰最旧的。
 */
internal class BoundedKeySet(private val maxEntries: Int) {
    private val keys = LinkedHashSet<String>()

    @Synchronized
    fun add(key: String) {
        if (!keys.add(key)) return
        if (keys.size <= maxEntries) return
        val eldest = keys.iterator()
        if (eldest.hasNext()) {
            eldest.next()
            eldest.remove()
        }
    }

    @Synchronized
    fun contains(key: String): Boolean = keys.contains(key)

    @Synchronized
    fun remove(key: String) {
        keys.remove(key)
    }

    @Synchronized
    fun clear() {
        keys.clear()
    }
}

/**
 * 进程级失败记忆。容量有限：失败是常态（模型经常吐半截语法），
 * 用哈希当 key 不会把源码留在内存里。
 */
internal object MermaidFailureStore {
    private const val MAX_FAILED_KEYS = 128
    private val failed = BoundedKeySet(MAX_FAILED_KEYS)

    fun markFailed(cacheKey: String) = failed.add(cacheKey)

    fun isFailed(cacheKey: String): Boolean = failed.contains(cacheKey)

    fun clear(cacheKey: String) = failed.remove(cacheKey)

    fun clear() = failed.clear()
}
