package com.elegantgx.deepseek.render

/**
 * 无语言围栏（或缩进代码块）的 Mermaid 兜底识别。
 *
 * 为什么需要：围栏写成 ` ``` ` 不带 `mermaid`、或者代码块被列表/引用缩进后降级成
 * `IndentedCodeBlock` 时，解析层拿不到语言名，之前就会当成普通代码块永远不出图。
 *
 * 判据刻意保守：`flowchart` / `graph` 必须带方向（`LR`/`TD`…），避免把
 * `graph = build_graph()` 这种普通代码误判；其余类型只认 Mermaid 专属的首行关键字。
 * 显式语言不是 `mermaid` 的代码块不走这里（例如 ` ```text` 里放 Mermaid，按用户标注处理）。
 */
private val FLOW_WITH_DIRECTION = Regex(
    """^(?:flowchart|flowchart-elk|graph)[ \t]+(?:TB|TD|BT|RL|LR)(?:[ \t;]|$)""",
)

private val MERMAID_KEYWORDS = setOf(
    "sequenceDiagram",
    "classDiagram",
    "classDiagram-v2",
    "stateDiagram",
    "stateDiagram-v2",
    "erDiagram",
    "gitGraph",
    "quadrantChart",
    "requirementDiagram",
    "C4Context",
    "C4Container",
    "C4Component",
    "C4Dynamic",
    "C4Deployment",
    "sankey-beta",
    "xychart-beta",
    "block-beta",
    "packet-beta",
    "architecture-beta",
)

internal fun looksLikeMermaid(code: String): Boolean {
    val firstLine = code.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("%%") }
        ?: return false
    if (FLOW_WITH_DIRECTION.containsMatchIn(firstLine)) return true
    val keyword = firstLine.substringBefore(' ').substringBefore('\t')
    return keyword in MERMAID_KEYWORDS
}
