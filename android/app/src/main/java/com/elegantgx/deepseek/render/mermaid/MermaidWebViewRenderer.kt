package com.elegantgx.deepseek.render.mermaid

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import java.io.ByteArrayInputStream

/**
 * 离屏 Mermaid 渲染器：持有一个**不 attach 到视图树**的 WebView，加载 assets 里的 generator
 * 页面，调页面里的 JS 把 SVG 光栅化成 PNG 再回传（`toDataURL` 路径，不用 `WebView.draw()`
 * 截图——未 attach 的 WebView 在部分 OEM 上会截出空白，见 `docs/android-render.md` §7）。
 *
 * 线程约定：创建/加载/销毁 WebView 与所有状态只在主线程改；`addJavascriptInterface` 的回调
 * 来自 WebView 的 JS 线程，统一 post 回主线程。渲染请求由 [MermaidRenderEngine] 的 Mutex 串行化，
 * 所以这里假定同一时刻只有一个请求在飞。
 *
 * 这个类直接碰 Android 框架，不做 JVM 单测；可测的纯逻辑（sanitize/尺寸/协议/缓存键）都在别的文件。
 */
internal class MermaidWebViewRenderer(val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bridge = MermaidJsBridge { requestId, payload ->
        // 回调线程是 WebView 的 JS 线程，不能直接碰 WebView 或协程。
        mainHandler.post { handleBridgeEvent(requestId, payload) }
    }

    private var webView: WebView? = null
    private var pageLoaded = false
    private var bridgeReady = false
    private var closed = false
    private var nextRequestId = 1
    private var activeRequestId = NO_REQUEST
    private var activeEvent: CompletableDeferred<MermaidBridgeEvent>? = null
    private var pageReady: CompletableDeferred<Unit>? = null

    suspend fun render(request: MermaidRequest): MermaidRenderOutcome = withContext(Dispatchers.Main.immediate) {
        if (closed) {
            return@withContext MermaidRenderOutcome.Failure(
                MermaidFailure.WebViewUnavailable,
                "renderer already closed",
            )
        }
        try {
            loadPageIfNeeded()

            // 第一步：渲染 SVG 并把内容尺寸带回来。宽度换算放在原生侧，才能用单测钉住
            // 「小图不放大 / 大图不出界 / 4000px 上限」这些规则。
            val prepareId = allocateRequestId()
            val prepared = request(prepareId, MermaidJavaScript.prepareCall(prepareId, request.code, request.dark))
            if (prepared is MermaidBridgeEvent.Error) return@withContext prepared.toOutcome()
            val size = prepared as MermaidBridgeEvent.Prepared
            val canvas = MermaidSizing.canvasSize(
                availableWidthPx = request.displayWidthPx,
                density = request.density,
                svgWidth = size.svgWidth,
                svgHeight = size.svgHeight,
            ) ?: return@withContext MermaidRenderOutcome.Failure(
                MermaidFailure.MeasureFailed,
                "invalid svg size ${size.svgWidth}x${size.svgHeight}",
            )

            // 第二步：按算好的像素尺寸光栅化。
            val rasterizeId = allocateRequestId()
            val encoded = request(
                rasterizeId,
                MermaidJavaScript.rasterizeCall(rasterizeId, canvas.widthPx, canvas.heightPx),
            )
            if (encoded is MermaidBridgeEvent.Error) return@withContext encoded.toOutcome()
            val pngBytes = MermaidPng.decodeBase64((encoded as MermaidBridgeEvent.Encoded).base64)
                ?: return@withContext MermaidRenderOutcome.Failure(
                    MermaidFailure.EncodeFailed,
                    "invalid png payload from canvas",
                )
            val bitmap = decodeBitmap(pngBytes)
                ?: return@withContext MermaidRenderOutcome.Failure(
                    MermaidFailure.DecodeFailed,
                    "bitmap decode failed (${pngBytes.size} bytes)",
                )
            MermaidRenderOutcome.Success(bitmap, pngBytes)
        } catch (error: MermaidPageLoadException) {
            // 页面根本没起来（assets 缺失/加载失败），后面的请求也不该再复用这个 WebView。
            Log.w(TAG, "mermaid page unavailable: ${error.message}")
            destroyWebView()
            MermaidRenderOutcome.Failure(MermaidFailure.PageLoad, error.message)
        } catch (error: TimeoutCancellationException) {
            // 超时后 JS 里可能还卡着 mermaid 的全局状态，WebView 不再可信：销毁，下次重建。
            Log.w(TAG, "mermaid render timed out")
            destroyWebView()
            MermaidRenderOutcome.Failure(MermaidFailure.Timeout, "render timed out")
        } catch (error: CancellationException) {
            // 调用方/引擎取消：不要吞掉取消信号，否则协程层级会错乱。
            throw error
        } catch (error: Throwable) {
            // 任何框架异常都不能冒进组合：降级为代码块，至少用户还能看到源码。
            Log.w(TAG, "mermaid render failed", error)
            destroyWebView()
            MermaidRenderOutcome.Failure(MermaidFailure.WebViewUnavailable, error.message)
        }
    }

    /** 由 [MermaidRenderEngine] 在最后一个使用者离开时调用；之后这个实例不可再用。 */
    fun close() {
        if (closed) return
        closed = true
        destroyWebView()
        mainHandler.removeCallbacksAndMessages(null)
    }

    // ---------- 页面加载 ----------

    private suspend fun loadPageIfNeeded() {
        if (pageLoaded && webView != null && bridgeReady) return
        val ready = CompletableDeferred<Unit>()
        pageReady = ready
        val view = webView ?: createWebView().also { webView = it }
        view.loadUrl(MermaidInfo.ASSET_URL)
        try {
            withTimeout(MermaidInfo.PAGE_LOAD_TIMEOUT_MS) { ready.await() }
        } catch (error: TimeoutCancellationException) {
            throw MermaidPageLoadException("page load timed out")
        } finally {
            pageReady = null
        }
        ensureBridgeReady(view)
    }

    /**
     * 页面加载完不等于脚本可用：assets 里的 mermaid.min.js 若缺失/损坏，页面照样 onPageFinished，
     * 之后每次 evaluateJavascript 都只是抛错等 15 秒超时。这里提前确认桥函数已定义，快速失败。
     */
    private suspend fun ensureBridgeReady(view: WebView) {
        if (bridgeReady) return
        val result = withTimeout(MermaidInfo.PAGE_LOAD_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                view.evaluateJavascript(
                    // 页面自己的桥函数之外还要确认 mermaid 全局真的起来了：mermaid.min.js
                    // 体积大、对 WebView 版本有要求，加载失败时页面仍然会定义 dshMermaid，
                    // 只检查桥函数会把「资源没加载」误判成「页面就绪」，之后每张图都报 js_error。
                    "typeof window.mermaid === 'object'" +
                        " && typeof window.mermaid.render === 'function'" +
                        " && typeof window.dshMermaid === 'object'" +
                        " && typeof window.dshMermaid.prepare === 'function'" +
                        " && typeof window.dshMermaid.rasterize === 'function'",
                ) { value ->
                    if (continuation.isActive) continuation.resume(value)
                }
            }
        }
        // evaluateJavascript 回传的是 JSON 形式：布尔 true 就是字符串 "true"。
        if (result != "true") throw MermaidPageLoadException("generator page not ready: $result")
        bridgeReady = true
    }

    /** 调一次页面 JS 并等对应的回调。[requestId] 必须与脚本里传的一致。 */
    private suspend fun request(requestId: Int, javascript: String): MermaidBridgeEvent {
        val view = webView ?: throw MermaidPageLoadException("webview is gone")
        val deferred = CompletableDeferred<MermaidBridgeEvent>()
        activeRequestId = requestId
        activeEvent = deferred
        try {
            view.evaluateJavascript(javascript, null)
            return withTimeout(MermaidInfo.RENDER_TIMEOUT_MS) { deferred.await() }
        } finally {
            if (activeRequestId == requestId) {
                activeRequestId = NO_REQUEST
                activeEvent = null
            }
        }
    }

    private fun allocateRequestId(): Int {
        nextRequestId += 1
        return nextRequestId
    }

    private fun handleBridgeEvent(requestId: Int, payload: String) {
        // 超时/已废弃请求的迟到回调直接丢：那时 WebView 可能已经被销毁。
        if (requestId != activeRequestId) return
        val deferred = activeEvent ?: return
        val event = MermaidBridgeProtocol.parseEvent(payload)
            // 无法解析的回传也要立刻结束等待，否则只能等超时，白白多占一个 WebView 15 秒。
            ?: MermaidBridgeEvent.Error(MermaidFailure.JsError, "unparseable bridge payload")
        deferred.complete(event)
    }

    // ---------- WebView 生命周期 ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(context)
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isHorizontalScrollBarEnabled = false
        view.isVerticalScrollBarEnabled = false
        view.settings.apply {
            // 只开 JavaScript：页面是一个纯本地 generator，不需要存储、数据库、弹窗、缩放控件。
            javaScriptEnabled = true
            // assets 与 resources 不受 allowFileAccess 影响，关掉它反而堵住 file:// 任意文件读取。
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            // 兜底断网：即使 shouldInterceptRequest 的放行规则写错，也不会真的发出请求。
            blockNetworkLoads = true
            blockNetworkImage = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            domStorageEnabled = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            builtInZoomControls = false
            displayZoomControls = false
        }
        view.webViewClient = MermaidWebViewClient()
        view.webChromeClient = WebChromeClient()
        view.addJavascriptInterface(bridge, BRIDGE_NAME)
        return view
    }

    private fun destroyWebView() {
        val view = webView ?: return
        webView = null
        pageLoaded = false
        bridgeReady = false
        pageReady?.completeExceptionally(MermaidPageLoadException("webview destroyed"))
        pageReady = null
        // 正在等回调的请求立即失败，不必再等超时。
        activeEvent?.completeExceptionally(MermaidPageLoadException("webview destroyed"))
        activeEvent = null
        activeRequestId = NO_REQUEST
        runCatching { view.removeJavascriptInterface(BRIDGE_NAME) }
        runCatching { view.stopLoading() }
        runCatching { view.loadUrl("about:blank") }
        runCatching { view.destroy() }
    }

    private fun decodeBitmap(pngBytes: ByteArray): Bitmap? = runCatching {
        // OOM 也要接住（runCatching 捕获 Throwable）：超大位图时宁可降级，不能把 App 带走。
        BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
    }.getOrNull()

    private fun MermaidBridgeEvent.Error.toOutcome(): MermaidRenderOutcome =
        MermaidRenderOutcome.Failure(failure, message)

    private inner class MermaidWebViewClient : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url?.toString().orEmpty()
            // 只放行自家 assets 与页面内联的 data/blob 资源（rasterize 把 SVG 塞进
            // `new Image().src = data:image/svg+xml...`；部分 WebView 会把它也送进这里）。
            // 其它请求（http/https、任意 file 等）一律空响应，彻底断网。
            if (url.startsWith(MermaidInfo.ASSET_DIRECTORY) ||
                url.startsWith("data:") ||
                url.startsWith("blob:")
            ) {
                return null
            }
            Log.w(TAG, "blocked mermaid resource request: $url")
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            // 页面不应该主动导航；非 assets 的导航一律拦下，防止被注入的内容把 WebView 带走。
            !request.url.toString().startsWith(MermaidInfo.ASSET_DIRECTORY)

        override fun onPageFinished(view: WebView, url: String) {
            if (!url.startsWith(MermaidInfo.ASSET_DIRECTORY)) return
            pageLoaded = true
            pageReady?.complete(Unit)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            Log.w(TAG, "mermaid page load error ${error.errorCode}: ${error.description}")
            pageReady?.completeExceptionally(
                MermaidPageLoadException("page load error ${error.errorCode}"),
            )
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // 默认行为是让整个 App 崩溃；渲染器是后台能力，崩了只降级这一张图就够了。
            Log.w(TAG, "mermaid webview render process gone, crashed=${detail.didCrash()}")
            val failure = MermaidPageLoadException("render process gone")
            pageReady?.completeExceptionally(failure)
            activeEvent?.completeExceptionally(failure)
            // WebView 在 onRenderProcessGone 之后不可再用，但回调里直接 destroy 有风险，挪到下一轮消息。
            mainHandler.post { destroyWebView() }
            return true
        }
    }

    private companion object {
        const val TAG = "MermaidRenderer"
        const val BRIDGE_NAME = "dshBridge"
        const val NO_REQUEST = -1
    }
}

/** 页面加载/WebView 被销毁这类「整条管线不可用」的异常，渲染入口统一归类为 PageLoad。 */
private class MermaidPageLoadException(message: String) : Exception(message)

/**
 * `addJavascriptInterface` 暴露给页面的对象。必须是 public 方法 + `@JavascriptInterface`，
 * 方法名与 `assets/mermaid/index.html` 里的 `dshBridge.onEvent(id, json)` 对应。
 */
internal class MermaidJsBridge(private val dispatch: (requestId: Int, payload: String) -> Unit) {
    @JavascriptInterface
    fun onEvent(requestId: Int, payload: String) {
        dispatch(requestId, payload)
    }
}
