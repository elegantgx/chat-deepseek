package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.render.math.MathFailure
import com.elegantgx.deepseek.render.math.MathFailureClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 失败分类的纯逻辑单测（`docs/android-render.md` §6）。
 *
 * 这部分不能进 Android 位图渲染，但「什么算空、多宽算超宽、异常归哪一类」是纯函数，
 * 必须用 JVM 单测钉住：改判据时测试会红，而不是等真机上看到一个白块。
 */
class MathFailureTest {

    @Test
    fun `空与全空白表达式判为空公式`() {
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forSource(""))
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forSource(" "))
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forSource(" \n "))
        assertNull(MathFailureClassifier.forSource("x"))
        assertNull(MathFailureClassifier.forSource("\\frac{1}{2}"))
    }

    @Test
    fun `宽度超过可用宽度判为太宽`() {
        assertEquals(MathFailure.TOO_LARGE, MathFailureClassifier.forWidth(101, 100))
        assertEquals(MathFailure.TOO_LARGE, MathFailureClassifier.forWidth(1000, 100))
        assertNull(MathFailureClassifier.forWidth(100, 100))
        assertNull(MathFailureClassifier.forWidth(99, 100))
    }

    @Test
    fun `可用宽度未知时不判太宽`() {
        // 0/Int.MAX_VALUE 是「量不到可用宽度」的哨兵（BlockWithConstraints 无界时），宁可溢出一次也不误降级。
        assertNull(MathFailureClassifier.forWidth(10_000, 0))
        assertNull(MathFailureClassifier.forWidth(10_000, Int.MAX_VALUE))
    }

    @Test
    fun `非正尺寸判为排版错误`() {
        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forIntrinsicSize(0, 10))
        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forIntrinsicSize(10, 0))
        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forIntrinsicSize(-1, 10))
        assertNull(MathFailureClassifier.forIntrinsicSize(10, 10))
    }

    /** 与 JLaTeXMath 的 `ParseException` 同名，用来验证「按类名分类」不用真的加载 AAR 里的类。 */
    private class ParseException(message: String) : Exception(message)

    /** 与 JLaTeXMath 的 `EmptyFormulaException` 同名。 */
    private class EmptyFormulaException : Exception()

    private class XMLResourceParseException : Exception()

    @Test
    fun `TeX 解析异常判为解析失败`() {
        assertEquals(MathFailure.TEX_PARSE_ERROR, MathFailureClassifier.forThrowable(ParseException("unknown command")))
    }

    @Test
    fun `空公式异常判为空表达式`() {
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forThrowable(EmptyFormulaException()))
    }

    @Test
    fun `渲染器没初始化判为渲染器不可用`() {
        // JLaTeXMathAndroid#context 在 init provider 没跑起来时抛的 NPE；资源缺失时是这些 Error。
        assertEquals(
            MathFailure.RENDERER_UNAVAILABLE,
            MathFailureClassifier.forThrowable(NullPointerException("Please call `#init(Context)`")),
        )
        assertEquals(MathFailure.RENDERER_UNAVAILABLE, MathFailureClassifier.forThrowable(NoClassDefFoundError()))
        assertEquals(MathFailure.RENDERER_UNAVAILABLE, MathFailureClassifier.forThrowable(ExceptionInInitializerError()))
        assertEquals(MathFailure.RENDERER_UNAVAILABLE, MathFailureClassifier.forThrowable(XMLResourceParseException()))
    }

    @Test
    fun `其它异常归为排版错误`() {
        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forThrowable(IllegalStateException("boom")))
        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forThrowable(RuntimeException("boom")))
    }

    @Test
    fun `每个失败枚举都有非空的上报码与提示资源`() {
        val hints = MathFailure.entries.map { failure ->
            assertTrueCode(failure.code)
            failure.hintRes().also { assertTrue("提示资源 id 不能是 0", it != 0) }
        }
        // 五个失败分类各有各的提示，不能因为复制粘贴退化成同一句。
        assertEquals(MathFailure.entries.size, hints.toSet().size)
    }

    private fun assertTrueCode(value: String) {
        org.junit.Assert.assertTrue(value.isNotBlank())
    }
}
