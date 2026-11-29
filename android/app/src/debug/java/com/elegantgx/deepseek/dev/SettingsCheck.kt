package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.BuildConfig
import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.data.settings.SettingsRepository
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import java.io.File

/**
 * 设置与 Key 的真机检查：证明「界面能做的三件事」是真的能做。
 *
 * 1. 偏好写进去能读回来，且**多一个未知键也不会被服务端拒绝**（`preferences` 是不透明对象）；
 * 2. Key 能换成候选值、能被服务端拿去真的请求一次 DeepSeek（verify 204）；
 * 3. Key 清除后 `hasApiKey` 立刻为 false。
 *
 * 收尾把偏好恢复成检查前的样子，不在这台手机上留下测试痕迹。
 */
internal object SettingsCheck {

    private const val PROFILE = "local"
    private const val ACCOUNT = "owner"

    fun run(
        filesDir: File,
        local: LocalServer,
        http: OkHttpClient,
        secretBox: SecretBox,
        log: (String) -> Unit,
    ) {
        try {
            val dir = File(filesDir, "selfcheck")
            val profiles = ProfileStore(File(dir, ProfileStore.FILE_NAME))
            val credentials = CredentialStore(profiles, secretBox)

            runBlocking {
                val target = LocalTargetResolver(local).resolve()
                if (target == null) {
                    log("G 跳过：服务没在跑")
                    return@runBlocking
                }
                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    log("G 跳过：没有登录态（先跑出 D1）")
                    return@runBlocking
                }
                val api = SessionManager(http, profiles, credentials).client(target, PROFILE, ACCOUNT)
                val repo = SettingsRepository(api)

                val before = repo.load()
                log(
                    "G1 读设置 hasApiKey=${before.hasApiKey} updatedAt=${before.updatedAt} " +
                        "thinking=${before.preferences.thinking} 键数=${before.preferences.raw.size}",
                )

                // 未知键：Web 端不写它，服务端不认识它，往返之后必须还在。
                val marker = "x-settings-check"
                val value = System.currentTimeMillis()
                val changed = Preferences.from(
                    JsonObject(before.preferences.raw + (marker to JsonPrimitive(value))),
                ).withThinking(!before.preferences.thinking)
                repo.save(changed)
                val reread = repo.load()
                require(reread.preferences.raw[marker]?.toString() == value.toString()) {
                    "未知键没有往返：$marker=${reread.preferences.raw[marker]}"
                }
                require(reread.preferences.thinking != before.preferences.thinking) { "开关没改掉" }
                log("G2 偏好往返 OK（未知键保留、thinking 已切换）")

                val candidate = BuildConfig.VERIFY_API_KEY
                if (candidate.isBlank()) {
                    log("G3 跳过校验上游：构建时没有传入 -PverifyApiKey")
                } else {
                    require(repo.setApiKey(candidate)) { "写入 Key 后 hasApiKey=false" }
                    repo.verifyApiKey()
                    log("G3 写入候选 Key → hasApiKey=true，verify 204（上游接受）")
                }

                require(!repo.clearApiKey()) { "清除 Key 后 hasApiKey 仍为 true" }
                require(!repo.load().hasApiKey) { "清除后再读仍是 hasApiKey=true" }
                log("G4 清除 Key → hasApiKey=false（清除后再读也是 false）")

                repo.save(before.preferences)
                val restored = repo.load()
                require(restored.preferences.raw == before.preferences.raw) { "偏好没恢复原样" }
                log("G5 偏好已恢复检查前的值")
                log("设置检查通过")
            }
        } catch (e: Throwable) {
            log("✗ 设置检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
