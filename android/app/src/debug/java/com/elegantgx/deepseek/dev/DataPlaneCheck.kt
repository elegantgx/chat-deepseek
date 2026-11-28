package com.elegantgx.deepseek.dev

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 临时的真机自检：验证 HTTP 数据面（Cookie 登录态、CSRF、流式回复）。
 *
 * 和 [SelfCheck] 一样是「验完即删」的代码，不属于产品实现。刻意不用 OkHttp：
 * 这时还没有任何依赖，用 `HttpURLConnection` 就能把鉴权与 SSE 这两件事验完，
 * 免得为了一次性验证引进一个将来可能换掉的库。
 *
 * 只说明「能连上并拿到真实回复」，不代替将来的 `data/` 层实现。
 */
internal object DataPlaneCheck {

    private const val USERNAME = "owner"
    private const val PASSWORD = "verify-pass-2026"

    /** 与 `src/services/chat/store.ts` 的 SYSTEM_PROMPT 保持一致，避免上游因空串行为不同。 */
    private const val SYSTEM_PROMPT = "该助手为DeepSeek，由深度求索公司创造。"

    fun run(base: String, apiKey: String, log: (String) -> Unit) {
        // 有 Key 才往下走：没注入就只是空跑，免得误以为数据面验过了。
        if (apiKey.isBlank()) {
            log("L4 跳过：构建时没有传入 -PverifyApiKey")
            return
        }

        val login = send(
            "POST",
            "$base/api/v1/auth/login",
            JSONObject().put("username", USERNAME).put("password", PASSWORD).toString(),
        )
        require(login.code == 200) { "登录失败 HTTP ${login.code}：${login.excerpt()}" }
        val loginJSON = JSONObject(login.body)
        val csrf = loginJSON.getString("csrf")
        // 手工把 Set-Cookie 收起来再显式带上：不依赖 CookieHandler 的平台行为，结论更硬。
        val cookie = login.setCookies.joinToString("; ") { it.substringBefore(';').trim() }
        require(cookie.startsWith("chat_deepseek_session=")) { "没有拿到会话 Cookie：${login.setCookies}" }
        log(
            "L4 HTTP 登录 200 用户=${loginJSON.getJSONObject("user").optString("username")} " +
                "csrf=${csrf.take(8)}… cookie=${cookie.length} 字节",
        )

        // 空闲 GET 带 Cookie 走一遍 withAuth：证明 Cookie 真的能换回身份。
        val me = send("GET", "$base/api/v1/auth/me", cookie = cookie)
        require(me.code == 200) { "auth/me 失败 HTTP ${me.code}：${me.excerpt()}" }
        val meJSON = JSONObject(me.body)
        log(
            "L4 auth/me 200 用户=${meJSON.getJSONObject("user").optString("username")} " +
                "hasApiKey=${meJSON.optBoolean("hasApiKey")}",
        )

        // 反证 CSRF：不带 X-CSRF-Token 的写请求必须被拦，否则后面的 200 说明不了任何事。
        val noCsrf = send(
            "PUT",
            "$base/api/v1/settings/api-key",
            JSONObject().put("apiKey", apiKey).toString(),
            cookie = cookie,
        )
        log("L4 不带 CSRF 头写 Key → ${noCsrf.code} ${noCsrf.errorCode()}")
        require(noCsrf.code == 403) { "CSRF 没有生效（期望 403，实际 ${noCsrf.code}）" }

        val saved = send(
            "PUT",
            "$base/api/v1/settings/api-key",
            JSONObject().put("apiKey", apiKey).toString(),
            cookie = cookie,
            csrf = csrf,
        )
        require(saved.code == 200) { "写入 Key 失败 HTTP ${saved.code}：${saved.excerpt()}" }
        log("L4 写入 Key → hasApiKey=${JSONObject(saved.body).optBoolean("hasApiKey")}")

        streamOnce(base, cookie, csrf, log)

        val chats = send("GET", "$base/api/v1/chats", cookie = cookie)
        require(chats.code == 200) { "会话列表失败 HTTP ${chats.code}：${chats.excerpt()}" }
        val count = JSONObject(chats.body).optJSONArray("chats")?.length() ?: 0
        log("L4 会话列表 200 条数=$count")

        // 用完就清：这个 Key 只是拿来做验证，不该留在这台手机的库里。
        val cleared = send(
            "DELETE",
            "$base/api/v1/settings/api-key",
            cookie = cookie,
            csrf = csrf,
        )
        log("L4 清除 Key → hasApiKey=${runCatching { JSONObject(cleared.body).optBoolean("hasApiKey") }.getOrDefault(true)}")
    }

    /** 真发一轮最小对话，按事件类型统计，证明拿到的是流式正文而不是一次性 JSON。 */
    private fun streamOnce(base: String, cookie: String, csrf: String, log: (String) -> Unit) {
        val body = JSONObject()
            .put("model", "deepseek-flash")
            .put("system", SYSTEM_PROMPT)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject().put("role", "user").put("content", "只回复四个字：链路打通"),
                ),
            )
            .put("thinking", JSONObject().put("type", "disabled"))
            .put("tools", JSONArray())
            .put("safety_check", JSONObject().put("level", "high"))
            .put("stream", true)
            .toString()

        val connection = URL("$base/api/v1/stream").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 3000
            connection.readTimeout = 60000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "text/event-stream")
            connection.setRequestProperty("Cookie", cookie)
            connection.setRequestProperty("X-CSRF-Token", csrf)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val started = System.currentTimeMillis()
            val code = connection.responseCode
            val contentType = connection.contentType.orEmpty()
            if (code != 200 || !contentType.contains("text/event-stream")) {
                // 没配 Key、额度不足、上游 4xx 都会走到这里：响应是普通 JSON，不是 SSE。
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("流式请求被拒 HTTP $code $contentType：${text.take(300)}")
            }

            var firstEventMs = -1L
            var events = 0
            val kinds = LinkedHashSet<String>()
            val text = StringBuilder()
            var stopReason = ""
            var usage = ""
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var eventName = ""
                while (true) {
                    val line = reader.readLine() ?: break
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
                        log("L5 首个 SSE 事件在 ${firstEventMs}ms（说明是边生成边下发，不是攒完再发）")
                    }
                    val payload = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val type = payload.optString("type").ifEmpty { eventName }
                    kinds.add(type)
                    when (type) {
                        "content_block_delta" -> {
                            val delta = payload.optJSONObject("delta")
                            if (delta?.optString("type") == "text_delta") {
                                text.append(delta.optString("text"))
                            }
                        }

                        "message_delta" -> {
                            payload.optJSONObject("delta")?.let { stopReason = it.optString("stop_reason") }
                            payload.optJSONObject("usage")?.let { usage = "out=${it.optInt("output_tokens")}" }
                        }

                        "error" -> throw IllegalStateException("流内错误：$data")
                    }
                    if (type == "message_stop") {
                        break
                    }
                }
            }

            log("L5 事件数=$events 类型=${kinds.joinToString(",")}")
            log("L5 正文 ${text.length} 字：「${text.toString().take(40)}」")
            log("L5 stop_reason=$stopReason $usage 用时=${System.currentTimeMillis() - started}ms")
            require(kinds.contains("message_stop")) { "没有收到 message_stop，流没走完" }
            require(text.isNotEmpty() || stopReason == "refusal") { "一个正文字符都没收到" }
        } finally {
            connection.disconnect()
        }
    }

    private class Reply(val code: Int, val body: String, val setCookies: List<String>) {
        fun excerpt(): String = body.take(200)

        fun errorCode(): String =
            runCatching { JSONObject(body).getJSONObject("error").optString("code") }.getOrDefault("")
    }

    private fun send(
        method: String,
        url: String,
        body: String? = null,
        cookie: String = "",
        csrf: String = "",
    ): Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = method
            connection.connectTimeout = 3000
            connection.readTimeout = 20000
            if (cookie.isNotEmpty()) {
                connection.setRequestProperty("Cookie", cookie)
            }
            if (csrf.isNotEmpty()) {
                connection.setRequestProperty("X-CSRF-Token", csrf)
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            Reply(code, text, connection.headerFields["Set-Cookie"].orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}
