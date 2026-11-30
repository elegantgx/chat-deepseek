package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.net.Session
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 把「档案 + 账号」与「一个会落盘的 [ApiClient]」接起来。
 *
 * 分工：这里只负责**登录态的进出**（登录、启动时恢复、登出），不做状态机、不做界面跳转；
 * 会话与消息的 CRUD 属于 [ApiClient] 的下一层扩展。
 *
 * 每个账号一套 CookieJar：cookie 不区分端口，本机与远程、账号与账号之间共用必然串味
 * （见 `docs/android-product.md` §3）。
 */
class SessionManager(
    private val http: OkHttpClient,
    private val profiles: ProfileStore,
    private val credentials: CredentialStore,
    private val json: Json = ProfileStore.DEFAULT_JSON,
) {

    /**
     * 登录成功后立刻加密落盘：cookie 与「服务端给的过期时间」一起存，进程重启还能用。
     *
     * 登录之后**必须再打一次 `/auth/me`**：`POST /auth/login` 的响应是 `sessionResponse`，
     * 里面只有 user/csrf/expiresAt，**没有 `hasApiKey`**（只有 me 的 `meResponse` 带这个字段，
     * 见 `internal/server/server.go`）。直接拿 login 的结果交出去，界面会把「没说」当成
     * 「没配 Key」，用户刚登录就被要求去设置里填——而且填完这句提示还会再出现一次。
     *
     * 多发这一发还有第二个用处：它证明 cookie 真的进了 CookieJar（没存住就是 401），
     * 这类错误在真机上长得像密码错，早炸比晚炸好。
     */
    suspend fun login(
        target: ServerTarget,
        profileId: String,
        accountId: String,
        username: String,
        password: String,
    ): Session {
        val jar = jarFor(profileId, accountId)
        val api = ApiClient(target, http, jar, json)
        api.login(username, password)
        val session = api.me() ?: throw ApiException(
            status = 401,
            code = "unauthorized",
            message = "登录成功但会话立刻失效（cookie 没有存进 CookieJar）",
        )
        credentials.save(profileId, accountId, jar.snapshot(), session.expiresAt)
        return session
    }

    /**
     * 启动时恢复登录态。磁盘上没有凭据就直接返回 null（不去发一个注定 401 的请求）；
     * 有凭据但服务端不认（401）→ 清掉本地凭据并返回 null。
     */
    suspend fun restore(target: ServerTarget, profileId: String, accountId: String): Session? {
        if (credentials.load(profileId, accountId) == null) {
            return null
        }
        val jar = jarFor(profileId, accountId)
        val session = ApiClient(target, http, jar, json).me()
        if (session == null) {
            credentials.clear(profileId, accountId)
            return null
        }
        // 服务端每次 me 都会下发当前 CSRF 与过期时间，顺手刷新落盘的过期时间。
        credentials.save(profileId, accountId, jar.snapshot(), session.expiresAt)
        return session
    }

    /**
     * 拿一个可用客户端：用它发业务请求（会话列表、流式回复……）。
     *
     * cookie 仍是这个账号那一套（落盘实现），CSRF 由它自己在 `me()`/`login()` 时刷新。
     */
    fun client(target: ServerTarget, profileId: String, accountId: String): ApiClient =
        ApiClient(target, http, jarFor(profileId, accountId), json)

    /** 登出：先告诉服务端（失败也不阻塞），再清本地。 */
    suspend fun logout(target: ServerTarget, profileId: String, accountId: String) {
        val jar = jarFor(profileId, accountId)
        ApiClient(target, http, jar, json).logout()
        jar.clear()
        credentials.clear(profileId, accountId)
    }

    /**
     * 探活：`/healthz` 是**不需要鉴权**的那个端点（`internal/server/server.go`），
     * 所以它能在「还不知道这个地址对不对」的时候用——14 屏的全部意义就是先确认地址活着，
     * 再让用户输密码。用业务接口探活会把「没登录」和「地址错了」混成同一个失败。
     */
    suspend fun probe(target: ServerTarget): Boolean = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(target.baseUrl + "/healthz")
            .get()
            .build()
        http.newCall(request).execute().use { it.isSuccessful }
    }

    private fun jarFor(profileId: String, accountId: String): PersistentCookieJar =
        PersistentCookieJar(
            load = { credentials.load(profileId, accountId) },
            persist = { cookies ->
                // cookie 自己变化（滑动续期）不代表会话过期时间变了：沿用磁盘上已知的那个。
                val expiresAt = profiles.load().account(profileId, accountId)?.credential?.expiresAt ?: 0L
                credentials.save(profileId, accountId, cookies, expiresAt)
            },
        )
}
