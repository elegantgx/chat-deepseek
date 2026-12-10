package com.elegantgx.deepseek.render.math

import androidx.annotation.StringRes
import com.elegantgx.deepseek.R

/**
 * 公式渲染失败的分类（对齐 docs/android-render.md §6）：源码降级后要能看出坏在哪一步，
 * 日志/上报用 [code]（与 Web/文档一致的稳定字符串，界面不显示）。
 */
enum class MathFailure(val code: String) {
    /** TeX 解析失败：未定义命令、未知环境、括号不配对等。 */
    TEX_PARSE_ERROR("tex_parse_error"),

    /** 空表达式：`$ $`、`\(\)`、`$$` 这种，JLaTeXMath 只会画出空白。 */
    EMPTY_EXPRESSION("empty_expression"),

    /** 排版阶段出错：解析过了但 TeXIcon 的尺寸不可用或绘制时抛异常。 */
    LAYOUT_ERROR("layout_error"),

    /** 超出可用宽度：行内不做横向滚动/缩字，直接降级显示源码。 */
    TOO_LARGE("too_large"),

    /** 渲染器不可用：字体资源/初始化失败（例如 init provider 没跑起来）。 */
    RENDERER_UNAVAILABLE("renderer_unavailable"),
    ;

    /** 块级公式降级时的轻提示资源 id；枚举不碰 Context，取句由渲染层完成。 */
    @StringRes
    fun hintRes(): Int = when (this) {
        EMPTY_EXPRESSION -> R.string.android_math_empty
        TOO_LARGE -> R.string.android_math_too_large
        TEX_PARSE_ERROR -> R.string.android_math_tex_parse_error
        LAYOUT_ERROR -> R.string.android_math_layout_error
        RENDERER_UNAVAILABLE -> R.string.android_math_renderer_unavailable
    }
}

/** 失败判定的纯逻辑（不碰 Android 位图/JLaTeXMath 状态），可在 JVM 单测里钉住。 */
object MathFailureClassifier {

    /** 源码本身是否渲染不出东西：空白 tex 与空公式一样必须降级，否则界面上是看不见的缺口。 */
    fun forSource(tex: String): MathFailure? =
        if (tex.isBlank()) MathFailure.EMPTY_EXPRESSION else null

    /** 行内公式位图宽是否放不下：[maxWidthPx] <= 0 表示宽度未知，不判超宽（宁可溢出一次）。 */
    fun forWidth(widthPx: Int, maxWidthPx: Int): MathFailure? =
        if (maxWidthPx > 0 && widthPx > maxWidthPx) MathFailure.TOO_LARGE else null

    /** TeXIcon 量出了非正尺寸：正常公式不会这样，归排版错误。 */
    fun forIntrinsicSize(widthPx: Int, heightPx: Int): MathFailure? =
        if (widthPx <= 0 || heightPx <= 0) MathFailure.LAYOUT_ERROR else null

    /** 渲染异常 → 分类。按类名而非 `is` 判断，避免 JVM 单测 classpath 加载不到 JLaTeXMath 的异常类。 */
    fun forThrowable(error: Throwable): MathFailure = when (error.javaClass.simpleName) {
        // TeX 源码本身的问题（ParseException 继承 JMathTeXException）。
        "ParseException",
        "JMathTeXException",
        -> MathFailure.TEX_PARSE_ERROR
        "EmptyFormulaException" -> MathFailure.EMPTY_EXPRESSION
        // 字体/配置资源坏了或没初始化：AAR 资源没起来时抛 NoClassDefFoundError 等。
        "NullPointerException",
        "NoClassDefFoundError",
        "ExceptionInInitializerError",
        "UnsatisfiedLinkError",
        "XMLResourceParseException",
        "ResourceParseException",
        -> MathFailure.RENDERER_UNAVAILABLE
        else -> MathFailure.LAYOUT_ERROR
    }
}
