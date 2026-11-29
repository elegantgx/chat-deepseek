package com.elegantgx.deepseek.data.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 一次设置读取的结果：偏好 + 服务端是否已配置 Key + 更新时间。 */
data class SettingsSnapshot(
    val preferences: Preferences,
    val hasApiKey: Boolean,
    val updatedAt: Long,
)

/** `GET/PUT /api/v1/settings` 的响应体。 */
@Serializable
internal data class SettingsBody(
    val preferences: JsonObject = JsonObject(emptyMap()),
    val hasApiKey: Boolean = false,
    val updatedAt: Long = 0,
)

/** `PUT /api/v1/settings/api-key` 与 verify 的请求体。 */
@Serializable
internal data class ApiKeyBody(val apiKey: String = "")

/** Key 相关接口的响应体；verify 是 204，没有 body。 */
@Serializable
internal data class HasApiKeyBody(val hasApiKey: Boolean = false)
