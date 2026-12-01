package com.elegantgx.deepseek.render

import androidx.compose.runtime.Immutable

/**
 * 正文的中间模型：**只描述结构，不含 Compose 类型**。
 *
 * 分两层的理由：commonmark 的 AST 以 Java 节点树的形式存在，直接拿来画就把「行为对齐表」
 * （见 `docs/android-render.md` §8）钉死在了 UI 代码里，没法用 JVM 单测验；这里先收敛成
 * 一份纯数据，[MarkdownParser] 负责「AST → 模型」（可测），[MarkdownText] 只负责「模型 → Compose」。
 *
 * 与 Web 端 `MarkdownAstRenderer.tsx` 的节点集合一一对应；Mermaid 是第 5 步，这里没有对应节点。
 *
 * 标 `@Immutable` 是给 Compose 的稳定性承诺（数据类 + 只读 List，代码里从不原地改）：
 * 流式每拍会重新解析出内容相等的新实例，标注后没变的块能被 `MarkdownBlock` 直接跳过，
 * 不必每拍把前面的块重新测量一遍。
 */
@Immutable
sealed interface MdBlock {

    /** 段落。软换行与硬换行都折成正文里的 `\n`（Compose 的 Text 会换行，与 Web 的 `<br>` 等价）。 */
    data class Paragraph(val inlines: List<MdInline>) : MdBlock

    /** 标题；[level] 是 Markdown 的 1–6 级（HaliLib 用 0 起算，渲染时减一）。 */
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock

    /** 代码块。[language] 是围栏里写的语言名（原样，可能为 null），高亮按它查 [CodeHighlighter]。 */
    data class CodeBlock(val code: String, val language: String?) : MdBlock

    /**
     * 块级公式（`$$…$$` 或 `\[…\]`）。
     *
     * [tex] 是交给 JLaTeXMath 的源码；[source] 是原文（含定界符），只在公式为空/渲染失败时
     * 降级显示用——`docs/android-render.md` §6 要求任何失败都不许留白，而空公式的 tex 恰恰是空串。
     * 公式是位图，行内混排与基线对齐由 `render/math/` 处理。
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

    /**
     * 按字面显示的块：原始 HTML、链接/脚注定义。
     *
     * Web 端对这类节点的判据是「显示原始 markdown 文本、不进入视图树」，这里同样只当文字。
     */
    data class Literal(val text: String) : MdBlock
}

@Immutable
sealed interface MdInline {

    data class Text(val text: String) : MdInline

    data class Bold(val children: List<MdInline>) : MdInline

    data class Italic(val children: List<MdInline>) : MdInline

    /** 行内代码。代码高亮是第 3 步，这一轮只有等宽字体与底色。 */
    data class CodeSpan(val text: String) : MdInline

    /** 已过协议白名单的链接；页内锚点与非法地址在解析阶段就退化成文字。 */
    data class Link(val url: String, val children: List<MdInline>) : MdInline

    /** 正文引用角标 `[citation:N]`；N 已确认存在（来源不存在时整段删除）。 */
    data class Citation(val number: Int) : MdInline

    /**
     * 行内公式（`$…$`、`$$…$$` 同行、`\(…\)`、`\[…\]` 行内）。
     *
     * 与 [MdBlock.Math] 同构：[tex] 给 JLaTeXMath，[source] 是含定界符的原文，仅空/失败时降级显示。
     * 位图由 `render/math/` 渲染后嵌入 HaliLib 的文本流（见 `MarkdownText.kt` 的说明）。
     */
    data class Math(val tex: String, val source: String) : MdInline
}
