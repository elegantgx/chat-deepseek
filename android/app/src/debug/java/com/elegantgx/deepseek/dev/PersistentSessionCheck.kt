package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.profile.Account
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.profile.ServerProfile
import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File

/**
 * 「杀掉 App 再打开，登录态还在不在」的真机检查。
 *
 * 这是 2a 唯一必须靠真机证明的结论：JVM 单测能证明代码逻辑，但证明不了
 * Keystore 能解出上次进程写下的密文，也证明不了「serve 换了端口 cookie 照样有效」。
 *
 * 两件事让它独立于 [SelfCheck]：
 * - **自己起服务**：链路自检收尾时会把 serve 停掉（还要 kill 掉 ipc），所以这里按产品路径
 *   重新走一遍 `LocalTargetResolver`（问 ipc 状态）或 `service.start`，顺便把这两条路也验了；
 * - **自己的账本**：`files/selfcheck/accounts.json`，不污染真实账号；进程重启后它还在，
 *   所以第一次运行走登录（D1）、第二次走恢复（D2）。
 *
 * 用法：跑一次 → `am force-stop` → 再跑一次，报告里应出现 D2。
 */
internal object PersistentSessionCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"
    private const val USERNAME = "owner"

    /** 与 [SelfCheck] 里建 Owner 用的临时密码一致；数据目录清空后可重建。 */
    private const val PASSWORD = "verify-pass-2026"

    private const val LAST_BASE = "last-base.txt"

    fun run(
        filesDir: File,
        local: LocalServer,
        http: OkHttpClient,
        secretBox: SecretBox,
        log: (String) -> Unit,
    ) {
        try {
            val dir = File(filesDir, "selfcheck").apply { mkdirs() }
            val profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
            val credentials = CredentialStore(profiles, secretBox)
            seed(profiles)

            val manager = SessionManager(http, profiles, credentials)
            val lastBase = File(dir, LAST_BASE)

            runBlocking {
                // 服务没在跑就起一个：端口一律由 ipc 回报，不从上一次的字符串里拿。
                val target = LocalTargetResolver(local).resolve() ?: startService(local)
                log("D0 服务地址（由 ipc 解析）：${target.baseUrl}")

                val previousBase = runCatching { lastBase.readText().trim() }.getOrDefault("")

                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    val session = manager.login(target, PROFILE, ACCOUNT, USERNAME, PASSWORD)
                    require(credentials.load(PROFILE, ACCOUNT) != null) { "登录成功了，但凭据没有落盘" }
                    log("D1 首次运行：HTTP 登录成功并加密落盘 用户=${session.user.username} 过期=${session.expiresAt}")
                    log("D1 再跑一次看 D2：adb shell am force-stop com.elegantgx.deepseek")
                } else {
                    val session = manager.restore(target, PROFILE, ACCOUNT)
                        ?: error("磁盘上有凭据，但 /auth/me 不是 200")
                    log("D2 重启后：磁盘凭据解密成功 → /auth/me 200 用户=${session.user.username}")
                    if (previousBase.isNotEmpty()) {
                        log("D2 上次 base=$previousBase 本次 base=${target.baseUrl}（端口不同照用：cookie 按 host 复用）")
                    }
                }
                lastBase.writeText(target.baseUrl)
            }
        } catch (e: Throwable) {
            log("✗ 登录态持久化检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** 服务没在跑就起一个；`service.start` 回报的是**实际**监听地址。 */
    private fun startService(local: LocalServer): ServerTarget.Local {
        val started = rpcResult(local.client().call("service.start"))
        val listen = started.optString("listen")
        require(started.optString("state") == "running" && listen.isNotEmpty()) {
            "service.start 没有回报运行中的地址：$started"
        }
        return ServerTarget.Local(listen)
    }

    private fun seed(profiles: ProfileStore) {
        if (profiles.load().account(PROFILE, ACCOUNT) != null) {
            return
        }
        profiles.update { book ->
            if (book.profile(PROFILE) != null) {
                book.copy(
                    profiles = book.profiles.map {
                        if (it.id != PROFILE) it else it.copy(accounts = it.accounts + Account(ACCOUNT, USERNAME))
                    },
                )
            } else {
                book.copy(
                    profiles = book.profiles + ServerProfile(
                        id = PROFILE,
                        kind = ServerProfile.Kind.LOCAL,
                        displayName = "本机",
                        accounts = listOf(Account(ACCOUNT, USERNAME)),
                    ),
                )
            }
        }
    }
}
