package com.elegantgx.deepseek.render.math

import org.commonmark.node.Block
import org.commonmark.parser.SourceLine
import org.commonmark.parser.beta.InlineContentParser
import org.commonmark.parser.beta.InlineContentParserFactory
import org.commonmark.parser.beta.InlineParserState
import org.commonmark.parser.beta.ParsedInline
import org.commonmark.parser.beta.Scanner
import org.commonmark.parser.block.AbstractBlockParser
import org.commonmark.parser.block.AbstractBlockParserFactory
import org.commonmark.parser.block.BlockContinue
import org.commonmark.parser.block.BlockParserFactory
import org.commonmark.parser.block.BlockStart
import org.commonmark.parser.block.MatchedBlockParser
import org.commonmark.parser.block.ParserState

/**
 * 数学语法的 commonmark 扩展：分隔符、优先级与边界全部照 Web 端
 * `micromark-extension-llm-math`（`singleDollarTextMath: true`）的行为抄。
 *
 * 为什么不用「先预处 markdown 再解析」：那样会把代码块、行内代码、转义里的 `$`/`\(` 一起改掉，
 * 而这些正是 Web 端靠解析器优先级保护的东西。这里挂到 commonmark 的两个扩展点上，
 * 代码块、行内代码、HTML、链接目的地都会在这些扩展之前被吃掉。
 *
 * 实测（对照脚本跑的是 `src/services/markdown/parse.ts` 同一套扩展）支持的写法：
 *
 * | 写法 | 结果 | 说明 |
 * | --- | --- | --- |
 * | `$a$` | 行内 | 一个 `$` 即可（`singleDollarTextMath: true`） |
 * | `$$a$$` 单独一行 | **行内** | 块级要求 `$$` 后面换行；同一行有余下字符的话 micromark 的 meta 遇到 `$` 会让块级构造失败 |
 * | `$$` + 换行 + 内容 + 换行 + `$$` | 块级 | 开栏行 `$$` 之后到行尾是 meta（忽略，`$$asciimath` 同理） |
 * | `\(a\)` | 行内 | 反斜杠 + 圆括号，**行首也是行内**（块级只有 `\[`） |
 * | `\[` + 内容 + `\]` | 块级 | `\[` 在行首；内容可在同一行，`\]` 可在任意行的行尾（前面有内容也行） |
 * | `$$a+b$$` 单独一行 | 行内 | 见上一条 |
 * | `\$` | 文本 | 反斜杠转义优先于公式 |
 * | `$…$` 跨软换行 | 行内 | 不能跨空行（跨段落） |
 * | `` `$a$` `` / 代码块 | 不是公式 | 代码解析先于行内扩展 |
 * | `[citation:N]` | 不受影响 | 角标在模型层处理，数学节点独立 |
 *
 * Web 端「怪癖」也照抄：`$a$$b$` 的 tex 是 `a$$b`（闭合定界符必须与开栏**等长**，不等长的 `$` 串算内容）；
 * `x $$a$ y` 不成公式（紧挨未转义 `$` 的 `$` 不能再开公式）；`$ a $` 裁成 `a`、`$  a  $` 裁成 ` a `
 *（只剥一层 padding）。
 */
internal object MathInlineParserFactory : InlineContentParserFactory {

    override fun getTriggerCharacters(): MutableSet<Char> = mutableSetOf('$', '\\')

    override fun create(): InlineContentParser = MathInlineParser()
}

/**
 * 行内公式解析器。**每个「一段行内内容」创建一个实例并复用到该段的每个触发字符**（commonmark 的约定），
 * 因此可以用实例字段记住「上一个入口是不是 `\$`」，见 [escapedDollarBefore]。
 */
private class MathInlineParser : InlineContentParser {

    /**
     * 上一个被消费的行内内容是不是转义美元 `\$`。
     *
     * 为什么需要它：micromark 的开栏规则是「紧挨未转义 `$` 的 `$` 不能开公式」。反斜杠转义的 `$`
     * 在原文里紧挨着下一个 `$`，但语义上它不是定界符，`\$$a$` 里的 `$a$` 应该能开公式（Web 端实测如此）。
     * 本解析器在 `\` 触发时能看到下一个字符是不是 `$`，而 commonmark 会在失败时把扫描位置复位，
     * 所以可以安全地先看一眼再返回「不处理」，等反斜杠解析器吃掉 `\$` 后，下一个触发位置正好是这里记的 `$`。
     */
    private var escapedDollarBefore = false

    override fun tryParse(state: InlineParserState): ParsedInline? {
        val scanner = state.scanner()
        val escapedDollar = escapedDollarBefore
        escapedDollarBefore = false
        return when (scanner.peek()) {
            '$' -> parseDollar(scanner, escapedDollar)
            '\\' -> parseBackslash(scanner)
            else -> null
        }
    }

    private fun parseDollar(scanner: Scanner, escapedDollar: Boolean): ParsedInline? {
        // 与 micromark 的 `previous` 回调一致：`$$a$` 不会从第二个 `$` 重新解释出一个公式。
        if (scanner.peekPreviousCodePoint() == DOLLAR_CODE && !escapedDollar) {
            return null
        }
        var openRun = 0
        while (scanner.peek() == '$') {
            scanner.next()
            openRun++
        }
        val content = StringBuilder()
        while (true) {
            val c = scanner.peek()
            if (c == Scanner.END) {
                // 未闭合：整个构造失败，原文按普通文本留着（Web 端同样不渲染）。
                return null
            }
            if (c == '$') {
                var closeRun = 0
                while (scanner.peek() == '$') {
                    scanner.next()
                    closeRun++
                }
                if (closeRun == openRun) {
                    val raw = content.toString()
                    return inline(
                        tex = normalize(raw),
                        source = "$".repeat(openRun) + raw + "$".repeat(openRun),
                        scanner = scanner,
                    )
                }
                // 定界符长度不等：这一串 `$` 是内容，继续找（`$a$$b$` → tex `a$$b`）。
                repeat(closeRun) { content.append('$') }
                continue
            }
            if (c == '\n') {
                content.append('\n')
                scanner.next()
                continue
            }
            content.append(c)
            scanner.next()
        }
    }

    private fun parseBackslash(scanner: Scanner): ParsedInline? {
        // 先消费 `\`：失败时 commonmark 会把扫描位置复位，所以这里可以放心试探。
        scanner.next()
        val close = when (scanner.peek()) {
            '(' -> ')'
            '[' -> ']'
            else -> {
                // `\$` 交给反斜杠解析器，但记下来让紧跟着的 `$` 可以开公式。
                escapedDollarBefore = scanner.peek() == '$'
                return null
            }
        }
        val open = if (close == ')') '(' else '['
        // 消费开栏定界符本身；上面的 peek 只是判断类型，冒号后的内容是它**后面**的字符。
        scanner.next()
        val content = StringBuilder()
        while (true) {
            val c = scanner.peek()
            if (c == Scanner.END) {
                return null
            }
            if (c == '\\') {
                scanner.next()
                val next = scanner.peek()
                if (next == close) {
                    scanner.next()
                    val raw = content.toString()
                    return inline(
                        tex = normalize(raw),
                        source = "\\$open$raw\\$close",
                        scanner = scanner,
                    )
                }
                // `\` + 其它字符（含 `\\`）都是内容：TeX 里的转义与换行命令就是靠这个原样带进去的。
                if (next == Scanner.END) {
                    return null
                }
                content.append('\\').append(next)
                scanner.next()
                continue
            }
            if (c == '\n') {
                content.append('\n')
                scanner.next()
                continue
            }
            content.append(c)
            scanner.next()
        }
    }

    private fun inline(tex: String, source: String, scanner: Scanner): ParsedInline =
        ParsedInline.of(
            MathInlineNode().apply {
                this.tex = tex
                this.source = source
            },
            scanner.position(),
        )

    /**
     * 与 micromark-extension-llm-math 的 resolver 一致：内容**首尾都是**空格/换行、且中间有实质字符时，
     * 两端各去掉一个字符。所以 `$ a $` → `a`，而 `$  a  $` → ` a `（它只标一个 padding 事件）。
     */
    private fun normalize(content: String): String {
        if (content.length < 2) {
            return content
        }
        val head = content.first()
        val tail = content.last()
        val headPad = head == ' ' || head == '\n'
        val tailPad = tail == ' ' || tail == '\n'
        if (headPad && tailPad && content.any { it != ' ' && it != '\n' }) {
            return content.substring(1, content.length - 1)
        }
        return content
    }
}

/**
 * 块级公式的起点判定：`$$`（至少两个美元）与 `\[`。
 *
 * 缩进 >= 4 的交回 commonmark 的缩进代码块：Web 端关掉了 `codeIndented`，所以 4 空格缩进的公式
 * 在 Web 上是块级公式、在 Android 上是代码块——这是 §8 已记录的既有差异，不在这一步扩大修。
 */
internal object MathBlockParserFactory : BlockParserFactory {

    override fun tryStart(state: ParserState, matchedBlockParser: MatchedBlockParser): BlockStart? {
        val indent = state.indent
        if (indent >= CODE_BLOCK_INDENT) {
            return null
        }
        val line = state.line.content
        val start = state.nextNonSpaceIndex
        if (start >= line.length) {
            return null
        }
        return when {
            line[start] == '$' -> dollarStart(line, start, indent)
            line[start] == '\\' && start + 1 < line.length && line[start + 1] == '[' ->
                bracketStart(line, start, indent)
            else -> null
        }
    }

    private fun dollarStart(line: CharSequence, start: Int, indent: Int): BlockStart? {
        var end = start
        while (end < line.length && line[end] == '$') {
            end++
        }
        val fenceLength = end - start
        if (fenceLength < 2) {
            return null
        }
        // 开栏行 `$$` 之后到行尾是 meta，忽略；但 micromark 的 meta 遇到 `$` 会让整个块级构造失败，
        // 于是 `$$a$$` 这种单行写法在 Web 端会退回行内公式。这里必须同样放弃，否则两端解析不一致。
        for (i in end until line.length) {
            if (line[i] == '$') {
                return null
            }
        }
        return BlockStart.of(MathBlockParser.dollars(fenceLength, indent)).atIndex(line.length)
    }

    private fun bracketStart(line: CharSequence, start: Int, indent: Int): BlockStart? {
        // `\[` 之后同一行的空白不算内容（Web 端也先吃空白），内容从下一个非空白字符开始。
        var contentStart = start + 2
        while (contentStart < line.length && (line[contentStart] == ' ' || line[contentStart] == '\t')) {
            contentStart++
        }
        return BlockStart.of(MathBlockParser.bracket(indent)).atIndex(contentStart)
    }
}

/**
 * 块级公式解析器。两种开栏共用「内容按行收集、用 `\n` 拼起来」的模型：
 *
 * - `$$`：开栏行余下内容全是 meta（丢弃），内容从下一行开始；关栏行必须只有空白 + 至少开栏长度的 `$` + 空白。
 * - `\[`：开栏行余下内容就是第一行内容；关栏 `\]` 可以在行首（任意缩进）也可以在内容行行尾（其后只允许空白）。
 *
 * 值的前后处理对齐 `mdast-util-math`：块级值 = 内容行用 `\n` 拼接；开栏行是空的时候不额外记空行
 *（`\[\na\n\]` → `a`，`\[\n\na\n\]` → `\na`），这等价于它「去掉首尾各一个换行」的规则。
 */
internal class MathBlockParser private constructor(
    private val kind: Kind,
    private val fenceLength: Int,
    private val fenceIndent: Int,
) : AbstractBlockParser() {

    internal enum class Kind { DOLLARS, BRACKET }

    private val block = MathBlockNode()
    private val lines = ArrayList<String>()
    private var firstLine = true
    private var closed = false

    override fun getBlock(): Block = block

    override fun tryContinue(state: ParserState): BlockContinue? {
        if (closed) {
            // 关栏在上一次 addLine 里已经吃掉（`\]` 可以在内容行行尾），这一行不属于公式。
            // 返回 null（= BlockContinue.none）让 commonmark 关掉本块、把这一行重新交给别的块解析器。
            return null
        }
        val line = state.line.content
        if (kind == Kind.DOLLARS && isDollarClosing(line, state.index, fenceLength)) {
            // 关栏整行消费掉（与围栏代码块一致），不用 addLine。
            return BlockContinue.finished()
        }
        // 内容行：去掉与开栏行同量的缩进。实测 Web 端就是去掉开栏缩进这么多空格，
        // 比开栏缩进更深的空格会留在内容里（`  $$\n    a\n  $$` → `  a`）。
        var newIndex = state.index
        var strip = fenceIndent
        while (strip > 0 && newIndex < line.length && line[newIndex] == ' ') {
            newIndex++
            strip--
        }
        return BlockContinue.atIndex(newIndex)
    }

    override fun addLine(line: SourceLine) {
        if (closed) {
            return
        }
        val text = line.content.toString()
        if (firstLine) {
            firstLine = false
            // `$$` 的开栏行（meta）与「`\[` 后面直接换行」都会送进来一个空串，都不该记成内容行。
            if (text.isEmpty()) {
                return
            }
            if (kind == Kind.BRACKET) {
                appendBracketLine(text)
                return
            }
        }
        when (kind) {
            Kind.DOLLARS -> lines += text
            Kind.BRACKET -> appendBracketLine(text)
        }
    }

    override fun closeBlock() {
        block.tex = lines.joinToString("\n")
        // 空公式降级时至少要显示点原文，否则界面上是空白（见 docs §6「任何情况都不许留白」）。
        block.source = when (kind) {
            Kind.DOLLARS -> "$".repeat(fenceLength)
            Kind.BRACKET -> "\\[ \\]"
        }
    }

    /**
     * 关栏行判定：跳过空白后是至少 [fenceLength] 个 `$`，其后只剩空白。
     * `$$\na\n$$ tail` 之类不算关栏（实测 Web 会把整段吞进公式），所以末尾必须干净。
     */
    private fun isDollarClosing(line: CharSequence, from: Int, fenceLength: Int): Boolean {
        var i = from
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) {
            i++
        }
        if (i >= line.length || line[i] != '$') {
            return false
        }
        var end = i
        while (end < line.length && line[end] == '$') {
            end++
        }
        if (end - i < fenceLength) {
            return false
        }
        while (end < line.length) {
            if (line[end] != ' ' && line[end] != '\t') {
                return false
            }
            end++
        }
        return true
    }

    private fun appendBracketLine(text: String) {
        val close = findBracketClosing(text)
        if (close < 0) {
            lines += text
            return
        }
        val prefix = text.substring(0, close)
        // 关栏行可以任意缩进（Web 在 codeIndented 关闭时不限制），纯空白的 prefix 是缩进而不是内容。
        if (prefix.isNotEmpty() && prefix.any { it != ' ' && it != '\t' }) {
            lines += prefix
        }
        closed = true
    }

    companion object {
        fun dollars(fenceLength: Int, fenceIndent: Int): MathBlockParser =
            MathBlockParser(Kind.DOLLARS, fenceLength, fenceIndent)

        fun bracket(fenceIndent: Int): MathBlockParser = MathBlockParser(Kind.BRACKET, 1, fenceIndent)

        /**
         * 找 `\]` 关栏：返回反斜杠的位置，找不到返回 -1。其后只允许空白。
         *
         * `\` + 非 `]` 的两字符按内容跳过（`\alpha` 这种命令不会把后面的 `]` 吃掉），
         * 与行内 `\(...\)` 的转义处理保持一致。
         */
        private fun findBracketClosing(text: String): Int {
            var i = 0
            while (i < text.length) {
                if (text[i] == '\\' && i + 1 < text.length && text[i + 1] == ']') {
                    var rest = i + 2
                    while (rest < text.length && (text[rest] == ' ' || text[rest] == '\t')) {
                        rest++
                    }
                    if (rest == text.length) {
                        return i
                    }
                    i += 2
                    continue
                }
                i++
            }
            return -1
        }
    }
}

/** commonmark 的缩进代码块宽度（4 列）；块级公式起点与围栏代码块同一判据。 */
private const val CODE_BLOCK_INDENT = 4

/** 美元符号的代码点。Scanner 的 peekPreviousCodePoint/peekCodePoint 返回的是 Int 代码点。 */
private const val DOLLAR_CODE = '$'.code
