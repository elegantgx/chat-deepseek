package com.elegantgx.deepseek.render

import com.elegantgx.deepseek.render.math.MathFailure
import com.elegantgx.deepseek.render.math.MathFailureClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MathFailureTest {

    @Test
    fun `空公式、宽度未知与非正尺寸的判定边界`() {
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forSource(""))
        assertEquals(MathFailure.EMPTY_EXPRESSION, MathFailureClassifier.forSource(" \n "))
        assertNull(MathFailureClassifier.forSource("\\frac{1}{2}"))

        assertNull(MathFailureClassifier.forWidth(10_000, 0))
        assertNull(MathFailureClassifier.forWidth(10_000, Int.MAX_VALUE))

        assertEquals(MathFailure.LAYOUT_ERROR, MathFailureClassifier.forIntrinsicSize(0, 10))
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
        assertEquals(MathFailure.entries.size, hints.toSet().size)
    }

    private fun assertTrueCode(value: String) {
        org.junit.Assert.assertTrue(value.isNotBlank())
    }
}
