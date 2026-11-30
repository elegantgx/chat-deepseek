package com.elegantgx.deepseek.render.math

import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.scilab.forge.jlatexmath.TeXConstants
import org.scilab.forge.jlatexmath.TeXFormula
import ru.noties.jlatexmath.awt.AndroidGraphics2D
import ru.noties.jlatexmath.awt.Color

/**
 * 渲染结果。[Rendered] 带位图与基线信息，[Failed] 带失败枚举，调用方据此降级显示源码。
 */
internal sealed interface MathRenderOutcome {
    data class Rendered(val image: MathImage) : MathRenderOutcome
    data class Failed(val failure: MathFailure) : MathRenderOutcome
}

/**
 * 一张公式位图。
 *
 * [aboveBaselinePx] 是公式基线以上的高度（= 整高 - 深度）。行内公式的占位盒只按它预留，
 * 深度那部分画在盒子下面（理由见 `MathViews.kt` 的 INLINE_RESERVE_ONLY_ABOVE_BASELINE）。
 * 注意它包含 JLaTeXMath 给图标加的 0.18em 上下留白，所以不会贴边。
 */
internal class MathImage(
    val widthPx: Int,
    val heightPx: Int,
    val aboveBaselinePx: Int,
    val bitmap: ImageBitmap,
) {
    /** LRU 的计量口径：位图内存 ≈ 宽 × 高 × 4（ARGB_8888）。 */
    val byteCount: Int get() = widthPx * heightPx * 4
}

/**
 * TeX → 位图。Android 专用（JLaTeXMath 的字体走 AssetManager、绘制走 Canvas），不进 JVM 单测；
 * 「什么算失败」的判据都在 [MathFailureClassifier] 里，可以单测。
 *
 * 缓存策略：进程级 [LruCache]，键是「源码 + 字号 + 颜色 + 行内/块级样式」。
 * 为什么不用纯 `remember`：聊天列表滚动时 item 会反复进出组合，`remember` 随之销毁；
 * 而 JLaTeXMath 的解析 + 首次字体加载是这条链路里最贵的一步。四个键都是位图的实际输入：
 * 主题色决定前景色（深浅色切换要重画），字号决定排版，行内/块级决定 TeX 样式（text/display），
 * 少了任何一个都会串图。上限 8MB：一屏公式远小于它，超了按 LRU 丢最旧的即可。
 */
internal object MathRenderer {

    /**
     * 公式字号相对正文的倍数。
     *
     * 数学字体的 x-height/字重与正文字体不同，按 1.0 倍排出来并排看会偏小；1.05 是观感折中，
     * 也是任务允许的 1.0–1.1 区间中值偏保守的位置（真机上觉得大可再调，只影响这一个常量）。
     */
    const val FONT_SCALE = 1.05f

    /** 单边上限：防止离谱的公式（深嵌套分式）先分配出一个几百 MB 的位图再被拦。 */
    private const val MAX_BITMAP_SIDE = 4096

    private val cache = object : LruCache<String, MathRenderOutcome>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: MathRenderOutcome): Int = when (value) {
            is MathRenderOutcome.Rendered -> value.image.byteCount
            is MathRenderOutcome.Failed -> 64
        }
    }

    /**
     * 渲染（或从缓存取）一个公式。[display] 为 true 用 TeX 的 display 样式（块级），
     * false 用 text 样式（行内）——与 KaTeX 的 `displayMode` 一致。
     *
     * 失败也会进缓存：坏公式在滚动/重组时不该反复触发一次解析异常。
     */
    fun render(tex: String, textSizePx: Float, colorArgb: Int, display: Boolean): MathRenderOutcome {
        MathFailureClassifier.forSource(tex)?.let { return MathRenderOutcome.Failed(it) }
        if (textSizePx <= 0f) {
            return MathRenderOutcome.Failed(MathFailure.LAYOUT_ERROR)
        }
        val key = cacheKey(tex, textSizePx, colorArgb, display)
        cache.get(key)?.let { return it }
        val outcome = build(tex, textSizePx, colorArgb, display)
        cache.put(key, outcome)
        return outcome
    }

    private fun build(tex: String, textSizePx: Float, colorArgb: Int, display: Boolean): MathRenderOutcome {
        return try {
            val formula = TeXFormula(tex)
            val icon = formula.createTeXIcon(
                (if (display) TeXConstants.STYLE_DISPLAY else TeXConstants.STYLE_TEXT),
                textSizePx,
            )
            icon.setForeground(Color(colorArgb))
            val width = icon.iconWidth
            val height = icon.iconHeight
            val sized = MathFailureClassifier.forIntrinsicSize(width, height)
                ?: if (width > MAX_BITMAP_SIDE || height > MAX_BITMAP_SIDE) {
                    MathFailure.TOO_LARGE
                } else {
                    null
                }
            if (sized != null) {
                return MathRenderOutcome.Failed(sized)
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val graphics = AndroidGraphics2D()
            graphics.setCanvas(Canvas(bitmap))
            icon.paintIcon(null, graphics, 0, 0)
            // getIconDepth 含底部留白；基线以上的高度用它反推，行内对齐需要。
            val depth = icon.iconDepth.coerceIn(0, height)
            MathRenderOutcome.Rendered(
                MathImage(
                    widthPx = width,
                    heightPx = height,
                    aboveBaselinePx = (height - depth).coerceAtLeast(1),
                    bitmap = bitmap.asImageBitmap(),
                ),
            )
        } catch (error: Throwable) {
            // 包住 Throwable：渲染器初始化失败时抛的是 Error（NoClassDefFoundError 等），
            // 不能让一条坏公式把整个正文渲染打断；降级显示源码即可。
            MathRenderOutcome.Failed(MathFailureClassifier.forThrowable(error))
        }
    }

    private fun cacheKey(tex: String, textSizePx: Float, colorArgb: Int, display: Boolean): String {
        val size = (textSizePx * 100f).toInt()
        return "${if (display) "block" else "inline"}|$size|$colorArgb|$tex"
    }
}
