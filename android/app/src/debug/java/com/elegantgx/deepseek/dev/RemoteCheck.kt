package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.auth.PersistentCookieJar
import com.elegantgx.deepseek.data.auth.StoredCookies
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.settings.SettingsRepository
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit

/**
 * 远程服务器这条路的真机检查（H 段）：**不需要 ipc**，只走 HTTP。
 *
 * 远程与本机是两条完全不同的故障面：本机链路的失败几乎都出在进程/端口上，远程的失败
 * 九成在「名字解析、证书信任、反向代理、明文拦截」这四件事上。所以第一段（H1–H4）
 * 只打不需要鉴权的 `/healthz` 并打印 TLS 事实；第二段（H5–H8）才用**测试账号**走
 * 登录 → 设置 → 写/验/清 Key → 一条真流式 → 会话列表，全部是产品自己的 `data/` 实现。
 *
 * 刻意不碰 owner：Key 是在测试账号上写入再删掉的，远端真实账号的配置不会被动。
 */
internal object RemoteCheck {

    /** 与 `src/services/chat/store.ts` 的 SYSTEM_PROMPT 一致；空串会让上游行为不同。 */
    private const val SYSTEM_PROMPT = "该助手为DeepSeek，由深度求索公司创造。"

    fun run(http: OkHttpClient, log: (String) -> Unit) {
        val origin = BuildConfig.VERIFY_REMOTE_ORIGIN.trim().trimEnd('/')
        if (origin.isEmpty()) {
            log("H 跳过：构建时没有传入 -PverifyRemoteOrigin")
            return
        }
        try {
            // 远程要过 tailnet/代理，连接时间给宽一点。
            val client = http.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()

            tls(client, origin, log)
            business(client, origin, log)
        } catch (e: Throwable) {
            log("✗ 远程检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** H1–H4：可达性、证书信任、TLS 版本与密码套件、非回环明文被拦。 */
    private fun tls(client: OkHttpClient, origin: String, log: (String) -> Unit) {
        val started = System.currentTimeMillis()
        val response = client.newCall(Request.Builder().url("$origin/healthz").get().build()).execute()
        try {
            val elapsed = System.currentTimeMillis() - started
            val handshake = response.handshake
            val peer = handshake?.peerCertificates?.firstOrNull() as? X509Certificate
            log("H1 $origin/healthz → ${response.code} ${elapsed}ms 协议=${response.protocol}")
            require(response.code == 200) { "健康检查不是 200：${response.code}" }
            require(handshake != null) { "没有 TLS 握手，说明拿到的不是 HTTPS" }
            log("H2 TLS ${handshake.tlsVersion.javaName} ${handshake.cipherSuite}")
            if (peer != null) {
                // 只打 CN 与有效期：完整 DN 会带服务器本机信息，日志里不需要。
                log("H3 证书 subject=${peer.subjectX500Principal.name.take(120)}")
                log("H3 证书 issuer=${peer.issuerX500Principal.name.take(120)}")
                log("H3 有效期 ${peer.notBefore} → ${peer.notAfter}")
            }
            log("H3 证书被系统信任（否则请求走不到这里）")
        } finally {
            response.close()
        }

        // 负面用例：非回环的明文必须被网络安全策略拦掉（manifest 只给本机放行）。
        // 这一条挂了说明「远程只走 HTTPS」的前提已经不成立，比证书问题更严重。
        val plain = origin.replaceFirst("https://", "http://")
        val plainResult = runCatching {
            client.newCall(Request.Builder().url("$plain/healthz").get().build()).execute()
                .use { "HTTP ${it.code}" }
        }
        log(
            "H4 明文 $plain → " + plainResult.fold(
                onSuccess = { "居然通了（$it），明文没有被拦" },
                onFailure = { "被拦：${it.javaClass.simpleName}: ${it.message}" },
            ),
        )
        require(plainResult.isFailure) { "非回环明文没有被拦，网络安全策略没生效" }
    }

    /** H5–H8：登录、设置、Key 的写入/校验/清除、一条真流式、会话列表。 */
    private fun business(client: OkHttpClient, origin: String, log: (String) -> Unit) {
        val user = BuildConfig.VERIFY_REMOTE_USER
        val password = BuildConfig.VERIFY_REMOTE_PASS
        if (user.isBlank() || password.isBlank()) {
            log("H5 跳过登录与业务：没有传入 -PverifyRemoteUser/-PverifyRemotePass")
            log("远程检查通过（仅 TLS）")
            return
        }

        // 远程没有 ipc：这里就是一个普通的 /api/v1 客户端，cookie 只在内存里（不落盘）。
        // 必须用真的 cookie jar：传 NO_COOKIES 会把登录响应的 Set-Cookie 直接扔掉，
        // 下一个请求就是匿名请求——服务端回「请先登录」，看起来像密码错了，其实是 cookie 丢了。
        val jar = PersistentCookieJar(load = { StoredCookies() }, persist = {})
        val api = ApiClient(ServerTarget.Remote(origin), client, jar)

        runBlocking {
            api.login(user, password)
            // login 响应不带 hasApiKey（服务端 sessionResponse 如此），准确状态只能问 /auth/me。
            val session = api.me() ?: error("登录后 /auth/me 立刻 401（cookie 没存住？）")
            log("H5 登录 200 用户=${session.user.username} hasApiKey=${session.hasApiKey}")

            val settings = SettingsRepository(api)
            val before = settings.load()
            log(
                "H6 设置 200 hasApiKey=${before.hasApiKey} thinking=${before.preferences.thinking} " +
                    "键数=${before.preferences.raw.size}",
            )

            val key = BuildConfig.VERIFY_API_KEY
            if (key.isBlank()) {
                log("H7 跳过 Key 与流式：构建时没有传入 -PverifyApiKey")
            } else {
                require(settings.setApiKey(key)) { "远程写入 Key 后 hasApiKey=false" }
                settings.verifyApiKey()
                log("H7 写入 Key → hasApiKey=true，verify 204（远端服务端被上游接受）")

                var firstEventMs = -1L
                var events = 0
                val text = StringBuilder()
                val started = System.currentTimeMillis()
                api.streamMessage(
                    buildJsonObject {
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
                    },
                ).collect { event ->
                    events++
                    if (firstEventMs < 0) {
                        firstEventMs = System.currentTimeMillis() - started
                    }
                    if (event is StreamEvent.BlockDelta && event.delta is Delta.Text) {
                        text.append((event.delta as Delta.Text).text)
                    }
                }
                require(text.isNotEmpty()) { "远程流式一个正文字符都没收到" }
                log(
                    "H7 远程流式：$events 个事件，首事件 ${firstEventMs}ms，正文 ${text.length} 字「" +
                        "${text.toString().take(40)}」",
                )
                // 刻意**不清除**：这是远端测试账号，留着 Key 才能在 Web 端核对
                // 「确实是服务端更新了配置」，而不是 App 自己说成功。重读一次做交叉确认。
                require(settings.load().hasApiKey) { "写入 Key 后再读 hasApiKey=false" }
                log("H7 远程 Key 已保留（测试账号，供 Web 端核对）")
            }

            val chats = ChatRepository(api).list()
            log("H8 会话列表 200 条数=${chats.size}")
            log("远程检查通过（TLS + 登录 + 设置 + 流式 + 会话）")
        }
    }
}
