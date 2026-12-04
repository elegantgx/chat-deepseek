package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.R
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 一个账号的 `/api/v1` 客户端。
 *
 * 三件事在这里收口：
 * 1. **cookie 由 CookieJar 管**（[cookies] 是落盘实现），所以进程重启后登录态还在。
 *    必须传真的 jar：`CookieJar.NO_COOKIES` 会丢掉登录响应的 `Set-Cookie`，下一个请求
 *    就变成匿名请求（服务端回「请先登录」，看着像密码错——远程自检里踩过）；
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

    /**
     * 登录。响应是服务端的 `sessionResponse`，字段只有 user/csrf/expiresAt，**不含 `hasApiKey`**
     * （只有 [me] 的 `meResponse` 带这个字段）。所以这里拿到的 `hasApiKey` 一定是 false，
     * 不能当结论；需要准确状态就接着调一次 [me]——`SessionManager.login` 正是这么做的。
     */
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
     *
     * 服务端用请求里的 `id` 保存原件（`internal/server/files.go`），所以返回的 id 与本地附件 id
     * 相同；万一响应里没有 id，就沿用手上这个——消息里的附件 id 必须与原件对得上，不能留空。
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
     * 改密码（`POST /auth/password`）：要带当前密码，服务端校验通过才换。
     *
     * 当前密码错时服务端回 401 `invalid_credentials`——这是**业务拒绝**，不是会话过期。
     * 调用方不能把它当成「登录已过期」去推登录页，否则用户输错一次旧密码就被踢出去。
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
     * 保存头像（`PUT /auth/avatar`）：body `{"avatar": dataUrl}`，空串表示清除。
     *
     * dataUrl 必须是服务端 `validateAvatar` 认的三种前缀之一
     * （`data:image/png|jpeg|webp;base64,`），且解码后 ≤256KB、请求串 ≤512KB；
     * 服务端成功返回 204，没有响应体。失败信封与其它接口一致（413 `avatar_too_large`、
     * 400 `invalid_avatar`），统一在 [send] 里归一成 [ApiException]。
     */
    suspend fun saveAvatar(dataUrl: String) {
        execute(
            "PUT",
            "/api/v1/auth/avatar",
            buildJsonObject { put("avatar", dataUrl) },
        )
    }

    /**
     * 传输层入口：只负责鉴权、CSRF、错误归一，**不含任何业务语义**。
     *
     * 放在这里而不是让每个调用方自己拼 Request：Cookie 与 CSRF 是账号级的，
     * 绕开它去发请求就会漏掉「403 后重取一次」这条唯一的自愈路径。
     * 会话 CRUD 之类的接口由 `data/chat/` 这类上层自己拼路径与信封。
     *
     * `internal`：同模块内可用，不对外暴露成公共 API。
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
     * 真正的传输：CSRF、Cookie、错误归一、403 重取一次。
     *
     * body 传现成的 [RequestBody]，因为附件是 multipart、JSON 接口是字符串——两者只在这里汇合，
     * 重试时会把同一个 body 再发一次（内存里的字节可重读）。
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
     * 整库替换（`POST /api/v1/import`）：服务端在**单个事务**里删掉全部会话再插入这一批。
     * 附件必须已经上传；成功返回 204，没有响应体。
     *
     * 单独给一个更长的读超时：服务端提交后还要清理旧附件（最多 30 秒），
     * 用默认的 20 秒会在「其实已经导入成功」时误报失败，用户一重试又多导一遍。
     */
    suspend fun importSessions(sessions: List<JsonObject>) {
        val payload = buildJsonObject {
            put("sessions", JsonArray(sessions))
        }
        val slow = client.newBuilder().readTimeout(IMPORT_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        send("POST", "/api/v1/import", requestBody("POST", payload), transport = slow)
    }

    /** 删除一个附件（导入失败回滚新上传的文件）。 */
    suspend fun deleteFile(id: String) {
        send("DELETE", "/api/v1/files/" + id, requestBody("DELETE", null))
    }

    /** 清空当前账号的全部附件（清空全部历史）。 */
    suspend fun deleteAllFiles() {
        send("DELETE", "/api/v1/files", requestBody("DELETE", null))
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
        val response = try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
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
     * 语音识别：`POST /api/v1/speech/asr`，multipart 上传一段 WAV（单声道 16-bit PCM），
     * 一次返回全文（`{"text":"…"}`）。服务端用保存的 API Key 代理 DeepSeek，限 120 秒 / 8 MiB。
     *
     * 走 [send] 的同一个汇合点（它接受现成 RequestBody，附件上传正是 multipart），
     * 所以 CSRF、403 重取与错误归一都自动复用；响应里没有 `text` 字段按协议错误抛出，
     * 不把空串当识别结果——否则界面会以为「听到了但没说话」。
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
     * 朗读：`POST /api/v1/speech/tts` 回的是**裸 PCM 字节流**（24 kHz、单声道、16-bit 小端），
     * 边合成边下发；与 [downloadFile] 一样不能走 [send]，否则会拿音频去反序列化 JSON。
     *
     * 用 [flow] 惰性发请求：界面点「朗读」之前不会占一次网络；首帧到达就开始出声，
     * 不攒整段（Web 端同样是边收边排程）。出错时响应体仍是 JSON 信封，按同一套规则归一。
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
        val response = try {
            withContext(Dispatchers.IO) { client.newCall(request).execute() }
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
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
            throw ApiException(
                status = 401,
                code = "unauthorized",
                message = "未登录",
                uiText = UiText.res(R.string.android_not_signed_in),
            )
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

        const val IMPORT_TIMEOUT_SECONDS = 180L

        /** 与 Web 的默认朗读声音一致；设置页有 `ttsVoice` 之后从这里换。 */
        const val TTS_VOICE = "stella"

        /** 一次读 16 KB：够小，起播延迟不被缓冲吃掉；够大，不至于每帧一次系统调用。 */
        const val TTS_CHUNK_BYTES = 16 * 1024
    }
}
