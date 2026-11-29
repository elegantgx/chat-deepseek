package com.elegantgx.deepseek.data.history

/**
 * `src/utils/url.ts` 的 `isWebUrl`：来自服务端或归档的链接只接受 HTTP / HTTPS。
 *
 * 不做完整解析——这里只回答「能不能当链接用」。Web 用 `new URL(value).protocol`，
 * 对非 ASCII 域名会转成 punycode 后接受，而 `java.net.URI` 会直接抛异常；
 * 按协议头判断反而与浏览器结论一致（`http:foo` 在浏览器里也是合法的绝对 URL）。
 */
fun isWebUrl(value: String): Boolean {
    val text = value.trim()
    val schemeLength = when {
        text.startsWith("http:", ignoreCase = true) -> 5
        text.startsWith("https:", ignoreCase = true) -> 6
        else -> return false
    }
    // 只有协议头（`http:`）在浏览器里也会抛错，必须有后续内容。
    return text.length > schemeLength
}
