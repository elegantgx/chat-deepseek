package com.elegantgx.deepseek.data.auth

import kotlinx.serialization.Serializable

/**
 * 落盘的 cookie 集合：**按 host 分组，原样保存 `Set-Cookie` 头**。
 *
 * 不自己定义 cookie 的字段结构，是因为 RFC 6265 的细节（Domain/Path/Secure/SameSite/
 * Max-Age 与 Expires 并存）已经被 OkHttp 的 `Cookie` 解对了；这里只存原文，读回来再交给它解析，
 * 免得手写一份半对的解析器，在 `SameSite`、`Max-Age` 这种地方出偏差。
 *
 * cookie 本身**不区分端口**：本机服务每次启动端口都变，凭据必须按 host 复用，否则每次重启都要重新登录。
 */
@Serializable
data class StoredCookies(
    val hosts: List<StoredHost> = emptyList(),
) {

    fun setCookieFor(host: String): List<String> =
        hosts.firstOrNull { it.host == host }?.setCookie.orEmpty()

    /** 用新的 `Set-Cookie` 列表**替换**该 host 的全量内容；其它 host 原样保留。 */
    fun replacing(host: String, setCookie: List<String>): StoredCookies =
        copy(hosts = hosts.filterNot { it.host == host } + StoredHost(host, setCookie))
}

@Serializable
data class StoredHost(
    val host: String,
    /** 每条是 `name=value; Path=/; ...` 形式的原始 `Set-Cookie` 值。 */
    val setCookie: List<String>,
)
