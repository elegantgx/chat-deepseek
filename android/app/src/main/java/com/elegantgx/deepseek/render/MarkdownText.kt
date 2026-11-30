package com.elegantgx.deepseek.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.halilibo.richtext.ui.BlockQuote
import com.halilibo.richtext.ui.FormattedList
import com.halilibo.richtext.ui.Heading
import com.halilibo.richtext.ui.HorizontalRule
import com.halilibo.richtext.ui.ListType
import com.halilibo.richtext.ui.RichTextScope
import com.halilibo.richtext.ui.Table
import com.halilibo.richtext.ui.material3.RichText
import com.halilibo.richtext.ui.string.RichTextString
import com.halilibo.richtext.ui.string.Text as RichTextStringText
import com.halilibo.richtext.ui.string.richTextString
import com.halilibo.richtext.ui.string.withFormat

/**
 * 正文 Markdown 的 Compose 渲染入口。
 *
 * 只用 HaliLib 的排版原语（RichTextString / Heading / FormattedList / Table），
 * **AST 遍历与块分派是自己写的**（[MarkdownParser]）：这样加自定义节点、按块给稳定 key、
 * 以后换渲染实现（数学、Mermaid）都不用改库源码，也不需要 fork。代码块是高亮过的
 * [CodeBlockView]，没有用 HaliLib 的 CodeBlock（它只收纯文本、没法上色）。
 *
 * 这一轮按 `docs/android-render.md` §11：第 2 步的段落/标题/列表/引用/表格排版，
 * 第 3 步的代码块高亮（[CodeBlockView]）已经接上；公式、Mermaid 是第 4–5 步。
 */
@Composable
fun MarkdownText(
    markdown: String,
    sources: List<CitationSource> = emptyList(),
    modifier: Modifier = Modifier,
) {
    if (markdown.isBlank()) {
        return
    }
    val blocks = remember(markdown, sources) { MarkdownParser.parse(markdown, sources) }
    if (blocks.isEmpty()) {
        return
    }
    // HaliLib 的 RichText 取 LocalTextStyle；正文按 bodyLarge 排版，与纯文本阶段的行高一致。
    ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
        RichText(modifier = modifier) {
            blocks.forEach { RenderBlock(it) }
        }
    }
}

@Composable
private fun RichTextScope.RenderBlock(block: MdBlock) {
    when (block) {
        is MdBlock.Paragraph -> RichTextStringText(block.inlines.toRichTextString())
        // Markdown 的 h1–h6 对应 HaliLib 的 0–5 级。
        is MdBlock.Heading -> Heading(level = (block.level - 1).coerceAtLeast(0)) {
            RichTextStringText(block.inlines.toRichTextString())
        }
        // 代码块自带背景、语言角标与复制按钮，不复用 HaliLib 的 CodeBlock（它只收纯文本）。
        is MdBlock.CodeBlock -> CodeBlockView(code = block.code, language = block.language)
        is MdBlock.BlockQuote -> BlockQuote {
            block.blocks.forEach { RenderBlock(it) }
        }
        is MdBlock.ListBlock -> FormattedList(
            listType = if (block.ordered) ListType.Ordered else ListType.Unordered,
            items = block.items,
            startIndex = (block.start - 1).coerceAtLeast(0),
        ) { item ->
            item.task?.let { checked ->
                // Web 的任务列表把勾选框画成正文里的字形，这里同样不额外造控件。
                RichTextStringText(richTextString { append(if (checked) "☑  " else "□  ") })
            }
            item.blocks.forEach { RenderBlock(it) }
        }
        is MdBlock.Table -> RenderTable(block)
        MdBlock.ThematicBreak -> HorizontalRule()
        is MdBlock.Literal -> RichTextStringText(richTextString { append(block.text) })
    }
}

@Composable
private fun RichTextScope.RenderTable(table: MdBlock.Table) {
    Table(
        headerRow = if (table.header.isEmpty()) {
            null
        } else {
            {
                table.header.forEach { inlines ->
                    cell { RichTextStringText(inlines.toRichTextString()) }
                }
            }
        },
        bodyRows = {
            table.rows.forEach { cells ->
                row {
                    cells.forEach { inlines ->
                        cell { RichTextStringText(inlines.toRichTextString()) }
                    }
                }
            }
        },
    )
}

private fun List<MdInline>.toRichTextString(): RichTextString = richTextString { appendInlines(this@toRichTextString) }

private fun RichTextString.Builder.appendInlines(inlines: List<MdInline>) {
    inlines.forEach { inline ->
        when (inline) {
            is MdInline.Text -> append(inline.text)
            is MdInline.Bold -> withFormat(RichTextString.Format.Bold) { appendInlines(inline.children) }
            is MdInline.Italic -> withFormat(RichTextString.Format.Italic) { appendInlines(inline.children) }
            is MdInline.CodeSpan -> withFormat(RichTextString.Format.Code) { append(inline.text) }
            // 链接交给 Compose 的 LinkAnnotation；Compose 默认用系统浏览器/mailto 打开。
            is MdInline.Link -> withFormat(RichTextString.Format.Link(inline.url)) {
                appendInlines(inline.children)
            }
            is MdInline.Citation -> withFormat(RichTextString.Format.Superscript) {
                append(inline.number.toString())
            }
        }
    }
}
