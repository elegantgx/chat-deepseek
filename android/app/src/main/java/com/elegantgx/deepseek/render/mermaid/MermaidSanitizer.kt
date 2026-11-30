package com.elegantgx.deepseek.render.mermaid

/**
 * Mermaid 源码的净化，行为与 Web 端 `src/services/markdown/mermaid.ts` 的 `sanitizeMermaid`
 * **逐字对齐**：把 `<img ` / `<image ` 的 `<` 转义成 `&lt;`，让它们进入 SVG 后只是文本。
 *
 * 为什么必须做：Mermaid 源码来自模型，属于不可信输入。mermaid 的 strict 模式已经会清掉
 * 一些危险标签，但图片标签是「外链请求」的入口（安全策略之外的兜底），Web 端在渲染前先转义，
 * 这里照抄同一规则，避免两端行为分叉。
 */
internal object MermaidSanitizer {
    // 与 Web 的正则同义：`<` 后紧跟 img/image 再跟一个空白符才算标签。大小写不敏感，
    // 只转义开头的 `<`，标签其余部分原样保留（变成字面文本）。
    private val imageTag = Regex("<((?:img|image)\\s+)", RegexOption.IGNORE_CASE)

    fun sanitize(code: String): String =
        imageTag.replace(code) { match -> "&lt;" + match.groupValues[1] }
}
