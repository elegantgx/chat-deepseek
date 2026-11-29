package com.elegantgx.deepseek.data.auth

import com.elegantgx.deepseek.data.crypto.FakeSecretBox
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileBook
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 2a 的核心结论全在这里：**登录 → 凭据加密落盘 → 换一个进程（新 SessionManager）仍能恢复**，
 * 以及 401 清凭据、CSRF 失效自动重取。
 *
 * 用 MockWebServer 而不是真服务端：这些行为的判据是「发出去的请求长什么样」，
 * 尤其是「重新恢复时 Cookie 头有没有带上」。
 */
class SessionManagerTest {

    private val server = MockWebServer()
    private lateinit var dir: File
    private lateinit var profiles: ProfileStore
    private lateinit var manager: SessionManager
    private lateinit var target: ServerTarget

    @BeforeTest
    fun setUp() {
        server.start()
        target = ServerTarget.Remote(server.url("/").toString().trimEnd('/'))
        dir = Files.createTempDirectory("session-manager").toFile()
        profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
        manager = SessionManager(OkHttpClient(), profiles, CredentialStore(profiles, FakeSecretBox()))
        seed()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
        dir.deleteRecursively()
    }

    @Test(timeout = 15_000)
    fun `登录成功后凭据加密落盘，并以 me 的 hasApiKey 为准`() {
        enqueueLogin(hasApiKey = true)

        val session = runBlocking { manager.login(target, PROFILE, ACCOUNT, "owner", "verify-pass-2026") }

        assertEquals("owner", session.user.username)
        assertEquals("csrf-1", session.csrf)
        // 登录响应里没有 hasApiKey，只有 /auth/me 有；不能把它读成 false。
        assertTrue(session.hasApiKey, "登录后必须知道服务端已配置 Key")
        assertEquals("POST", server.takeRequest(2, TimeUnit.SECONDS)?.method)
        assertEquals("/api/v1/auth/me", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val stored = profiles.load().account(PROFILE, ACCOUNT)?.credential
        assertNotNull(stored, "登录后必须落盘，否则杀进程就丢登录态")
        assertTrue(stored.sealed.isNotEmpty())
        // 密文里不该出现明文的 cookie 值
        assertTrue(!stored.sealed.contains("tok-1"), "cookie 不能以明文进 accounts.json")
        assertNotNull(credentials().load(PROFILE, ACCOUNT))
    }

    @Test(timeout = 15_000)
    fun `换一个实例（模拟进程重启）仍能恢复，并且真的带上了 cookie`() {
        enqueueLogin()
        runBlocking { manager.login(target, PROFILE, ACCOUNT, "owner", "verify-pass-2026") }
        drainLogin()

        // 全新的 manager：内存里什么都没有，只能靠磁盘上的加密凭据
        val restarted = SessionManager(OkHttpClient(), profiles, CredentialStore(profiles, FakeSecretBox()))
        server.enqueue(meResponse())

        val session = runBlocking { restarted.restore(target, PROFILE, ACCOUNT) }

        assertNotNull(session, "磁盘上有凭据，重启后应该恢复成功")
        assertEquals("owner", session.user.username)
        val cookieHeader = server.takeRequest().getHeader("Cookie").orEmpty()
        assertTrue(cookieHeader.contains("tok-1"), "恢复时必须把 cookie 发给服务端，实际：$cookieHeader")
    }

    @Test(timeout = 15_000)
    fun `服务端 401 时清掉本地凭据`() {
        enqueueLogin()
        runBlocking { manager.login(target, PROFILE, ACCOUNT, "owner", "verify-pass-2026") }
        drainLogin()
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"unauthorized","message":"未登录"}}"""),
        )

        val session = runBlocking { manager.restore(target, PROFILE, ACCOUNT) }

        assertNull(session)
        assertNull(profiles.load().account(PROFILE, ACCOUNT)?.credential, "401 之后本地凭据必须清掉")
    }

    @Test(timeout = 15_000)
    fun `CSRF 失效时自动重取并重试一次`() {
        enqueueLogin()
        runBlocking { manager.login(target, PROFILE, ACCOUNT, "owner", "verify-pass-2026") }
        drainLogin()

        // 新建客户端手里没有 token，登出前会先取一次；然后才被 403 拒、重取、重试成功
        server.enqueue(meResponse(csrf = "csrf-1"))
        server.enqueue(
            MockResponse().setResponseCode(403)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"invalid_csrf","message":"CSRF 校验失败"}}"""),
        )
        server.enqueue(meResponse(csrf = "csrf-2"))
        server.enqueue(MockResponse().setResponseCode(204))

        runBlocking { manager.logout(target, PROFILE, ACCOUNT) }

        // 只等 1 秒就返回：拿不到就说明假设错了，而不是把 JVM 挂死。
        val seen = generateSequence { server.takeRequest(1, java.util.concurrent.TimeUnit.SECONDS) }
            .map { "${it.method} ${it.path} csrf=${it.getHeader("X-CSRF-Token")}" }
            .toList()
        assertEquals(
            listOf(
                "GET /api/v1/auth/me csrf=null",
                "POST /api/v1/auth/logout csrf=csrf-1",
                "GET /api/v1/auth/me csrf=null",
                "POST /api/v1/auth/logout csrf=csrf-2",
            ),
            seen,
        )
        assertNull(profiles.load().account(PROFILE, ACCOUNT)?.credential, "登出后本地凭据要清掉")
    }

    private fun credentials() = CredentialStore(profiles, FakeSecretBox())

    /** 登录会打两发：`POST /auth/login`（拿 cookie）与 `GET /auth/me`（拿 hasApiKey）。 */
    private fun enqueueLogin(hasApiKey: Boolean = false) {
        server.enqueue(loginResponse())
        server.enqueue(meResponse(hasApiKey = hasApiKey))
    }

    private fun drainLogin() {
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
    }

    private fun loginResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .addHeader("Set-Cookie", "chat_deepseek_session=tok-1; Path=/; HttpOnly; Max-Age=2592000")
        .setBody("""{"user":${USER_JSON},"csrf":"csrf-1","expiresAt":${System.currentTimeMillis() + DAY}}""")

    private fun meResponse(csrf: String = "csrf-1", hasApiKey: Boolean = false): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(
            """{"user":${USER_JSON},"csrf":"$csrf","expiresAt":${System.currentTimeMillis() + DAY},""" +
                """"hasApiKey":$hasApiKey}""",
        )

    private fun seed() {
        profiles.save(
            ProfileBook(
                profiles = listOf(
                    ServerProfile(
                        id = PROFILE,
                        kind = ServerProfile.Kind.LOCAL,
                        displayName = "本机",
                        accounts = listOf(Account(id = ACCOUNT, username = "owner")),
                    ),
                ),
            ),
        )
    }

    private companion object {
        const val PROFILE = "local"
        const val ACCOUNT = "a1"
        const val DAY = 24L * 60 * 60 * 1000
        const val USER_JSON = """{"id":"u1","username":"owner","groups":[],"createdAt":1,"updatedAt":1}"""
    }
}
