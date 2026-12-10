package com.elegantgx.deepseek.ui.i18n

import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import com.elegantgx.deepseek.data.text.logText
import org.junit.Assert.assertEquals
import org.junit.Test

class UiTextResolveTest {

    private fun fakeResolve(text: UiText): String = when (text) {
        is UiText.Raw -> text.text
        is UiText.Res -> "res#${text.id}"
    }

    @Test
    fun `内层 UiText 先解析成字符串`() {
        val args = listOf("head" to UiText.raw("搜索：a"), "count" to 2)
        assertEquals(listOf("head" to "搜索：a", "count" to 2), resolveNestedArgs(args, ::fakeResolve))
    }

    @Test
    fun `内层 Res 也按调用方的规则解析`() {
        val args = listOf("label" to UiText.Res(42))
        assertEquals(listOf("label" to "res#42"), resolveNestedArgs(args, ::fakeResolve))
    }

    @Test
    fun `非 UiText 参数原样保留`() {
        val args = listOf("count" to 3, "name" to "小明", "flag" to null)
        assertEquals(args, resolveNestedArgs(args, ::fakeResolve))
    }

    @Test
    fun `空参数返回空表`() {
        assertEquals(emptyList<Pair<String, Any?>>(), resolveNestedArgs(emptyList(), ::fakeResolve))
    }

    @Test
    fun `日志只记资源 id，不把中文写进诊断`() {
        assertEquals("res:101", UiText.Res(101, listOf("count" to 3)).logText())
        assertEquals("服务端原话", UiText.raw("服务端原话").logText())
    }

    @Test
    fun `UiTextException 的 message 是诊断投影`() {
        val error = UiTextException(UiText.Res(101), cause = IllegalStateException("x"))
        assertEquals("res:101", error.message)
        assertEquals(UiText.Res(101), error.text)
        assertEquals("x", error.cause?.message)
    }
}
