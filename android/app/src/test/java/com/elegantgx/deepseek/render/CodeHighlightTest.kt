package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 代码高亮的分词契约：区间必须首尾相接覆盖原文、别名要落到实际语法、不支持的语言一律纯文本。
 *
 * 这些断言钉的是「Prism4j 的输出能被安全地贴 SpanStyle」——一旦某套语法返回的偏移与原文对不上，
 * 颜色就会错位到别的字上，比不高亮更难看，所以宁可在测试里红掉。
 */
class CodeHighlightTest {

    private fun tokensOf(code: String, language: String?): List<CodeToken> {
        val tokens = CodeHighlighter.highlight(code, language)
        assertNotNull("$language 应该能高亮", tokens)
        return tokens!!
    }

    /** 区间有序、非空、无空隙、不越过原文。 */
    private fun assertCovers(code: String, language: String) {
        val tokens = tokensOf(code, language)
        var expected = 0
        tokens.forEach { token ->
            assertEquals("$language 的区间必须首尾相接", expected, token.start)
            assertTrue("$language 的区间不能为空", token.end > token.start)
            expected = token.end
        }
        assertEquals("$language 的 token 必须铺满整段原文", code.length, expected)
    }

    @Test
    fun `支持的语法都能铺满整段原文`() {
        val samples = mapOf(
            "kotlin" to "fun main() {\n    val x = 1\n}\n",
            "java" to "class A { int x = 1; }\n",
            "python" to "def f(x):\n    return x + 1\n",
            "javascript" to "const f = (a) => a + 1\n",
            "json" to "{\"a\": 1, \"b\": [true, null]}\n",
            "yaml" to "a: 1\nb:\n  - c: \"s\"\n",
            "bash" to "echo \"hi\" | grep -q h\n",
            "markup" to "<div class=\"a\">text &amp; <br/></div>\n",
            "css" to ".a > :hover { color: red; }\n",
            "sql" to "SELECT * FROM t WHERE a = 'x';\n",
            "go" to "package main\n\nfunc main() {}\n",
            "cpp" to "int main() { return 0; }\n",
            "csharp" to "public class A : B { }\n",
            "dart" to "void main() { print('x'); }\n",
            "swift" to "let x: Int = 1\n",
            "scala" to "object A { def f(x: Int) = x }\n",
            "groovy" to "def f(x) { println \"x=\$x\" }\n",
            "clojure" to "(defn f [x] (str \"x\" x))\n",
            "markdown" to "# H\n\n**b** `c` [l](u)\n",
            "diff" to "--- a/f\n+++ b/f\n@@ -1 +1 @@\n-old\n+new\n",
            "ini" to "[s]\na=1\n",
            "latex" to "\\documentclass{article}\n",
            "makefile" to "all:\n\techo hi\n",
            "git" to "diff --git a/f b/f\n",
            "csv" to "a,b\n1,2\n",
            "jsonp" to "f({\"a\":1})\n",
            "regex" to "a+b*[0-9]\n",
            "basic" to "10 PRINT \"HI\"\n",
            "haxe" to "class A { }\n",
        )
        samples.forEach { (language, code) -> assertCovers(code, language) }
    }

    @Test
    fun `没有语法包的语言一律纯文本`() {
        // Web 端白名单里有，但 Prism4j 分支没有这些语法包；按纯文本显示，不报错、不错位。
        listOf("typescript", "ts", "tsx", "rust", "ruby", "php", "toml", "docker", "graphql", "mermaid")
            .forEach { assertNull("$it 不应高亮", CodeHighlighter.highlight("x = 1", it)) }
        assertNull("没写语言按纯文本", CodeHighlighter.highlight("plain", null))
    }

    @Test
    fun `别名落到 Prism4j 已有的语法`() {
        assertEquals("bash", CodeHighlighter.grammarName("sh"))
        assertEquals("bash", CodeHighlighter.grammarName("zsh"))
        assertEquals("python", CodeHighlighter.grammarName("py"))
        assertEquals("cpp", CodeHighlighter.grammarName("c++"))
        assertEquals("csharp", CodeHighlighter.grammarName("cs"))
        assertEquals("go", CodeHighlighter.grammarName("golang"))
        assertEquals("markdown", CodeHighlighter.grammarName("md"))
        assertEquals("makefile", CodeHighlighter.grammarName("mk"))
        // 没有语法包的别名仍然查不到。
        assertNull(CodeHighlighter.grammarName("ts"))
        assertNull(CodeHighlighter.grammarName("rust"))
    }

    @Test
    fun `语言名大小写不敏感`() {
        // Web 端区分大小写；Android 主动放宽（`SQL` / `YAML` 很常见），差异记在 §8。
        assertEquals("kotlin", CodeHighlighter.grammarName("Kotlin"))
        assertEquals("yaml", CodeHighlighter.grammarName("YAML"))
        assertEquals("sql", CodeHighlighter.grammarName("SQL"))
    }

    @Test
    fun `Kotlin 的关键字 字符串 注释 数字都归到对应 token`() {
        val code = "// 注释\nval s = \"hi\"\nval n = 42\nfun f() = n"
        val tokens = tokensOf(code, "kotlin")
        val runs = tokens.map { code.substring(it.start, it.end) to it.tags }

        fun tagsOf(part: String): List<String> =
            runs.first { (text, _) -> text == part }.second

        assertTrue("keyword" in tagsOf("val"))
        assertTrue("keyword" in tagsOf("fun"))
        assertTrue("comment" in tagsOf("// 注释"))
        assertTrue("number" in tagsOf("42"))
        assertTrue("string" in tagsOf("\"hi\""))
    }

    @Test
    fun `模板字符串里的插值保留外层 string-literal 标签`() {
        val code = "val s = \"hi \$name\""
        val tokens = tokensOf(code, "kotlin")
        val runs = tokens.map { code.substring(it.start, it.end) to it.tags }
        // `$name` 被拆成 `$` 与 `name` 两段；外层是 string-literal（含 interpolation），
        // 所以插值段既带着 string-literal 也带着自己的 interpolation / expression。
        val dollar = runs.first { (text, _) -> text == "$" }.second
        val name = runs.first { (text, _) -> text == "name" }.second
        assertTrue("interpolation" in dollar)
        assertTrue("punctuation" in dollar)
        assertTrue("interpolation" in name)
        assertTrue("expression" in name)
        assertTrue("string-literal" in dollar)
    }

    @Test
    fun `空代码块不会返回 null`() {
        assertEquals(emptyList<CodeToken>(), CodeHighlighter.highlight("", "kotlin"))
        assertNull("不支持的语言即使是空串也按纯文本", CodeHighlighter.highlight("", "rust"))
    }
}
