package com.elegantgx.deepseek.render

/**
 * 把「上一拍格式化过的前缀」之后新到的文本，原样接进模型。
 *
 * 流式呈现是**文本连续、格式化定帧**：正文每来一段就追加（不解析 markdown），
 * 每 250ms 才把当时的前缀整段解析、排版一次。如果尾巴单独成段渲染，每个 tick 都会
 * 出现一次段落断缝；所以这里把尾巴接到最后一个块里，让文字在视觉上连续。
 *
 * 尾巴是**纯文本**：不解析 `**`、围栏、公式、链接。只有等下一拍把它并入前缀，
 * 才会按 markdown 排版。半截标记因此只会在「拍点」短暂出现，下一拍自愈。
 *
 * 接不进去的情况（表格、块级公式、分隔线、字面块，或围栏已经闭合）就新起一个纯文本段落；
 * 这是极少见的中间态，下一拍并入前缀后会恢复正常结构。
 */
internal fun List<MdBlock>.appendPlainTail(prefix: String, tail: String): List<MdBlock> {
    if (tail.isEmpty()) return this
    if (isEmpty()) return paragraphOf(tail)

    val last = last()
    // 围栏未闭合时，空行也是代码内容；必须在「空行分段」之前判断。
    if (last is MdBlock.CodeBlock && fenceOpen(prefix)) {
        val code = if (endsWithLineBreak(prefix)) last.code + "\n" + tail else last.code + tail
        return dropLast(1) + last.copy(code = code)
    }
    if (endsWithBlankLine(prefix)) return this + paragraphOf(tail)

    return when (last) {
        is MdBlock.Paragraph -> {
            val text = if (endsWithLineBreak(prefix)) "\n$tail" else tail
            dropLast(1) + last.copy(inlines = last.inlines + MdInline.Text(text))
        }
        // 标题行没换行 = 还在写标题；换了行就属于下一段。
        is MdBlock.Heading -> if (endsWithLineBreak(prefix)) {
            this + paragraphOf(tail)
        } else {
            dropLast(1) + last.copy(inlines = last.inlines + MdInline.Text(tail))
        }
        is MdBlock.ListBlock -> appendToList(last, prefix, tail)
        is MdBlock.BlockQuote -> {
            val blocks = last.blocks.appendPlainTail(prefix, tail)
            dropLast(1) + last.copy(blocks = blocks)
        }
        // 围栏已闭合：后面来的文字是下一段。
        is MdBlock.CodeBlock -> this + paragraphOf(tail)
        is MdBlock.Table, is MdBlock.Math, MdBlock.ThematicBreak, is MdBlock.Literal ->
            this + paragraphOf(tail)
    }
}

private fun appendToList(
    list: MdBlock.ListBlock,
    prefix: String,
    tail: String,
): List<MdBlock> {
    if (list.items.isEmpty()) return listOf(list, MdBlock.Paragraph(listOf(MdInline.Text(tail))))
    val lastItem = list.items.last()
    val blocks = lastItem.blocks.appendPlainTail(prefix, tail)
    val items = list.items.dropLast(1) + lastItem.copy(blocks = blocks)
    return listOf(list.copy(items = items))
}

private fun paragraphOf(tail: String): List<MdBlock> =
    listOf(MdBlock.Paragraph(listOf(MdInline.Text(tail))))

private val BLANK_LINE_END = Regex("""\n[ \t]*\n[ \t]*$""")

/** 围栏起止都算；奇数个表示最后一段代码还没闭合。 */
private val FENCE_START = Regex("""^[ \t]*(```+|~~~+)""")

private fun endsWithBlankLine(prefix: String): Boolean = BLANK_LINE_END.containsMatchIn(prefix)

private fun endsWithLineBreak(prefix: String): Boolean = prefix.endsWith("\n")

private fun fenceOpen(prefix: String): Boolean =
    prefix.lineSequence().count { FENCE_START.containsMatchIn(it) } % 2 == 1
