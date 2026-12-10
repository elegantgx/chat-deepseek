package com.elegantgx.deepseek.ui.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTemplateTest {

    @Test
    fun `替换单个与多个占位符，重复出现全部替换`() {
        assertEquals("找到 3 个网页", formatTemplate("找到 {count} 个网页", "count" to 3))
        assertEquals(
            "已导入 2 / 5 个会话",
            formatTemplate("已导入 {done} / {total} 个会话", "done" to 2, "total" to 5),
        )
        assertEquals("x-x-x", formatTemplate("{name}-{name}-{name}", "name" to "x"))
    }

    @Test
    fun `缺参数时保留占位符原文`() {
        assertEquals("你好 {name}", formatTemplate("你好 {name}"))
        assertEquals("你好 小明，{count} 条", formatTemplate("你好 {name}，{count} 条", "name" to "小明"))
    }

    @Test
    fun `非字符串非数字参数保留占位符`() {
        assertEquals("{flag}", formatTemplate("{flag}", "flag" to true))
        assertEquals("{value}", formatTemplate("{value}", "value" to null))
    }

    @Test
    fun `百分号与引号与换行不被二次格式化`() {
        val template = "100% 完成\nSay \"hi\" to {name}\n路径 C:\\tmp"
        assertEquals(
            "100% 完成\nSay \"hi\" to 小明\n路径 C:\\tmp",
            formatTemplate(template, "name" to "小明"),
        )
    }

    @Test
    fun `没有占位符或非 word 花括号原样保留`() {
        assertEquals("普通文案", formatTemplate("普通文案", "name" to "小明"))
        assertEquals("{} {a b} x", formatTemplate("{} {a b} {name}", "name" to "x"))
    }
}
