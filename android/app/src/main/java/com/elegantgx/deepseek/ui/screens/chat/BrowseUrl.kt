package com.elegantgx.deepseek.ui.screens.chat

import java.net.URI

/**
 * 站内浏览（43）的地址判据：只放行 http / https 的绝对网页地址。
 *
 * 返回**去掉首尾空白后的原地址**，不合法返回 null。两条硬条件：
 * - scheme 必须是 http / https：`javascript:`、`intent:`、`file:`、`content:`、`data:`
 *   一律拒绝——网页里的一个链接就可能让 WebView 执行脚本或跳去别的应用；
 * - host 必须非空：`https:///path`、`https://` 这类没有主机的地址只会得到空白页。
 *
 * 用 `java.net.URI` 按 RFC 解析，而不是手写前后缀判断：`HTTPS://` 的大小写、带端口的
 * authority、`http:example.com` 这种 opaque 形式都由它判；手写 `startsWith("https://")`
 * 会同时漏掉前者、放过后者。含空格或未编码中文的地址会抛 `URISyntaxException`——
 * 服务端给的网页地址都是编码过的，抛了就当非法，不做「猜一个能用的地址」的兜底。
 *
 * 不做重拼（比如把 scheme 转小写）：路径与查询已由服务端编码好，原样交给 WebView 最稳；
 * scheme 大小写在 HTTP 里本来就不敏感。
 */
internal fun browseUrlOrNull(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrBlank()) return null
    return trimmed
}
