package com.elegantgx.deepseek.render.mermaid

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 进程级 Mermaid 渲染引擎。
 *
 * 为什么复用同一个 WebView：页面要加载 2.6MB 的 mermaid.min.js，每张图各建一个 WebView
 * 在低端机上会明显卡顿、内存也翻倍；而缓存命中根本不会走到这里（调用方先查缓存）。
 *
 * 为什么必须串行：mermaid 的 `initialize` 是全局配置，`render` 的 id 也会进 DOM，
 * 并发画两张会互相覆盖，所以用 [Mutex] 一次只画一张。
 *
 * 引用计数：`MermaidBlockView` 在 `DisposableEffect` 里 retain/release，
 * 最后一个使用者离开时销毁 WebView，避免把已重建的 Activity 一直拽在内存里。
 */
internal object MermaidRenderEngine {
    private val mutex = Mutex()
    private var renderer: MermaidWebViewRenderer? = null
    private var users = 0

    /**
     * 页面加载/WebView 创建彻底失败后，本轮使用期不再重建。
     * 否则一张坏图失败后，后面每张图都要再花一次 WebView 冷启动与页面加载，滚动会卡死。
     */
    private var unavailable: MermaidFailure? = null

    // 每次「归零 → 重新开始使用」换一代 Job：release 时把还在排队的请求一起取消，
    // 避免它们继续往已销毁的 WebView 上投递。
    private var generation = SupervisorJob()
    private var scope = CoroutineScope(generation + Dispatchers.Main.immediate)

    fun retain() {
        users += 1
    }

    fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        unavailable = null
        renderer?.close()
        renderer = null
        generation.cancel()
        generation = SupervisorJob()
        scope = CoroutineScope(generation + Dispatchers.Main.immediate)
    }

    /**
     * 提交一次渲染。返回的 [Deferred] 属于引擎自己的作用域：调用方取消等待不会打断渲染，
     * 成功结果仍会写进缓存（滚动回来直接命中，不必再画一次）。
     */
    fun render(context: Context, request: MermaidRequest): Deferred<MermaidRenderOutcome> {
        val activeScope = scope
        return activeScope.async {
            unavailable?.let {
                return@async MermaidRenderOutcome.Failure(it, "mermaid webview unavailable")
            }
            mutex.withLock {
                unavailable?.let {
                    return@withLock MermaidRenderOutcome.Failure(it, "mermaid webview unavailable")
                }
                val outcome = try {
                    ensureRenderer(context).render(request)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    // WebView 构造失败（系统 WebView 被禁用/缺失）会在这里抛出；必须变成
                    // 一次失败结果，而不是让 Deferred 异常结束、把调用方永远卡在 Loading。
                    MermaidRenderOutcome.Failure(MermaidFailure.WebViewUnavailable, error.message)
                }
                when (outcome) {
                    is MermaidRenderOutcome.Success -> {
                        MermaidImageCache.put(request.cacheKey, outcome.bitmap)
                        // 落盘与清理放 IO 线程：缓存写失败不影响本次显示。
                        val disk = diskCache(context)
                        withContext(Dispatchers.IO) {
                            disk.write(request.cacheKey, outcome.pngBytes)
                            disk.prune()
                        }
                    }

                    is MermaidRenderOutcome.Failure -> {
                        // 只有「WebView 真的不可用」才锁死整条管线；页面加载超时/单张图失败
                        // 都可能是瞬时的，不能让一张坏图把后面所有图一起判死。
                        if (outcome.failure == MermaidFailure.WebViewUnavailable) {
                            unavailable = outcome.failure
                        }
                    }
                }
                outcome
            }
        }
    }

    /** 磁盘缓存目录（`context.cacheDir/mermaid`），组合层读缓存也用这个入口。 */
    fun diskCache(context: Context): MermaidDiskCache =
        MermaidDiskCache(File(context.cacheDir, MermaidInfo.DISK_CACHE_DIRECTORY))

    private fun ensureRenderer(context: Context): MermaidWebViewRenderer {
        val current = renderer
        // Activity 重建后 Compose 会换 Context；旧 WebView 必须丢掉，否则会一直持有已销毁的 Activity。
        if (current != null && current.context === context) return current
        current?.close()
        return MermaidWebViewRenderer(context).also { renderer = it }
    }
}
