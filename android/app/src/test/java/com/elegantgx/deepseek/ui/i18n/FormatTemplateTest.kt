package com.elegantgx.deepseek.ui.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 占位符替换语义（与 Web `createTranslate` 对齐）：
 * 缺参数保留原文、重复占位符全换、`%`/引号/换行不被二次格式化。
 */
class FormatTemplateTest {

    @Test
    fun `替换单个占位符`() {
        assertEquals("找到 3 个网页", formatTemplate("找到 {count} 个网页", "count" to 3))
    }

    @Test
    fun `多个占位符各自替换`() {
        assertEquals(
            "已导入 2 / 5 个会话",
            formatTemplate("已导入 {done} / {total} 个会话", "done" to 2, "total" to 5),
        )
    }

    @Test
    fun `同一个占位符出现多次全部替换`() {
        assertEquals("x-x-x", formatTemplate("{name}-{name}-{name}", "name" to "x"))
    }

    @Test
    fun `缺参数时保留占位符原文`() {
        assertEquals("你好 {name}", formatTemplate("你好 {name}"))
        assertEquals("你好 小明，{count} 条", formatTemplate("你好 {name}，{count} 条", "name" to "小明"))
    }

    @Test
    fun `非字符串非数字参数保留占位符`() {
        // Web 端只替换 string/number；传 Boolean/对象时同样不动，避免两边行为漂移。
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
    fun `没有占位符时原样返回`() {
        assertEquals("普通文案", formatTemplate("普通文案"))
        assertEquals("普通文案", formatTemplate("普通文案", "name" to "小明"))
    }

    @Test
    fun `非 word 字符的花括号不当作占位符`() {
        assertEquals("{} {a b} x", formatTemplate("{} {a b} {name}", "name" to "x"))
    }
}
