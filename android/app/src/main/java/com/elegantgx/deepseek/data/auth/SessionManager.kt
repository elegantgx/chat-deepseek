package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.net.ApiClient
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.net.Session
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** 一次新登录的结果：账号 ID 来自服务端 `user.id`，不是客户端猜的。 */
data class LoginResult(
    val accountId: String,
    val session: Session,
)

/**
 * 把「档案 + 账号」与「一个会落盘的 [ApiClient]」接起来。
 *
 * 分工：只负责**登录态的进出**（登录、启动时恢复、登出），不做状态机、不做界面跳转。
 * 每个账号一套 CookieJar：cookie 不区分端口，共用必然串味（见 `docs/android-product.md` §3）。
 */
class SessionManager(
    private val http: OkHttpClient,
    private val profiles: ProfileStore,
    private val credentials: CredentialStore,
    private val json: Json = ProfileStore.DEFAULT_JSON,
    /**
     * 恢复会话/探活专用客户端，带 `callTimeout`。
     *
     * `connectTimeout` **不覆盖 DNS 解析**：冷启动时 VPN/系统 DNS 偶发挂住，一次请求能拖几十秒。
     * `callTimeout` 封顶整个调用。登录与业务请求仍用 [http]，不能被这个上限误伤（上传/流式慢）。
     */
    private val bootHttp: OkHttpClient = http,
) {

    /**
     * 登录成功后立刻加密落盘：cookie 与服务端给的过期时间一起存，进程重启还能用。
     *
     * 登录之后**必须再打一次 `/auth/me`**：`POST /auth/login` 的响应**没有 `hasApiKey`**，
     * 直接交出去会让界面把「没说」当成「没配 Key」；顺带也证明 cookie 真的进了 CookieJar。
     */
    suspend fun login(
        target: ServerTarget,
        profileId: String,
        accountId: String,
        username: String,
        password: String,
        /**
         * 认证成功之后、凭据落盘之前调用，给调用方一个「把账号写进档案」的机会：
         * [CredentialStore.save] 只更新**已存在**的账号，不先建档这次保存会静默变成空操作。
         * 放在 `me()` 之后，密码输错不会在档案里留下空账号。
         */
        onAuthenticated: (Session) -> Unit = {},
    ): Session {
        val jar = jarFor(profileId, accountId)
        val api = ApiClient(target, http, jar, json)
        api.login(username, password)
        val session = requireSession(api)
        onAuthenticated(session)
        credentials.save(profileId, accountId, jar.snapshot(), session.expiresAt)
        return session
    }

    /**
     * 登录并**以服务端 `user.id` 作为账号键**落盘：登录前根本不知道服务端账号 ID，
     * 所以先用临时 jar 发请求，拿到 `user.id` 后再把 cookie 搬到真实账号下。
     * 档案里还没有这一条时由 [ensureAccount] 补建，否则 `credentials.save` 没有地方挂。
     */
    suspend fun loginNew(
        target: ServerTarget,
        profileId: String,
        username: String,
        password: String,
    ): LoginResult {
        // 临时 jar 只在这一次登录请求里用；它不落盘，失败也不会留下半个账号。
        val temp = PersistentCookieJar(load = { null }, persist = {})
        val api = ApiClient(target, http, temp, json)
        api.login(username, password)
        val session = requireSession(api)
        val accountId = session.user.id
        require(accountId.isNotBlank()) { "服务端没有返回账号 ID" }
        ensureAccount(profileId, accountId, username)
        val jar = jarFor(profileId, accountId)
        jar.replace(temp.snapshot())
        credentials.save(profileId, accountId, jar.snapshot(), session.expiresAt)
        return LoginResult(accountId, session)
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
        // 恢复走带 callTimeout 的客户端：这里最需要「要么连上、要么按预期失败」。
        val session = ApiClient(target, bootHttp, jar, json).me()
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
        // 同样带 callTimeout：探活是「点一下就应该有结论」的动作，不能卡在 DNS 上。
        bootHttp.newCall(request).execute().use { it.isSuccessful }
    }

    /**
     * 登录后必须再走一次 `me()`：它证明 cookie 真的进了 CookieJar（没存住就是 401），
     * 也顺便拿到准确的 `hasApiKey`。两次登录共用这条收尾。
     */
    private suspend fun requireSession(api: ApiClient): Session =
        api.me() ?: throw ApiException.unauthorized(
            message = "登录成功但会话立刻失效（cookie 没有存进 CookieJar）",
            uiText = UiText.res(R.string.android_login_session_lost),
        )

    /** 登录结果里带了用户名与 ID，档案里还没有这一条时补上；已有就只更新用户名。 */
    private fun ensureAccount(profileId: String, accountId: String, username: String) {
        profiles.update { book ->
            val profile = book.profile(profileId) ?: return@update book
            val accounts = if (profile.accounts.any { it.id == accountId }) {
                profile.accounts.map {
                    if (it.id == accountId) it.copy(username = username) else it
                }
            } else {
                profile.accounts + Account(id = accountId, username = username)
            }
            book.copy(
                profiles = book.profiles.map {
                    if (it.id == profileId) {
                        it.copy(accounts = accounts, lastUsedAccountId = accountId)
                    } else {
                        it
                    }
                },
            )
        }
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
