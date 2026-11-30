package com.elegantgx.deepseek.render.math

import org.commonmark.node.CustomBlock
import org.commonmark.node.CustomNode

/**
 * commonmark AST 里的数学节点。
 *
 * 为什么要有自定义节点而不是在解析完的文本上做正则替换：`$`/`\(` 的语义与代码块、行内代码、
 * 转义、引用角标互相影响（见 `docs/android-render.md` §6 与 `src/services/markdown/parse.ts`），
 * 在原文上替换会把代码块里的美元符号也一起改掉。走 commonmark 的扩展点，才能让它的优先级规则
 * （代码 > 数学 > 普通文本）替我们兜住这些情况。
 *
 * 节点字段：
 * - [tex]：交给 JLaTeXMath 的源码（已按 Web 端规则裁掉首尾 padding）；
 * - [source]：原文（含定界符）。只在 tex 为空或渲染失败时用来降级显示，保证任何情况都不留白。
 */
internal class MathBlockNode : CustomBlock() {
    var tex: String = ""
    var source: String = ""
}

internal class MathInlineNode : CustomNode() {
    var tex: String = ""
    var source: String = ""
}
