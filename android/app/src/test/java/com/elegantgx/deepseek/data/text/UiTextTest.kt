package com.elegantgx.deepseek.data.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * [UiText] 只是「文案的描述」，取值在界面层；这里钉住数据类语义与日志投影。
 */
class UiTextTest {

    @Test
    fun `Res 带参数按值比较`() {
        assertEquals(
            UiText.Res(101, listOf("count" to 3)),
            UiText.Res(101, listOf("count" to 3)),
        )
        assertNotEquals(
            UiText.Res(101, listOf("count" to 3)),
            UiText.Res(101, listOf("count" to 4)),
        )
        assertEquals(UiText.Res(101), UiText.res(101))
    }

    @Test
    fun `Raw 保留外部原文`() {
        assertEquals(UiText.Raw("服务端原话"), UiText.raw("服务端原话"))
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
