package com.elegantgx.deepseek.render

import io.noties.prism4j.DefaultGrammarLocator
import io.noties.prism4j.Node
import io.noties.prism4j.Prism4j
import io.noties.prism4j.Syntax
import io.noties.prism4j.Text

/**
 * 代码块语法高亮：**只做「分词」，不碰 Compose**。
 *
 * Prism4j 是 Prism.js 的 Java 移植，token 类型（`keyword` / `string` / `comment` …）与 Web 端
 * Prism 同构，所以配色可以直接照 `src/components/markdown/highlight.css` 搬，
 * 不需要另建一套语义（见 `docs/android-render.md` 决定 6）。
 *
 * 输出是按原文偏移切好的一段段文本 + 这段文本的 token 栈（外→内）。分成两步的理由与
 * [MarkdownParser] 相同：这里可用 JVM 单测钉住「区间覆盖原文、别名、未知语言」，
 * 颜色与排版留给 [CodeBlockView]。
 */
object CodeHighlighter {

    /**
     * 语法包放在应用进程里只建一次：`DefaultGrammarLocator` 内部会缓存已构造的语法，
     * 但缓存是普通 HashMap，**只允许 UI 线程调用**（渲染都在组合里，满足）。
     */
    private val locator = DefaultGrammarLocator()
    private val prism = Prism4j(locator)

    /**
     * Web 端 `highlight.ts` 别名表里能落到 Prism4j 语法的部分。
     * 其余别名（`ts`/`rb`/`rs`/`php` …）的语法包没有，查不到就按纯文本显示。
     */
    private val aliases = mapOf(
        "sh" to "bash",
        "zsh" to "bash",
        "py" to "python",
        "c++" to "cpp",
        "cc" to "cpp",
        "cplusplus" to "cpp",
        "cs" to "csharp",
        "c#" to "csharp",
        "golang" to "go",
        "md" to "markdown",
        "mk" to "makefile",
    )

    /** 代码围栏语言名 → 可用的 Prism4j 语法名；不支持时返回 null（按纯文本显示）。 */
    fun grammarName(language: String?): String? {
        // Web 端区分大小写，这里主动放宽（`SQL` / `YAML` 这类写法很常见），差异记在 §8。
        val raw = language?.trim()?.lowercase()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }
            ?: return null
        val name = aliases[raw] ?: raw
        return runCatching { locator.grammar(prism, name)?.name() }.getOrNull()
    }

    /**
     * 分词；[language] 为围栏里的语言名（可能为 null，表示没有写语言）。
     * 返回 null 表示「这种语言不支持」，调用方按纯文本画。
     */
    fun highlight(code: String, language: String?): List<CodeToken>? {
        val name = grammarName(language) ?: return null
        if (code.isEmpty()) {
            return emptyList()
        }
        // 语法包是正则驱动的第三方代码：个别语法在某些输入上可能抛异常，
        // 这不值得让整个消息列表崩掉，降级成纯文本。
        val nodes = runCatching { prism.tokenize(code, name) }.getOrNull() ?: return null
        return collect(code, nodes)
    }

    private fun collect(code: String, nodes: List<Node>): List<CodeToken>? {
        val tokens = ArrayList<CodeToken>()
        val tags = ArrayList<String>()
        var offset = 0

        // 局部递归函数：闭包直接改 offset，省掉把偏移一路传参。
        fun walk(children: List<Node>) {
            for (node in children) {
                when (node) {
                    is Text -> {
                        val literal = node.literal()
                        if (literal.isNotEmpty()) {
                            tokens += CodeToken(offset, offset + literal.length, tags.toList())
                            offset += literal.length
                        }
                    }
                    is Syntax -> {
                        val start = offset
                        val depth = tags.size
                        // 同一节点上 type 在前、alias 在后：配色查表时别名可以覆盖 type
                        // （对应 CSS 里后出现的 `.token.important` 压过 `.token.boolean`）。
                        tags += node.type()
                        node.alias()?.let { tags += it }
                        walk(node.children())
                        if (offset == start && node.matchedString().isNotEmpty()) {
                            // 语法包偶尔给出没有子节点的 token；把整段原文补上，避免漏字。
                            val matched = node.matchedString()
                            tokens += CodeToken(offset, offset + matched.length, tags.toList())
                            offset += matched.length
                        }
                        while (tags.size > depth) {
                            tags.removeAt(tags.size - 1)
                        }
                    }
                    else -> Unit
                }
            }
        }

        walk(nodes)
        if (offset > code.length) {
            // 分词结果比原文还长，说明这套语法与 Prism4j 不匹配；宁可不高亮也不能错位。
            return null
        }
        if (offset < code.length) {
            tokens += CodeToken(offset, code.length, emptyList())
        }
        return tokens
    }
}

/**
 * 一段等宽文本与它的 token 栈。
 *
 * [tags] 是外→内的 token 名（`class-name`、`string` 这类 Prism 名），
 * 颜色由 [CodeBlockView] 按主题查表，未知标记继承外层或默认正文色。
 */
data class CodeToken(
    val start: Int,
    val end: Int,
    val tags: List<String> = emptyList(),
)
