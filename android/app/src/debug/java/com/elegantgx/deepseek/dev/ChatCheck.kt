package com.elegantgx.deepseek.dev

import com.elegantgx.deepseek.data.auth.CredentialStore
import com.elegantgx.deepseek.data.auth.SessionManager
import com.elegantgx.deepseek.data.chat.ChatRepository
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.LocalTargetResolver
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.ipc.LocalServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID

/**
 * 会话 CRUD 的真机检查：JVM 单测用 MockWebServer 证明请求序列，这里证明**服务端认这份 JSON**。
 *
 * 两件只有真服务端能回答的事：
 * 1. Go 的 `parseSession` 接受我们拼出来的会话（`id` 字符集、`rootMessageId: null`、毫秒时间戳）；
 * 2. 整包存回去之后，服务端原样返回——包括 Kotlin 还没建模的消息字段。这是 Web 与 Android
 *    共用同一份数据的底线，MockWebServer 证不了。
 *
 * 会话建完就删，不留垃圾。复用 [PersistentSessionCheck] 的账本与它起的服务。
 */
internal object ChatCheck {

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
                    log("F 跳过：服务没在跑")
                    return@runBlocking
                }
                if (credentials.load(PROFILE, ACCOUNT) == null) {
                    log("F 跳过：没有登录态（先跑出 D1）")
                    return@runBlocking
                }
                val api = SessionManager(http, profiles, credentials).client(target, PROFILE, ACCOUNT)
                val repo = ChatRepository(api)
                val now = System.currentTimeMillis()
                val id = "check-" + UUID.randomUUID().toString()

                val doc = SessionDoc.from(
                    JsonObject(
                        SessionDoc.empty(id, "自检会话", now).json + (
                            "messages" to JsonArray(
                                listOf(
                                    buildJsonObject {
                                        put("id", "m-$id")
                                        put("role", "user")
                                        put("content", "往返测试")
                                        put("files", JsonArray(emptyList()))
                                        put("createdAt", now)
                                        // 故意放一个客户端没建模的字段：服务端原样存，回来后必须还在。
                                        put("futureField", buildJsonObject { put("嵌套", true) })
                                    },
                                ),
                            )
                            ),
                    ),
                )

                val created = repo.create(doc)
                log("F1 建会话 201 version=$created id=${id.take(12)}…")

                val loaded = repo.get(id) ?: error("刚建的会话读不回来")
                require(loaded.json == doc.json) { "整包往返丢字段：${loaded.json}" }
                log("F2 重读一致（含未建模的 futureField、嵌套对象）")

                val renamedAt = now + 1_000
                require(repo.rename(id, "自检会话-改名", renamedAt)) { "改名失败" }
                val afterRename = repo.get(id) ?: error("改名后读不回来")
                require(afterRename.title == "自检会话-改名") { "标题没改掉：${afterRename.title}" }
                require(afterRename.updatedAt == renamedAt) { "updatedAt 没写进去：${afterRename.updatedAt}" }
                require(afterRename.json["messages"] != null) { "改名把消息弄丢了" }
                log("F3 改名成功，消息原样保留")

                val conflict = runCatching { repo.update(doc, 1) }.exceptionOrNull()
                require(conflict is ApiException && conflict.isConflict) {
                    "旧版本 PUT 没有 409：$conflict"
                }
                log("F4 旧版本 PUT → 409 ${(conflict as ApiException).code}")

                val listed = repo.list().firstOrNull { it.id == id }
                require(listed != null && listed.title == "自检会话-改名") { "列表里看不到改名后的会话：$listed" }
                log("F5 列表 200 条数=${repo.list().size} 标题=${listed.title}")

                repo.delete(id)
                require(repo.get(id) == null) { "删掉之后还能读到" }
                log("F6 删除 204，再读 404")
                log("会话检查通过")
            }
        } catch (e: Throwable) {
            log("✗ 会话检查失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
