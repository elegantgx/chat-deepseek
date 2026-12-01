package com.elegantgx.deepseek.data.admin

import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.profile.ProfileStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 本机管理面的只读投影：账户、备份、主机参数。
 *
 * 这些数据全部来自 ipc（`account.*` / `backup.*` / `config.*`），不是 `/api/v1` 的业务数据；
 * 命名和字段照抄 `docs/ipc.md` §4，避免 Android 侧再造一套「视图模型」和契约漂移。
 *
 * 不放进 `UiState`：它们的寿命是「这一屏开着」，不是「这台设备连着哪台服务器」。
 * 混进状态机只会让 `UiState` 变成第二个缓存，且拉取失败还要多造一个全局错误态。
 */
@Serializable
data class LocalAccount(
    val id: String = "",
    val username: String = "",
    val groups: List<String> = emptyList(),
    val disabled: Boolean = false,
    val createdAt: String = "",
    @SerialName("self") val isCurrent: Boolean = false,
) {
    /** 服务端按权限从低到高返回组；界面只关心最高那一个。 */
    val role: AccountRole
        get() = when {
            groups.any { it.equals("Owner", ignoreCase = true) } -> AccountRole.OWNER
            groups.any { it.equals("Admin", ignoreCase = true) } -> AccountRole.ADMIN
            else -> AccountRole.USER
        }
}

enum class AccountRole { OWNER, ADMIN, USER }

@Serializable
data class BackupEntry(
    val file: String = "",
    val path: String = "",
    val size: Long = 0,
    /** RFC 3339，带本地时区偏移；原样保留，显示时才格式化。 */
    val mtime: String = "",
)

/** `backup.list` 的整包结果；`dir` 是备份目录，22 屏底部要显示它。 */
data class BackupsView(
    val backups: List<BackupEntry> = emptyList(),
    val dir: String = "",
)

/**
 * 26 屏要展示的主机参数。
 *
 * [listen] 取 `system.status.service.listen`（**实际**监听地址），不是 `config.get.listen`：
 * Android 上配置值固定是 `127.0.0.1:0`，内核分配的真实端口只在 status 里。
 * status 失败时退回配置值，至少不会空着。
 */
data class HostView(
    val dataDir: String = "",
    val listen: String = "",
    val apiOrigin: String = "",
    val backupDir: String = "",
    val version: String = "",
)

/** 管理面动作的统一结果：失败一定带一句能直接贴到界面上的中文。 */
sealed interface AdminResult<out T> {
    data class Ok<T>(val value: T) : AdminResult<T>
    data class Failed(val message: UiText) : AdminResult<Nothing>
}

/**
 * 24 屏「恢复并重启」的结局。
 *
 * 与 [AdminResult] 分开是因为它不是管理面 CRUD：恢复会先停服务、替换整库、再起服务，
 * 每一步都可能留下不同的现场。[serviceRunning] 让界面能决定是留在 24 贴红字（服务还在）
 * 还是落 09（服务已停），而不是把所有失败都画成同一屏。
 */
sealed interface RestoreOutcome {
    data object Started : RestoreOutcome
    data object NeedLogin : RestoreOutcome
    data class Failed(val message: UiText, val serviceRunning: Boolean) : RestoreOutcome
}

// ---- 显示格式：只做投影，不改原始值 ----

private val BACKUP_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.CHINA)
private val ACCOUNT_DATE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.CHINA)
private val SIZE_FORMAT = "%.1f %s"

fun BackupEntry.timeLabel(): String = parseTime(mtime, BACKUP_TIME_FORMAT)

fun LocalAccount.createdLabel(): String = parseTime(createdAt, ACCOUNT_DATE_FORMAT)

private fun parseTime(raw: String, format: DateTimeFormatter): String =
    if (raw.isBlank()) {
        "—"
    } else {
        runCatching { OffsetDateTime.parse(raw).format(format) }.getOrDefault(raw)
    }

/** 备份体积按 1024 进位；与桌面端表格的口径一致，不引入十进制 MB。 */
fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, SIZE_FORMAT, bytes / 1024.0 / 1024 / 1024, "GB")
    bytes >= 1024L * 1024 -> String.format(Locale.US, SIZE_FORMAT, bytes / 1024.0 / 1024, "MB")
    bytes >= 1024L -> String.format(Locale.US, SIZE_FORMAT, bytes / 1024.0, "KB")
    else -> "$bytes B"
}

/** `account.list` / `backup.list` 的容器；只在这里出现，不给界面直接用。 */
@Serializable
internal data class AccountsBody(val accounts: List<LocalAccount> = emptyList())

@Serializable
internal data class BackupsBody(
    val backups: List<BackupEntry> = emptyList(),
    val dir: String = "",
)

/** 与 `ProfileStore` 共用一套宽松解析：服务端加字段不该把旧客户端读崩。 */
internal val ADMIN_JSON = ProfileStore.DEFAULT_JSON
