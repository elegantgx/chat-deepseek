package com.elegantgx.deepseek.data.settings

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 用户设置与 API Key（`/api/v1/settings`）。
 *
 * Key 只存在于服务端：这里能拿到的永远只是 `hasApiKey`，没有任何接口能把明文读回来——
 * 这和 `src/services/settings.ts` 的约定一致，界面只能显示掩码和「已配置/未配置」。
 *
 * 三个容易写错的地方：
 * 1. **`preferences` 是整包替换**：调用方传什么就存什么，所以更新时应当基于 [load] 的结果改，
 *    而不是用默认值拼一份新的（否则 Web 写的 `location`、`ttsVoice` 会被抹掉）；
 * 2. **verify 的 401 不是会话过期**：那是 DeepSeek 上游对 Key 的拒绝，`src/services/api/client.ts`
 *    专门在 `isAuthAttempt` 里排除了它。调用方拿到 401 不要引导用户重新登录；
 * 3. **`setApiKey` 不接受空串**：服务端把空串当成「清除」，但清除有独立的 DELETE，
 *    这里用 [require] 把误操作挡在发请求之前。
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
     * 让**服务端**拿 Key 去请求一次 DeepSeek（`POST /settings/api-key/verify`）。
     *
     * [apiKey] 为空表示「用已保存的那把」——所以「保存前先验一下候选 Key」和
     * 「验一下现在这把还能不能用」是同一个接口的两种用法。
     * 成功返回 Unit（204）；Key 无效时抛 [ApiException]，`status` 是上游给的状态（通常 401）。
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
        }.getOrElse { throw invalidResponse("设置响应缺字段") }
        return SettingsSnapshot(
            preferences = Preferences.from(parsed.preferences),
            hasApiKey = parsed.hasApiKey,
            updatedAt = parsed.updatedAt,
        )
    }

    private fun decodeHasApiKey(body: JsonObject): Boolean = runCatching {
        json.decodeFromString(HasApiKeyBody.serializer(), body.toString()).hasApiKey
    }.getOrElse { throw invalidResponse("Key 响应缺字段") }

    private fun invalidResponse(message: String): ApiException =
        ApiException(status = -1, code = "invalid_response", message = message)
}
