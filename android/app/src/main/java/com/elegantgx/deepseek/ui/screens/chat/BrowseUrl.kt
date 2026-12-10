package com.elegantgx.deepseek.ui.screens.chat

import java.net.URI

/**
 * 站内浏览的地址判据：只放行绝对 http/https 地址（host 非空），其余一律 null。
 * 用 `java.net.URI` 按 RFC 判 scheme/authority，避免手写前后缀漏 `HTTPS://` 与放过 opaque 形式；
 * 解析失败（空格、未编码中文）即非法，不做「猜一个能用的地址」的兜底。返回原地址，不重拼。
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
