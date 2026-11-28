package com.elegantgx.deepseek.data.net

import kotlinx.serialization.Serializable

/**
 * `/api/v1` 用到的数据结构。
 *
 * 全部字段带默认值 + `ignoreUnknownKeys`：服务端加字段不能让客户端崩，也不能让客户端因为
 * 少一个可选字段就读不出来。这是上游会持续演进的前提下唯一的活法。
 */
@Serializable
data class ApiUser(
    val id: String = "",
    val username: String = "",
    val avatar: String = "",
    val groups: List<String> = emptyList(),
    val disabled: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/**
 * 一次已认证的会话。[csrf] **只在内存里**：它随会话变化，落盘的只有 cookie（见 CredentialStore）。
 */
data class Session(
    val user: ApiUser,
    val csrf: String,
    /** 服务端给的会话过期时间（毫秒）；用于「不请求也知道过期」。 */
    val expiresAt: Long,
    val hasApiKey: Boolean,
)

/** `POST /auth/login` 与 `GET /auth/me` 的响应体；me 多一个 hasApiKey。 */
@Serializable
internal data class SessionBody(
    val user: ApiUser = ApiUser(),
    val csrf: String = "",
    val expiresAt: Long = 0,
    val hasApiKey: Boolean = false,
)
