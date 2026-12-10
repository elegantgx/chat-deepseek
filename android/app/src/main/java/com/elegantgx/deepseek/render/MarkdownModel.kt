package com.elegantgx.deepseek.render

import androidx.compose.runtime.Immutable

/**
 * 正文的中间模型：只描述结构、不含 Compose 类型，[MarkdownParser] 负责「AST → 模型」（可 JVM 单测），
 * [MarkdownText] 只负责「模型 → Compose」。与 Web 端 `MarkdownAstRenderer.tsx` 的节点集合一一对应。
 *
 * 标 `@Immutable` 是给 Compose 的稳定性承诺：流式重解析出内容相等的新实例时，没变的块能被跳过。
 */
@Immutable
sealed interface MdBlock {

    /** 段落；软/硬换行都折成正文里的 `\n`。 */
    data class Paragraph(val inlines: List<MdInline>) : MdBlock

    /** 标题；[level] 是 Markdown 的 1–6 级（HaliLib 用 0 起算，渲染时减一）。 */
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock

    /** 代码块。[language] 是围栏里写的语言名（原样，可能为 null）。 */
    data class CodeBlock(val code: String, val language: String?) : MdBlock

    /**
     * 块级公式。[tex] 交给 JLaTeXMath；[source] 是含定界符的原文，只在空/失败时降级显示，
     * 保证任何失败都不留白（docs §6）。
     */
    data class Math(val tex: String, val source: String) : MdBlock

    data class BlockQuote(val blocks: List<MdBlock>) : MdBlock

    /** 列表。[start] 对无序列表无意义；[ListItem.task] 为 null 表示普通项。 */
    data class ListBlock(
        val ordered: Boolean,
        val start: Int,
        val items: List<ListItem>,
    ) : MdBlock

    data class ListItem(
        val blocks: List<MdBlock>,
        /** GFM 任务列表：null = 普通项，true/false = 勾选状态。 */
        val task: Boolean? = null,
    )

    /** GFM 表格。[header] 可能为空（只有表体）。 */
    data class Table(
        val header: List<List<MdInline>>,
        val rows: List<List<List<MdInline>>>,
    ) : MdBlock

    data object ThematicBreak : MdBlock

    /** 按字面显示的块（原始 HTML、链接/脚注定义）；Web 同样只显示原始文本、不进视图树。 */
    data class Literal(val text: String) : MdBlock
}

@Immutable
sealed interface MdInline {

    data class Text(val text: String) : MdInline

    data class Bold(val children: List<MdInline>) : MdInline

    data class Italic(val children: List<MdInline>) : MdInline

    /** 行内代码；只有等宽字体与底色，不做语法高亮。 */
    data class CodeSpan(val text: String) : MdInline

    /** 已过协议白名单的链接；页内锚点与非法地址在解析阶段就退化成文字。 */
    data class Link(val url: String, val children: List<MdInline>) : MdInline

    /** 正文引用角标 `[citation:N]`；N 已确认存在（来源不存在时整段删除）。 */
    data class Citation(val number: Int) : MdInline

    /** 行内公式；[tex] 与 [source] 语义同 [MdBlock.Math]。 */
    data class Math(val tex: String, val source: String) : MdInline
}
