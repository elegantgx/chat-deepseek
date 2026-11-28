package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * 一个账号的 `/api/v1` 客户端。
 *
 * 三件事在这里收口：
 * 1. **cookie 由 CookieJar 管**（[cookies] 是落盘实现），所以进程重启后登录态还在；
 * 2. **CSRF 只在内存**，每次 `me()`/`login()` 刷新；写请求遇到 `403 invalid_csrf` 会自动
 *    重取一次再重试——服务端会话重建后旧 token 立刻失效，这是唯一不打扰用户的做法；
 * 3. **错误归一**成 [ApiException]，401 由 `me()` 翻译成「未登录」而不是异常。
 *
 * 只做到「读会话 / 登录 / 登出」：会话与消息的 CRUD 是下一片，不要在这里提前抽象。
 */
class ApiClient(
    private val target: ServerTarget,
    private val http: OkHttpClient,
    private val cookies: CookieJar,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    @Volatile
    private var csrf: String? = null

    // 每个账号一个带自己 CookieJar 的客户端；连接池与线程池仍与传入的 client 共享。
    private val client: OkHttpClient by lazy { http.newBuilder().cookieJar(cookies).build() }

    /** 当前 Cookie 是否对应一个有效会话；401 → null（不是异常，未登录是常态）。 */
    suspend fun me(): Session? = try {
        execute("GET", "/api/v1/auth/me").let(::decodeSession).also { csrf = it.csrf }
    } catch (e: ApiException) {
        if (e.isUnauthorized) null else throw e
    }

    suspend fun login(username: String, password: String): Session {
        val body = buildJsonObject {
            put("username", username)
            put("password", password)
        }
        return execute("POST", "/api/v1/auth/login", body).let(::decodeSession).also { csrf = it.csrf }
    }

    /** 登出失败（比如离线）不应该把用户卡住：本地凭据由调用方清。 */
    suspend fun logout() {
        runCatching { execute("POST", "/api/v1/auth/logout") }
        csrf = null
    }

    private suspend fun execute(
        method: String,
        path: String,
        body: JsonObject? = null,
        allowCsrfRetry: Boolean = true,
    ): JsonObject = withContext(Dispatchers.IO) {
        val request = buildRequest(method, path, body)
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
        val code: Int
        val text: String
        try {
            code = response.code
            text = response.body?.string().orEmpty()
        } finally {
            response.close()
        }

        if (code in 200..299) {
            return@withContext if (text.isBlank()) JsonObject(emptyMap()) else parseObject(text)
        }

        val error = runCatching { parseObject(text)["error"]?.jsonObject }.getOrNull()
        val errorCode = error?.get("code")?.jsonPrimitive?.contentOrNull.orEmpty()
        val message = error?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()

        // 会话被服务端重建后，内存里的 CSRF 立刻作废。重取一次再试，且只重试一次。
        if (code == 403 && allowCsrfRetry && errorCode == "invalid_csrf") {
            me()
            return@withContext execute(method, path, body, allowCsrfRetry = false)
        }

        throw ApiException(status = code, code = errorCode, message = message.ifEmpty { "HTTP $code" })
    }

    private fun buildRequest(method: String, path: String, body: JsonObject?): Request =
        Request.Builder()
            .url(target.baseUrl + path)
            .header("Accept", "application/json")
            .apply {
                // 写请求才需要 CSRF；读请求带上也无害，但少一个头少一次无谓的耦合。
                val token = csrf
                if (token != null && method != "GET" && method != "HEAD") {
                    header("X-CSRF-Token", token)
                }
            }
            .method(method, requestBody(method, body))
            .build()

    /**
     * OkHttp 对 POST/PUT/PATCH/DELETE 要求有 body（`method()` 传 null 会抛 IllegalArgumentException），
     * 而 `/auth/logout` 这类接口本来就没有请求体——给空串，别给 null。
     * GET/HEAD 反过来必须没有 body。
     */
    private fun requestBody(method: String, body: JsonObject?): RequestBody? {
        if (method == "GET" || method == "HEAD") {
            return null
        }
        return (body?.toString() ?: "").toRequestBody(JSON_MEDIA_TYPE)
    }

    private fun parseObject(text: String): JsonObject =
        runCatching { json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw ApiException(status = -1, code = "invalid_response", message = "响应不是 JSON 对象") }

    private fun decodeSession(body: JsonObject): Session {
        val parsed = runCatching {
            json.decodeFromString(SessionBody.serializer(), body.toString())
        }.getOrElse {
            throw ApiException(status = -1, code = "invalid_response", message = "会话响应缺字段")
        }
        return Session(
            user = parsed.user,
            csrf = parsed.csrf,
            expiresAt = parsed.expiresAt,
            hasApiKey = parsed.hasApiKey,
        )
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json".toMediaType()
    }
}
