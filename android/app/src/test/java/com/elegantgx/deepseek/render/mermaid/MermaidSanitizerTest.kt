package com.elegantgx.deepseek.render.mermaid

import org.junit.Assert.assertEquals
import org.junit.Test

class MermaidSanitizerTest {

    @Test
    fun `img 与 image 标签的开头尖括号被转义`() {
        assertEquals("&lt;img src=x onerror=alert(1)>", MermaidSanitizer.sanitize("<img src=x onerror=alert(1)>"))
        assertEquals("&lt;image href=x />", MermaidSanitizer.sanitize("<image href=x />"))
    }

    @Test
    fun `大小写不敏感`() {
        assertEquals("&lt;IMG SRC=x>", MermaidSanitizer.sanitize("<IMG SRC=x>"))
        assertEquals("&lt;Image href=x>", MermaidSanitizer.sanitize("<Image href=x>"))
    }

    @Test
    fun `同一段源码里的多个图片标签都转义，且转义幂等`() {
        val code = "<img a> 中间文本 <image b> 结尾 <IMG c>"
        val once = MermaidSanitizer.sanitize(code)
        assertEquals("&lt;img a> 中间文本 &lt;image b> 结尾 &lt;IMG c>", once)
        assertEquals(once, MermaidSanitizer.sanitize(once))
    }

    @Test
    fun `没有空白符的标签不算图片标签，与 Web 正则一致`() {
        assertEquals("<img>", MermaidSanitizer.sanitize("<img>"))
        assertEquals("<image>", MermaidSanitizer.sanitize("<image>"))
        assertEquals("<img/>", MermaidSanitizer.sanitize("<img/>"))
    }

    @Test
    fun `其它标签与普通文本不动`() {
        val code = "flowchart TD\n  A[<b>粗体?</b>] --> B\n  click A \"<div>\""
        assertEquals(code, MermaidSanitizer.sanitize(code))
    }

}
