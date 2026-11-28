package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 临时的真机自检：验证 HTTP 数据面（Cookie 登录态、CSRF、流式回复）。
 *
 * 和 [SelfCheck] 一样是「验完即删」的代码，不属于产品实现。它刻意用**将来要用的栈**
 * （OkHttp + kotlinx-serialization）而不是 `HttpURLConnection`：换库之后才知道通不通的代价，
 * 比现在多写几行大。
 *
 * 只说明「能连上并拿到真实回复」，不代替将来的 `data/` 层实现。
 */
internal object DataPlaneCheck {

    private const val USERNAME = "owner"
    private const val PASSWORD = "verify-pass-2026"

    /** 与 `src/services/chat/store.ts` 的 SYSTEM_PROMPT 保持一致，避免上游因空串行为不同。 */
    private const val SYSTEM_PROMPT = "该助手为DeepSeek，由深度求索公司创造。"

    /**
     * 跑数据面检查。**不在这里删 Key**：后面还有流式检查要用它。
     * 调用方在所有检查跑完后调 [clearApiKey]，保证这台手机上不留测试凭据。
     */
    fun run(base: String, apiKey: String, http: OkHttpClient, log: (String) -> Unit) {
        // 有 Key 才往下走：没注入就只是空跑，免得误以为数据面验过了。
        if (apiKey.isBlank()) {
            log("L4 跳过：构建时没有传入 -PverifyApiKey")
            return
        }

        val credentials = buildJsonObject {
            put("username", USERNAME)
            put("password", PASSWORD)
        }.toString()
        val login = send(http, "POST", "$base/api/v1/auth/login", credentials)
        require(login.code == 200) { "登录失败 HTTP ${login.code}：${login.excerpt()}" }
        val loginJson = login.objectOrThrow()
        val csrf = loginJson.str("csrf")
        // 手工把 Set-Cookie 收起来再显式带上：不依赖 CookieJar 的行为，结论更硬。
        val cookie = login.setCookies.joinToString("; ") { it.substringBefore(';').trim() }
        require(cookie.startsWith("chat_deepseek_session=")) { "没有拿到会话 Cookie：${login.setCookies}" }
        log(
            "L4 HTTP 登录 200 用户=${loginJson.obj("user")?.str("username")} " +
                "csrf=${csrf.take(8)}… cookie=${cookie.length} 字节",
        )

        // 空闲 GET 带 Cookie 走一遍 withAuth：证明 Cookie 真的能换回身份。
        val me = send(http, "GET", "$base/api/v1/auth/me", cookie = cookie)
        require(me.code == 200) { "auth/me 失败 HTTP ${me.code}：${me.excerpt()}" }
        val meJson = me.objectOrThrow()
        log(
            "L4 auth/me 200 用户=${meJson.obj("user")?.str("username")} " +
                "hasApiKey=${meJson.bool("hasApiKey")}",
        )

        val keyBody = buildJsonObject { put("apiKey", apiKey) }.toString()

        // 反证 CSRF：不带 X-CSRF-Token 的写请求必须被拦，否则后面的 200 说明不了任何事。
        val noCsrf = send(http, "PUT", "$base/api/v1/settings/api-key", keyBody, cookie = cookie)
        log("L4 不带 CSRF 头写 Key → ${noCsrf.code} ${noCsrf.errorCode()}")
        require(noCsrf.code == 403) { "CSRF 没有生效（期望 403，实际 ${noCsrf.code}）" }

        val saved = send(http, "PUT", "$base/api/v1/settings/api-key", keyBody, cookie = cookie, csrf = csrf)
        require(saved.code == 200) { "写入 Key 失败 HTTP ${saved.code}：${saved.excerpt()}" }
        log("L4 写入 Key → hasApiKey=${saved.objectOrThrow().bool("hasApiKey")}")

        streamOnce(http, base, cookie, csrf, log)

        val chats = send(http, "GET", "$base/api/v1/chats", cookie = cookie)
        require(chats.code == 200) { "会话列表失败 HTTP ${chats.code}：${chats.excerpt()}" }
        val count = (chats.objectOrThrow()["chats"] as? JsonArray)?.size ?: 0
        log("L4 会话列表 200 条数=$count")
    }

    /**
     * 全部检查结束后清掉测试 Key——它只用来验证，不该留在这台手机的库里。
     *
     * **不能复用 [run] 那一轮留下的 base/cookie**：自检收尾会停掉那个 serve，
     * 拿旧端口去删只会得到 `ConnectException`（本地实测踩过）。所以这里按产品路径
     * 重新解析**当前活着的**服务，再登录一次，删的是「现在这台机器上」的 Key。
     */
    fun clearApiKey(http: OkHttpClient, local: LocalServer, log: (String) -> Unit) {
        runCatching {
            runBlocking {
                val target = LocalTargetResolver(local).resolve()
                if (target == null) {
                    log("L4 清除 Key 跳过：没有运行中的服务（测试 Key 可能还留在本机）")
                    return@runBlocking
                }
                val credentials = buildJsonObject {
                    put("username", USERNAME)
                    put("password", PASSWORD)
                }.toString()
                val login = send(http, "POST", "${target.baseUrl}/api/v1/auth/login", credentials)
                require(login.code == 200) { "登录失败 HTTP ${login.code}：${login.excerpt()}" }
                val loginJson = login.objectOrThrow()
                val cookie = login.setCookies.joinToString("; ") { it.substringBefore(';').trim() }
                val cleared = send(
                    http,
                    "DELETE",
                    "${target.baseUrl}/api/v1/settings/api-key",
                    cookie = cookie,
                    csrf = loginJson.str("csrf"),
                )
                require(cleared.code == 200) { "删除 Key 失败 HTTP ${cleared.code}：${cleared.excerpt()}" }
                log("L4 清除 Key → hasApiKey=${cleared.objectOrThrow().bool("hasApiKey")}")
            }
        }.onFailure {
            log("L4 清除 Key 失败：${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /** 真发一轮最小对话，按事件类型统计，证明拿到的是流式正文而不是一次性 JSON。 */
    private fun streamOnce(
        http: OkHttpClient,
        base: String,
        cookie: String,
        csrf: String,
        log: (String) -> Unit,
    ) {
        val body = buildJsonObject {
            put("model", "deepseek-flash")
            put("system", SYSTEM_PROMPT)
            put(
                "messages",
                buildJsonArray {
                    addJsonObject {
                        put("role", "user")
                        put("content", "只回复四个字：链路打通")
                    }
                },
            )
            put("thinking", buildJsonObject { put("type", "disabled") })
            put("tools", buildJsonArray {})
            put("safety_check", buildJsonObject { put("level", "high") })
            put("stream", true)
        }.toString()

        val request = Request.Builder()
            .url("$base/api/v1/stream")
            .header("Accept", "text/event-stream")
            .header("Cookie", cookie)
            .header("X-CSRF-Token", csrf)
            .post(body.toRequestBody(JSON_TYPE))
            .build()

        // 流式是长连接：读超时必须关掉，否则一轮长回答会在客户端被截断。
        val client = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
        // 计时必须放在 execute() 之前：execute() 返回时响应头已经到了，头与第一批事件常常在
        // 同一个 TCP 段里，从那时起算会量出 0ms——量的是「本地缓冲」，不是首字延迟。
        val started = System.currentTimeMillis()
        val response = client.newCall(request).execute()
        try {
            val code = response.code
            val contentType = response.header("Content-Type").orEmpty()
            if (code != 200 || !contentType.contains("text/event-stream")) {
                // 没配 Key、额度不足、上游 4xx 都会走到这里：响应是普通 JSON，不是 SSE。
                throw IllegalStateException("流式请求被拒 HTTP $code $contentType：${response.body?.string()?.take(300)}")
            }

            var firstEventMs = -1L
            var events = 0
            val kinds = LinkedHashSet<String>()
            val text = StringBuilder()
            var stopReason = ""
            var usage = ""

            val source = response.body!!.source()
            var eventName = ""
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) {
                    eventName = ""
                    continue
                }
                if (line.startsWith("event:")) {
                    eventName = line.removePrefix("event:").trim()
                    continue
                }
                if (!line.startsWith("data:")) {
                    continue
                }
                val data = line.removePrefix("data:").trim()
                events++
                if (firstEventMs < 0) {
                    firstEventMs = System.currentTimeMillis() - started
                    log("L5 首个 SSE 事件在 ${firstEventMs}ms（从发请求算起，含连接与上游首字延迟）")
                }
                val payload = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull()
                    ?: continue
                val type = payload.str("type").ifEmpty { eventName }
                kinds.add(type)
                when (type) {
                    "content_block_delta" -> {
                        val delta = payload.obj("delta")
                        if (delta?.str("type") == "text_delta") {
                            text.append(delta.str("text"))
                        }
                    }

                    "message_delta" -> {
                        payload.obj("delta")?.let { stopReason = it.str("stop_reason") }
                        payload.obj("usage")?.let { usage = "out=${it.str("output_tokens")}" }
                    }

                    "error" -> throw IllegalStateException("流内错误：$data")
                }
                if (type == "message_stop") {
                    break
                }
            }

            log("L5 事件数=$events 类型=${kinds.joinToString(",")}")
            log("L5 正文 ${text.length} 字：「${text.toString().take(40)}」")
            log("L5 stop_reason=$stopReason $usage 用时=${System.currentTimeMillis() - started}ms")
            require(kinds.contains("message_stop")) { "没有收到 message_stop，流没走完" }
            require(text.isNotEmpty() || stopReason == "refusal") { "一个正文字符都没收到" }
        } finally {
            response.close()
        }
    }

    private fun send(
        http: OkHttpClient,
        method: String,
        url: String,
        body: String? = null,
        cookie: String = "",
        csrf: String = "",
    ): Reply {
        val request = Request.Builder()
            .url(url)
            .apply {
                if (cookie.isNotEmpty()) header("Cookie", cookie)
                if (csrf.isNotEmpty()) header("X-CSRF-Token", csrf)
            }
            .method(method, body?.toRequestBody(JSON_TYPE))
            .build()
        val client = http.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
        val response = client.newCall(request).execute()
        return try {
            Reply(response.code, response.body?.string().orEmpty(), response.headers("Set-Cookie"))
        } finally {
            response.close()
        }
    }

}

private val JSON_TYPE = "application/json".toMediaType()

/** `ignoreUnknownKeys`：服务端加字段不能让自检崩，这条规则将来 data/ 层同样要守。 */
private val json = Json { ignoreUnknownKeys = true }

private class Reply(val code: Int, val body: String, val setCookies: List<String>) {

    fun excerpt(): String = body.take(200)

    fun objectOrThrow(): JsonObject =
        runCatching { json.parseToJsonElement(body) as JsonObject }
            .getOrElse { throw IllegalStateException("响应不是 JSON 对象：${body.take(200)}") }

    fun errorCode(): String = runCatching { objectOrThrow().obj("error")?.str("code") }.getOrNull().orEmpty()
}

private fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

private fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
