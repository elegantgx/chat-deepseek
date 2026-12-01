package com.elegantgx.deepseek.render.math

import androidx.annotation.StringRes
import com.elegantgx.deepseek.R

/**
 * 公式渲染失败的分类，对齐 `docs/android-render.md` §6 对齐 OpenAI 的那一套。
 *
 * 为什么不用一句「渲染失败」：源码降级之后没法从界面上看出是哪一步坏了——
 * 是 TeX 写错（`\foo` 未定义）、公式为空、排版崩了、太宽放不下，还是渲染器根本没起来。
 * 枚举先分开，界面按它选提示文案，后续要上报/埋点也只差一个消费者。
 *
 * [code] 是与 Web/文档一致的稳定字符串，界面上不显示，日志与上报用它。
 */
enum class MathFailure(val code: String) {
    /** TeX 解析失败：未定义命令、未知环境、括号不配对等。 */
    TEX_PARSE_ERROR("tex_parse_error"),

    /** 空表达式：`$ $`、`\(\)`、`$$` 这种，JLaTeXMath 只会画出空白。 */
    EMPTY_EXPRESSION("empty_expression"),

    /** 排版阶段出错：解析过了但 TeXIcon 的尺寸不可用或绘制时抛异常。 */
    LAYOUT_ERROR("layout_error"),

    /** 超出可用宽度：v1 不做横向滚动/缩字，直接降级显示源码。 */
    TOO_LARGE("too_large"),

    /** 渲染器不可用：字体资源/初始化失败（例如 init provider 没跑起来）。 */
    RENDERER_UNAVAILABLE("renderer_unavailable"),
    ;

    /**
     * 块级公式降级时显示的轻提示资源 id。行内公式不加这一行（见 `MathViews.kt` 的说明）。
     *
     * 枚举本身不持有文案、也不碰 Context：分类是纯逻辑（JVM 可测），
     * 具体取哪句话由渲染层的 `stringResource` 完成。
     */
    @StringRes
    fun hintRes(): Int = when (this) {
        EMPTY_EXPRESSION -> R.string.android_math_empty
        TOO_LARGE -> R.string.android_math_too_large
        TEX_PARSE_ERROR -> R.string.android_math_tex_parse_error
        LAYOUT_ERROR -> R.string.android_math_layout_error
        RENDERER_UNAVAILABLE -> R.string.android_math_renderer_unavailable
    }
}

/**
 * 失败判定的纯逻辑：不碰 Android 位图/JLaTeXMath 状态，因此能在 JVM 单测里钉住。
 *
 * 渲染器（[MathRenderer]）只负责「把 TeX 变成位图」并把异常交回来，判据全部收在这里，
 * 这样「什么算空、多宽算超宽、异常归哪类」都只有一处，改策略不用动绘制代码。
 */
object MathFailureClassifier {

    /**
     * 源码本身是否就渲染不出东西。
     *
     * `isBlank()` 而不是 `isEmpty()`：`$ $` 与 `$  $` 的 tex 是空白串，JLaTeXMath 画出来是空位图，
     * 与空公式一样必须降级，否则界面上就是一个看不见的缺口。
     */
    fun forSource(tex: String): MathFailure? =
        if (tex.isBlank()) MathFailure.EMPTY_EXPRESSION else null

    /**
     * 行内公式位图宽是否放不下。[maxWidthPx] <= 0 表示「可用宽度未知」，此时不判超宽
     * （宁可让它自然溢出一次，也不要错误降级）。
     *
     * 只用于行内：行内公式混在文本流里，没法单独横向滚动，超宽只能降级源码；
     * 块级公式改为横向滚动（见 `MathViews.kt` 的 `MathBlockView`），不再走这个判据。
     */
    fun forWidth(widthPx: Int, maxWidthPx: Int): MathFailure? =
        if (maxWidthPx > 0 && widthPx > maxWidthPx) MathFailure.TOO_LARGE else null

    /** TeXIcon 量出了非正尺寸：正常公式不会这样，归排版错误。 */
    fun forIntrinsicSize(widthPx: Int, heightPx: Int): MathFailure? =
        if (widthPx <= 0 || heightPx <= 0) MathFailure.LAYOUT_ERROR else null

    /**
     * 渲染阶段抛出的异常 → 分类。
     *
     * 按**类名**而不是 `is` 判断：JLaTeXMath 的 `ParseException`/`EmptyFormulaException`
     * 在 AAR 里，JVM 单测的 classpath 不一定能加载它们；按类名判还能让单测用同名异常覆盖到。
     * 调用方只有 [MathRenderer]，它拿到的异常一定来自 JLaTeXMath，不会误伤业务异常。
     */
    fun forThrowable(error: Throwable): MathFailure = when (error.javaClass.simpleName) {
        // TeX 源码本身的问题（ParseException 继承 JMathTeXException）。
        "ParseException",
        "JMathTeXException",
        -> MathFailure.TEX_PARSE_ERROR
        "EmptyFormulaException" -> MathFailure.EMPTY_EXPRESSION
        // 字体/配置资源坏了或没初始化：JLaTeXMathAndroid#context 抛 NPE，AAR 资源没起来时
        // 则是 NoClassDefFoundError 或 ExceptionInInitializerError；XML 配置解析失败同理。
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
