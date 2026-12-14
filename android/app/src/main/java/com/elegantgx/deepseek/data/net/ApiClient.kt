package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.chat.ImportSessionsPayload
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.files.UploadRequest
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.stream.StreamClient
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 一个账号的 `/api/v1` 客户端，三件事在这里收口：
 * 1. **cookie 由 CookieJar 管**（[cookies] 是落盘实现），进程重启后登录态还在。必须传真的
 *    jar：`CookieJar.NO_COOKIES` 会丢掉登录响应的 `Set-Cookie`，下一个请求就变匿名；
 * 2. **CSRF 只在内存**，写请求遇 `403 invalid_csrf` 自动重取一次再重试；
 * 3. **错误归一**成 [ApiException]，401 由 `me()` 翻译成「未登录」而不是异常。
 *
 * 会话/设置的 CRUD 由 `data/chat`、`data/settings` 上层自己拼路径与信封。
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

    /**
     * 只读价目快照（`GET /api/v1/pricing`，需要登录 Cookie）的原始 JSON。
     * 结构校验与解析放在 [com.elegantgx.deepseek.data.pricing.Pricing]：这里只负责传输，
     * 和其它 GET 接口一样走 `execute`，保留 401/网络错误的统一归一。
     */
    suspend fun pricing(): JsonObject = execute("GET", "/api/v1/pricing")

    /** 登录。响应不含 `hasApiKey`，需要准确状态就接着调一次 [me]（见 `SessionManager.login`）。 */
    suspend fun login(username: String, password: String): Session {
        val body = buildJsonObject {
            put("username", username)
            put("password", password)
        }
        // 登录本身不需要 CSRF（服务端放行），而且此时还没有会话可供取 token。
        return execute("POST", "/api/v1/auth/login", body, needsCsrf = false)
            .let(::decodeSession)
            .also { csrf = it.csrf }
    }

    /**
     * 流式回复：返回惰性 [kotlinx.coroutines.flow.Flow]，收集时才发请求。
     *
     * `stream` 字段由这边统一补成 true——调用方拼 body 时不该记两件事（业务字段 + 传输开关）。
     */
    fun streamMessage(body: JsonObject): Flow<StreamEvent> = flow {
        // 流式是 POST，同样要 CSRF；刚恢复登录态的客户端手里还没有 token，先取。
        ensureCsrf()
        val payload = JsonObject(body + ("stream" to JsonPrimitive(true)))
        val request = buildRequest("POST", "/api/v1/stream", requestBody("POST", payload)).newBuilder()
            .header("Accept", "text/event-stream")
            .build()
        emitAll(StreamClient(client, json).stream(request))
    }

    /**
     * 上传一个附件（`POST /api/v1/files`）：multipart 字段与服务端 handler 一一对应。
     * 服务端用请求里的 `id` 保存原件，所以返回的 id 与本地附件 id 相同（响应缺 id 就沿用手上这个）。
     */
    suspend fun uploadFile(file: UploadRequest): String {
        val media = runCatching { file.mimeType.toMediaTypeOrNull() }.getOrNull()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("id", file.id)
            .apply { file.purpose?.let { addFormDataPart("purpose", it) } }
            .addFormDataPart("isImage", file.isImage.toString())
            .addFormDataPart("file", file.name, file.bytes.toRequestBody(media))
            .build()
        val response = send("POST", "/api/v1/files", body)
        return response["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: file.id
    }

    /**
     * 改用户名（`PUT /auth/username`）。服务端返回 204，没有响应体。
     *
     * 只有当前账号自己的用户名能改；改完 Cookie 仍然有效，不需要重新登录。
     */
    suspend fun changeUsername(username: String) {
        execute(
            "PUT",
            "/api/v1/auth/username",
            buildJsonObject { put("username", username) },
        )
    }

    /**
     * 改密码（`POST /auth/password`）：要带当前密码。当前密码错时服务端回 401
     * `invalid_credentials`——这是**业务拒绝**，不是会话过期，调用方不能据此推登录页。
     */
    suspend fun changePassword(currentPassword: String, newPassword: String) {
        execute(
            "POST",
            "/api/v1/auth/password",
            buildJsonObject {
                put("currentPassword", currentPassword)
                put("newPassword", newPassword)
            },
        )
    }

    /** 登出失败（比如离线）不应该把用户卡住：本地凭据由调用方清。 */
    suspend fun logout() {
        runCatching { execute("POST", "/api/v1/auth/logout") }
        csrf = null
    }

    /**
     * 保存头像（`PUT /auth/avatar`）：body `{"avatar": dataUrl}`，空串表示清除。dataUrl 必须是
     * 服务端 `validateAvatar` 认的三种前缀之一，失败信封与其它接口一致，统一归一成 [ApiException]。
     */
    suspend fun saveAvatar(dataUrl: String) {
        execute(
            "PUT",
            "/api/v1/auth/avatar",
            buildJsonObject { put("avatar", dataUrl) },
        )
    }

    /**
     * 传输层入口：只负责鉴权、CSRF、错误归一，**不含业务语义**。绕开它自己拼 Request 会漏掉
     * 「403 后重取一次」这条唯一自愈路径。`internal`：同模块可见，不对外暴露。
     */
    internal suspend fun call(method: String, path: String, body: JsonObject? = null): JsonObject =
        execute(method, path, body)

    private suspend fun execute(
        method: String,
        path: String,
        body: JsonObject? = null,
        allowCsrfRetry: Boolean = true,
        needsCsrf: Boolean = true,
    ): JsonObject = send(method, path, requestBody(method, body), allowCsrfRetry, needsCsrf)

    /**
     * 真正的传输：CSRF、Cookie、错误归一、403 重取一次。body 传现成 [RequestBody]（multipart 与
     * JSON 只在这里汇合），重试时把同一个 body 再发一次。
     */
    private suspend fun send(
        method: String,
        path: String,
        body: RequestBody?,
        allowCsrfRetry: Boolean = true,
        needsCsrf: Boolean = true,
        transport: OkHttpClient = client,
    ): JsonObject = withContext(Dispatchers.IO) {
        if (needsCsrf && isMutating(method)) {
            ensureCsrf()
        }
        val request = buildRequest(method, path, body)
        val response = try {
            transport.newCall(request).execute()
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

        val error = errorOf(code, text)

        // 会话被服务端重建后，内存里的 CSRF 立刻作废。重取一次再试，且只重试一次。
        if (code == 403 && allowCsrfRetry && error.code == "invalid_csrf") {
            refreshCsrf()
            return@withContext send(
                method,
                path,
                body,
                allowCsrfRetry = false,
                needsCsrf = needsCsrf,
                transport = transport,
            )
        }

        throw error
    }

    /**
     * 整库替换（`POST /api/v1/import`）：服务端单事务删掉全部会话再插入这一批，附件必须已上传。
     *
     * body 不拼成字符串：`payload` 逐会话从磁盘流式写出，`Content-Length` 是精确字节数，
     * OkHttp 因此走定长请求体而不是先缓冲整包。单独给更长的读超时：服务端提交后还要清理
     * 旧附件（最多 30 秒），默认 20 秒会把成功的导入误报成失败。
     */
    suspend fun importSessions(payload: ImportSessionsPayload) {
        val slow = client.newBuilder().readTimeout(IMPORT_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        send("POST", "/api/v1/import", ImportBody(payload), transport = slow)
    }

    /** 流式请求体：只有长度与「往 sink 写」两件事，写的时候再逐个读会话文件。 */
    private class ImportBody(private val payload: ImportSessionsPayload) : RequestBody() {
        override fun contentType(): MediaType = JSON_MEDIA_TYPE

        override fun contentLength(): Long = payload.byteLength

        override fun writeTo(sink: BufferedSink) {
            payload.writeTo(sink.outputStream())
            sink.flush()
        }
    }

    /** 删除一个附件（导入失败回滚新上传的文件）。 */
    suspend fun deleteFile(id: String) {
        send("DELETE", "/api/v1/files/" + id, requestBody("DELETE", null))
    }

    /** 清空当前账号的全部附件（清空全部历史）。 */
    suspend fun deleteAllFiles() {
        send("DELETE", "/api/v1/files", requestBody("DELETE", null))
    }

    /** 发一个请求并把 IO 失败归一成 [ApiException]；返回的响应由调用方 close。 */
    private suspend fun executeRaw(request: Request): Response = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
    }

    /**
     * 下载附件原件（`GET /api/v1/files/<id>`）。这个接口回的是**字节**而不是 JSON 信封，
     * 所以不能走 [send]——拿图片字节去反序列化会得到「响应不是 JSON 对象」。
     * 失败时错误体仍是 JSON 信封，按同一套规则归一。
     */
    suspend fun downloadFile(id: String): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(target.baseUrl + "/api/v1/files/" + id)
            .header("Accept", "*/*")
            .get()
            .build()
        val response = executeRaw(request)
        val code: Int
        val bytes: ByteArray
        try {
            code = response.code
            bytes = response.body?.bytes() ?: ByteArray(0)
        } finally {
            response.close()
        }
        if (code in 200..299) {
            return@withContext bytes
        }
        throw errorOf(code, bytes.toString(Charsets.UTF_8))
    }

    /**
     * 语音识别：`POST /api/v1/speech/asr`，multipart 上传 WAV，一次返回全文 `{"text":"…"}`。
     * 走 [send] 的同一个汇合点（CSRF/403/错误归一自动复用）；响应没有 `text` 按协议错误抛出，
     * 不把空串当识别结果。
     */
    suspend fun transcribe(audio: ByteArray): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                "recording.wav",
                audio.toRequestBody("audio/wav".toMediaType()),
            )
            .build()
        val response = send("POST", "/api/v1/speech/asr", body)
        val text = response["text"]?.jsonPrimitive?.contentOrNull
            ?: throw ApiException(status = 200, code = "protocol", message = "响应里没有 text")
        return text.trim()
    }

    /**
     * 朗读：`POST /api/v1/speech/tts` 回的是**裸 PCM 字节流**，不能走 [send]（会拿音频去反序列化
     * JSON）。[flow] 惰性发请求，首帧到达就开始出声；出错时响应体仍是 JSON 信封，按同一套归一。
     */
    fun synthesizeSpeech(text: String): Flow<ByteArray> = flow {
        ensureCsrf()
        val payload = buildJsonObject {
            put("text", text)
            // Android 还没有「朗读声音」设置项；先用 Web 的默认值，将来读 preferences.ttsVoice。
            put("voice_id", TTS_VOICE)
            put("format", "pcm")
            put("filter_markdown", true)
        }
        val request = buildRequest("POST", "/api/v1/speech/tts", requestBody("POST", payload))
            .newBuilder()
            .header("Accept", "audio/pcm")
            .build()
        val response = executeRaw(request)
        response.use { res ->
            val body = res.body
            if (res.code !in 200..299 || body == null) {
                throw errorOf(res.code, body?.string().orEmpty())
            }
            val source = body.source()
            val buffer = ByteArray(TTS_CHUNK_BYTES)
            while (true) {
                // OkHttp 的 source 是阻塞读：放到 IO 上读，再回到 flow 的上下文 emit。
                val read = withContext(Dispatchers.IO) { source.read(buffer) }
                if (read <= 0) {
                    break
                }
                emit(buffer.copyOf(read))
            }
        }
    }

    /** 把服务端的 `{"error":{code,message}}` 信封翻成 [ApiException]；读不懂就带上状态码。 */
    private fun errorOf(code: Int, text: String): ApiException {
        val error = runCatching { parseObject(text)["error"]?.jsonObject }.getOrNull()
        val errorCode = error?.get("code")?.jsonPrimitive?.contentOrNull.orEmpty()
        val message = error?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()
        return ApiException(status = code, code = errorCode, message = message.ifEmpty { "HTTP $code" })
    }

    /**
     * 写请求必须先有 CSRF。它只存在于内存，所以「刚恢复登录态」「刚切换账号」时一定是空的——
     * 这时候必须现取一次，而不是等第一次写请求被 403 打回来。
     */
    private suspend fun ensureCsrf() {
        if (csrf != null) {
            return
        }
        if (me() == null) {
            throw ApiException.unauthorized(uiText = UiText.res(R.string.android_not_signed_in))
        }
    }

    /** 403 之后强制重取（忽略内存里那个已经失效的 token）。 */
    private suspend fun refreshCsrf() {
        csrf = null
        runCatching { me() }
    }

    private fun isMutating(method: String): Boolean =
        method == "POST" || method == "PUT" || method == "PATCH" || method == "DELETE"

    private fun buildRequest(method: String, path: String, body: RequestBody?): Request =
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
            .method(method, body)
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
            .getOrElse { throw ApiException.invalidResponse("响应不是 JSON 对象") }

    private fun decodeSession(body: JsonObject): Session {
        val parsed = runCatching {
            json.decodeFromString(SessionBody.serializer(), body.toString())
        }.getOrElse {
            throw ApiException.invalidResponse("会话响应缺字段")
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

        const val IMPORT_TIMEOUT_SECONDS = 180L

        /** 与 Web 的默认朗读声音一致；设置页有 `ttsVoice` 之后从这里换。 */
        const val TTS_VOICE = "stella"

        /** 一次读 16 KB：够小，起播延迟不被缓冲吃掉；够大，不至于每帧一次系统调用。 */
        const val TTS_CHUNK_BYTES = 16 * 1024
    }
}
