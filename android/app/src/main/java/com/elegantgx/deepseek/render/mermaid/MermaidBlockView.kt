package com.elegantgx.deepseek.render.mermaid

import com.elegantgx.deepseek.R
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.render.CodeBlockView
import com.elegantgx.deepseek.ui.LocalDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "MermaidRenderer"

/**
 * 正文里的 Mermaid 块：缓存命中直接出图；没命中就交给离屏 WebView 画成 PNG。
 *
 * 流程（顺序即优先级）：
 * 1. 内存缓存（按像素字节数 LRU）→ 同步出图，不创建 WebView；
 * 2. 磁盘 PNG 缓存 → IO 线程读+解码后出图，仍不创建 WebView；
 * 3. 离屏 WebView 渲染（串行队列）；
 * 4. 任何失败都降级为「原代码块 + 图表渲染失败」，并把 cacheKey 记入失败集合，滚动回来不再重试。
 *
 * 宽度用 `BoxWithConstraints` 拿真实可用宽度（气泡/列表约束），按它算缓存键与 canvas 像素；
 * 渲染中先按源码行数占位，图回来再替换，避免整段文字跳动。
 */
@Composable
internal fun MermaidBlockView(
    code: String,
    modifier: Modifier = Modifier,
) {
    val dark = LocalDarkTheme.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.toFloat()

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        // maxWidth 可能无界（Infinity）；此时退回屏幕宽度，避免 roundToPx 溢出成负数。
        val maxWidthValue = maxWidth.value
        val availableWidthDp = if (maxWidthValue.isFinite() && maxWidthValue > 0f) maxWidthValue else screenWidthDp
        val availableWidthPx = remember(availableWidthDp, density.density) {
            MermaidSizing.displayWidthPx(availableWidthDp, density.density)
        }
        val cacheKey = remember(code, dark, availableWidthPx, density.density) {
            MermaidCacheKey.of(code = code, dark = dark, widthPx = availableWidthPx, density = density.density)
        }

        // 初值直接查内存缓存：命中时不闪占位。失败集合也在这里查，滚动回来直接降级、不再拉 WebView。
        var state by remember(cacheKey) {
            val cached = MermaidImageCache.get(cacheKey)
            mutableStateOf<MermaidUiState>(
                when {
                    cached != null -> MermaidUiState.Ready(cached.asImageBitmap())
                    code.isBlank() || MermaidFailureStore.isFailed(cacheKey) -> MermaidUiState.Failed
                    else -> MermaidUiState.Loading
                },
            )
        }
        // 重试时改这个值，让 LaunchedEffect 重新跑一次；cacheKey 不变时它不会自己重启。
        var attempt by remember(cacheKey) { mutableStateOf(0) }

        // 只要这张图还在组合里就保留引擎（WebView），滚动时不必每张图重新加载 2.6MB 的 mermaid.min.js。
        DisposableEffect(Unit) {
            MermaidRenderEngine.retain()
            onDispose { MermaidRenderEngine.release() }
        }

        LaunchedEffect(cacheKey, attempt) {
            if (state !is MermaidUiState.Loading) return@LaunchedEffect

            // 磁盘缓存先试：命中就不创建 WebView。磁盘/解码都放 IO 线程，不卡主线程。
            val cachedPng = withContext(Dispatchers.IO) { MermaidRenderEngine.diskCache(context).read(cacheKey) }
            if (cachedPng != null) {
                val cachedBitmap = withContext(Dispatchers.IO) { decodePng(cachedPng) }
                if (cachedBitmap != null) {
                    MermaidImageCache.put(cacheKey, cachedBitmap)
                    state = MermaidUiState.Ready(cachedBitmap.asImageBitmap())
                    return@LaunchedEffect
                }
            }

            // 源码 sanitize 只做一次；WebView 会持有 mermaid 全局状态，引擎保证一次只画一张。
            val outcome = try {
                MermaidRenderEngine.render(
                    context = context,
                    request = MermaidRequest(
                        cacheKey = cacheKey,
                        code = MermaidSanitizer.sanitize(code),
                        dark = dark,
                        displayWidthPx = availableWidthPx,
                        density = density.density,
                    ),
                ).await()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // 引擎构造 WebView / 调度器抛异常时，Deferred 会以异常结束；没有这层兜底，
                // 组合里的协程直接死掉，state 会永远停在 Loading，看起来就是「一直转圈/空白」。
                Log.w(TAG, "mermaid renderer crashed", error)
                MermaidRenderOutcome.Failure(MermaidFailure.WebViewUnavailable, error.message)
            }
            state = when (outcome) {
                is MermaidRenderOutcome.Success -> MermaidUiState.Ready(outcome.bitmap.asImageBitmap())
                is MermaidRenderOutcome.Failure -> {
                    Log.w(
                        TAG,
                        "mermaid render failed: ${outcome.failure}" +
                            " message=${outcome.message.orEmpty()}" +
                            " codeChars=${code.length} widthPx=$availableWidthPx",
                    )
                    MermaidFailureStore.markFailed(cacheKey)
                    MermaidUiState.Failed
                }
            }
        }

        when (val current = state) {
            MermaidUiState.Loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MermaidSizing.placeholderHeightDp(code).dp),
            )

            is MermaidUiState.Ready -> {
                // 位图像素 / density 就是它该占的 dp：小图不被拉大，大图已被压到可用宽度。
                val displayWidthDp = MermaidSizing
                    .displayWidthDp(current.image.width, density.density, availableWidthDp)
                    .coerceAtLeast(1f)
                Image(
                    bitmap = current.image,
                    contentDescription = null,
                    modifier = Modifier.width(displayWidthDp.dp),
                    contentScale = ContentScale.Fit,
                )
            }

            MermaidUiState.Failed -> MermaidFallback(code) {
                // 页面加载超时/WebView 临时不可用这类失败是瞬时的；重试前清掉失败记忆，
                // 并触发一次新的 LaunchedEffect（只改 state 不会重启协程）。
                MermaidFailureStore.clear(cacheKey)
                state = MermaidUiState.Loading
                attempt += 1
            }
        }
    }
}

/**
 * 失败降级：原代码块 + 一行小字 + 重试。
 *
 * 失败可能是瞬时的（页面加载超时、WebView 刚被重建），所以给一个显式重试入口；
 * 源码本身已经整块显示，不需要再做「点开看源码」。
 */
@Composable
private fun MermaidFallback(code: String, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        CodeBlockView(code = code, language = "mermaid")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.android_mermaid_render_fail),
                modifier = Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) {
                Text(
                    stringResource(R.string.retry),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** PNG 解码；OOM/坏数据都返回 null，由调用方降级。 */
private fun decodePng(bytes: ByteArray): Bitmap? = runCatching {
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

private sealed interface MermaidUiState {
    data object Loading : MermaidUiState

    data class Ready(val image: ImageBitmap) : MermaidUiState

    data object Failed : MermaidUiState
}
