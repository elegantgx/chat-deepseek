package com.elegantgx.deepseek.ui.i18n

import com.elegantgx.deepseek.data.text.UiText
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 嵌套参数解析是界面层唯一的「逻辑」：内层 [UiText] 先变成字符串，其它类型原样交给
 * `formatTemplate`。JVM 单测只钉这一层，真正的 `Context.getString` 在真机/集成层。
 */
class UiTextResolveTest {

    private fun fakeResolve(text: UiText): String = when (text) {
        is UiText.Raw -> text.text
        is UiText.Res -> "res#${text.id}"
    }

    @Test
    fun `内层 UiText 先解析成字符串`() {
        val args = listOf("head" to UiText.raw("搜索：a"), "count" to 2)
        assertEquals(
            listOf("head" to "搜索：a", "count" to 2),
            resolveNestedArgs(args, ::fakeResolve),
        )
    }

    @Test
    fun `内层 Res 也按调用方的规则解析`() {
        val args = listOf("label" to UiText.Res(42))
        assertEquals(
            listOf("label" to "res#42"),
            resolveNestedArgs(args, ::fakeResolve),
        )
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
}
