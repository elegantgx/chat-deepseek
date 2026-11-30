package com.elegantgx.deepseek.data.admin

import com.elegantgx.deepseek.ipc.IpcError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本机管理面的动作层：账户、备份、主机参数。
 *
 * 只做三件事：拼参数、调 [AdminApi]、把错误归一成 [AdminResult.Failed]。
 * 不持有界面状态，也不决定跳哪一屏——那是 `ConnectionMachine` 的事。
 *
 * 为什么恢复不在这里：恢复要「停 serve → 替换数据目录 → 重新起 serve」，
 * 而 serve 的生命周期归 `ChatRuntime`。这里只负责 `backup.restore` 这一条 RPC，
 * 编排留在 `ChatRuntime.restoreBackupAndRestart`，避免两个对象都能停服务。
 */
@Singleton
class LocalAdmin @Inject constructor(
    private val api: AdminApi,
) {

    suspend fun accounts(): AdminResult<List<LocalAccount>> =
        request("account.list") { body ->
            ADMIN_JSON.decodeFromJsonElement(AccountsBody.serializer(), body).accounts
        }

    /**
     * 创建本机账户。
     *
     * [admin] 为 true 时才带 `groups:["Admin"]`；成员必须**省略 groups**。
     * `account.add` 的契约是「非空 groups 就需要 Owner」，Admin 传 `["User"]` 也会被拒，
     * 所以成员不能写成 `groups:["User"]`。
     */
    suspend fun addAccount(
        username: String,
        password: String,
        admin: Boolean,
    ): AdminResult<Unit> = request(
        "account.add",
        params = {
            val name = username.trim()
            require(name.isNotEmpty()) { "用户名不能为空" }
            require(password.length >= 8) { "密码至少 8 位" }
            buildMap {
                put("username", name)
                put("password", password)
                if (admin) put("groups", listOf("Admin"))
            }
        },
    ) { Unit }

    suspend fun backups(): AdminResult<BackupsView> =
        request("backup.list") { body ->
            val parsed = ADMIN_JSON.decodeFromJsonElement(BackupsBody.serializer(), body)
            BackupsView(parsed.backups, parsed.dir)
        }

    /** 新建备份；结果里的 file/size 不用，调用方刷新列表即可。 */
    suspend fun createBackup(): AdminResult<Unit> = request("backup.create") { Unit }

    suspend fun restoreBackup(file: String): AdminResult<Unit> = request(
        "backup.restore",
        params = {
            require(file.isNotBlank()) { "没有选中备份" }
            mapOf("file" to file)
        },
    ) { Unit }

    suspend fun deleteBackup(file: String): AdminResult<Unit> = request(
        "backup.delete",
        params = {
            require(file.isNotBlank()) { "没有选中备份" }
            mapOf("file" to file)
        },
    ) { Unit }

    /**
     * 26 屏的主机参数。
     *
     * `config.get` 的 `listen` 在 Android 上恒为 `127.0.0.1:0`（内核分配），所以实际地址
     * 必须再问一次 `system.status`；status 失败只影响这一格，不让整屏读不出来。
     */
    suspend fun host(): AdminResult<HostView> = request("config.get") { config ->
        val status = runCatching { api.call("system.status") }.getOrNull()
        val actualListen = status?.let { body ->
            runCatching {
                ADMIN_JSON.parseToJsonElement(body).jsonObject
                    .get("service")?.jsonObject
                    ?.get("listen")?.string()
            }.getOrNull()
        }.orEmpty()
        HostView(
            dataDir = config.string("dataDir"),
            listen = actualListen.ifBlank { config.string("listen") },
            apiOrigin = config.string("apiOrigin"),
            backupDir = config.string("backupDir"),
            version = config.string("version"),
        )
    }

    /**
     * 只写 App 允许改的两项：API 地址与备份目录。
     *
     * 监听地址与数据目录在 26 屏上是只读的（产品文档 §8.1），所以这里不暴露对应参数；
     * `listen` 由 `LocalServer` 在每次拉起 ipc 时钉成 `:0`，界面不能改回去。
     * 备份目录留空表示清除配置、回落到 `<dataDir>/backups`，与 `config.set` 一致。
     */
    suspend fun setHost(apiOrigin: String, backupDir: String): AdminResult<Unit> = request(
        "config.set",
        params = {
            val origin = apiOrigin.trim()
            require(origin.startsWith("http://") || origin.startsWith("https://")) {
                "API 地址要以 http:// 或 https:// 开头"
            }
            val dir = backupDir.trim()
            require(dir.isEmpty() || dir.startsWith("/")) { "备份目录必须是绝对路径，或留空" }
            mapOf("apiOrigin" to origin, "backupDir" to dir)
        },
    ) { Unit }

    private suspend fun <T> request(
        method: String,
        params: () -> Map<String, Any?> = { emptyMap() },
        parse: suspend (JsonObject) -> T,
    ): AdminResult<T> = try {
        val body = ADMIN_JSON.parseToJsonElement(api.call(method, params())).jsonObject
        AdminResult.Ok(parse(body))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        AdminResult.Failed(failureMessage(e))
    }
}

private fun JsonObject.string(key: String): String = this[key].string()

private fun JsonElement?.string(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

/**
 * 把 ipc/字段校验的失败翻成能直接贴到界面上的话。
 *
 * 保留服务端 `detail`：像「服务运行中，备份已暂停」「只有 Owner 可以指定组」这种句子
 * 比客户端再编一句更准。`unauthenticated` 单独处理：它既可能是普通用户撞上管理面，
 * 也可能是管理面登录态过期（ipc 重启/文件丢失）——**不能一律说成没有权限**，
 * 那会把真正的 Owner 引去改账户，而问题其实只是一次重新登录。
 */
internal fun failureMessage(e: Throwable): String = when (e) {
    is IpcError -> when (e.code) {
        "permission_denied" -> e.detail.ifBlank { "当前账户没有管理权限。" }
        "unauthenticated" -> when {
            // 管理面明确说了权限不足：这才是「当前账户不是管理员」。
            e.detail.contains("没有 CLI 管理权限") ->
                "当前账户没有本机管理权限（只有 Admin/Owner 可以管理账户）。"
            // 「需要先登录」不能当成权限不足：普通 User 会走到这里，管理面过期也会。
            // 普通 User 在 20/21 已经按 HTTP groups 被挡住，这里按更常见的过期来措辞。
            else -> "本机管理面未登录或已过期：管理员请从「账号管理 → 切换用户」重新登录本机。"
        }
        "unavailable" -> e.detail.ifBlank { "服务当前不可用。" }
        "conflict" -> e.detail.ifBlank { "目标已存在。" }
        "not_found" -> e.detail.ifBlank { "目标不存在。" }
        "bad_request" -> e.detail.ifBlank { "请求参数不合法。" }
        else -> e.detail.ifBlank { "操作失败（${e.code}）。" }
    }
    is IllegalArgumentException -> e.message ?: "填写的内容不对。"
    else -> "操作失败：${e.message ?: e.javaClass.simpleName}"
}
