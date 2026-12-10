package com.elegantgx.deepseek.data.settings

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 用户设置与 API Key（`/api/v1/settings`）。Key 只存在于服务端，这里永远只能拿到 `hasApiKey`。
 *
 * 三个容易写错的地方：**`preferences` 是整包替换**（更新要基于 [load] 的结果改，否则 Web 写的
 * 未知键会被抹掉）；**verify 的 401 不是会话过期**（是上游对 Key 的拒绝，不要引导重新登录）；
 * **`setApiKey` 不接受空串**（清除有独立的 DELETE）。
 */
class SettingsRepository(
    private val api: ApiClient,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    suspend fun load(): SettingsSnapshot = decode(api.call("GET", "/api/v1/settings"))

    /** 整包保存偏好；服务端会拒绝大于上限、或带 `apiKey` 字段的对象（400 `invalid_preferences`）。 */
    suspend fun save(preferences: Preferences): SettingsSnapshot = decode(
        api.call(
            "PUT",
            "/api/v1/settings",
            buildJsonObject { put("preferences", preferences.raw) },
        ),
    )

    /** 保存 Key；成功返回 `hasApiKey`（服务端会校验长度与格式）。 */
    suspend fun setApiKey(apiKey: String): Boolean {
        require(apiKey.isNotBlank()) { "API Key 不能为空；清除请用 clearApiKey()" }
        val body = api.call(
            "PUT",
            "/api/v1/settings/api-key",
            buildJsonObject { put("apiKey", apiKey.trim()) },
        )
        return decodeHasApiKey(body)
    }

    suspend fun clearApiKey(): Boolean =
        decodeHasApiKey(api.call("DELETE", "/api/v1/settings/api-key"))

    /**
     * 让**服务端**拿 Key 去请求一次 DeepSeek（`POST /settings/api-key/verify`）。[apiKey] 为空表示
     * 「用已保存的那把」。成功返回 Unit（204）；Key 无效时抛 [ApiException]，`status` 是上游的状态。
     */
    suspend fun verifyApiKey(apiKey: String? = null) {
        val candidate = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        api.call(
            "POST",
            "/api/v1/settings/api-key/verify",
            buildJsonObject { if (candidate != null) put("apiKey", candidate) },
        )
    }

    private fun decode(body: JsonObject): SettingsSnapshot {
        val parsed = runCatching {
            json.decodeFromString(SettingsBody.serializer(), body.toString())
        }.getOrElse { throw ApiException.invalidResponse("设置响应缺字段") }
        return SettingsSnapshot(
            preferences = Preferences.from(parsed.preferences),
            hasApiKey = parsed.hasApiKey,
        )
    }

    private fun decodeHasApiKey(body: JsonObject): Boolean = runCatching {
        json.decodeFromString(HasApiKeyBody.serializer(), body.toString()).hasApiKey
    }.getOrElse { throw ApiException.invalidResponse("Key 响应缺字段") }
}
