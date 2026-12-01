package com.elegantgx.deepseek.data.connection

import com.elegantgx.deepseek.data.text.UiText

/**
 * 进入本机时探回来的三件事。
 *
 * [sessionReady] 说的是**数据面**：`/api/v1` 的 cookie 还在、`store` 也建起来了，能直接聊天。
 * 它**不是** ipc 的登录态（`auth.whoami` 的 `authenticated`）——那是控制面的另一套 token，
 * 和聊天用的 Cookie 互不通用。以前拿 ipc 的登录态当「登录了没」，结果每次切回本机都被赶去
 * 46 重输密码，而磁盘上的会话明明还能用。
 */
data class IpcFacts(
    val initialized: Boolean,
    val sessionReady: Boolean,
    val serveRunning: Boolean,
)

/**
 * 冷启动的结局。**只描述事实，不描述该画哪屏**——事实到屏幕的映射在状态机里，
 * 这样换一套界面（或者以后加一个「上次用的是哪台」的提示）不用改执行器。
 */
sealed interface BootOutcome {
    /** 档案是空的：这台设备上从没有过任何服务器。 */
    data object NoProfile : BootOutcome

    /** 有档案但没有一条可用凭据（登出过）。 */
    data object NoCredential : BootOutcome

    /** 数据目录被清过，本机需要重新初始化。 */
    data object Uninitialized : BootOutcome

    /** 服务在跑但登录态没了。 */
    data class NeedLogin(val server: Server) : BootOutcome

    /** 有凭据但服务端不认了。 */
    data class AuthExpired(val server: Server) : BootOutcome

    /** 恢复成功。 */
    data class Ready(val server: Server) : BootOutcome

    /** 本机服务拉不起来。 */
    data object ServeFailed : BootOutcome

    /** ipc 本身起不来。 */
    data object IpcFailed : BootOutcome

    /** 远程连不上，不是凭据问题。 */
    data class NetworkFailed(val server: Server) : BootOutcome
}

/**
 * 本机「进聊天」这件事的三种结局。
 *
 * 它不是「serve 起没起来」——起服务只是其中一步。要能聊天还得有 `/api/v1` 的登录态，
 * 两步任一没成都会落到这里，所以入口必须是三态而不是布尔。
 */
sealed interface ServeEntry {
    data object Started : ServeEntry

    /** 服务或 store 起不来（端口没回报、会话列表拉不回来）。 */
    data object Failed : ServeEntry

    /** 服务起来了，但没有可用登录态：去 46 重新登录。 */
    data object NeedLogin : ServeEntry
}

sealed interface ProbeOutcome {
    data object Ok : ProbeOutcome
    data object Failed : ProbeOutcome
}

sealed interface LoginOutcome {
    data object Ok : LoginOutcome

    /** 401：用户名或密码不对。 */
    data object BadCredential : LoginOutcome

    /** 网络错误 / 5xx：远程去 45，本机留在原屏贴字。 */
    data object NetworkFailed : LoginOutcome

    /** 本地就该挡住的（空字段、地址没有主机名、明文 HTTP 指向远程）。 */
    data class Rejected(val message: UiText) : LoginOutcome
}

/**
 * 执行器要实现的全部原始动作。做成接口是为了**能在 JVM 上被 fake**：
 * 真正的实现要摸 `File`、Keystore 和真 ipc 子进程，测试机上跑不起来；
 * 而「什么时候调哪个动作」恰好是最容易写错、也最该有测试的部分。
 *
 * 约定：这些方法自己吞掉预期内的失败并换成返回值，不往外抛（取消除外）。
 * 调用方是 [ConnectionController]，它只认返回值。
 */
interface ConnectionPort {
    suspend fun boot(): BootOutcome

    /** 拉起 ipc 并探一次；拉不起来返回 null。 */
    suspend fun startIpc(): IpcFacts?

    /** 离开本机：在跑就停 serve，然后关 ipc，再关掉当前连接。 */
    suspend fun closeLocal()

    /** 首次使用的头两步（建目录、建库）；失败返回 false。 */
    suspend fun initLocalData(): Boolean

    /** 建第一个 Owner 并直接登录进去。 */
    suspend fun createOwner(username: String, password: String): LoginOutcome

    suspend fun startServe(): ServeEntry
    suspend fun restartServe(): ServeEntry
    suspend fun stopServe(): Boolean

    suspend fun probe(origin: String): ProbeOutcome

    /**
     * 45 的「重连」：用档案里已存的凭据恢复远程会话，不重输地址/密码。
     *
     * 结局复用 [BootOutcome] 的远程四种：Ready / AuthExpired / NeedLogin / NetworkFailed。
     */
    suspend fun reconnectRemote(origin: String): BootOutcome

    /** 登录目标是一等值：本机是 [Server.Local]，远程带着地址，没有「null 顺手当本机」。 */
    suspend fun login(server: Server, username: String, password: String): LoginOutcome

    /** 只掐连接，保留凭据与档案。 */
    suspend fun closeSession()

    /** 关连接、停 serve、关 ipc、清凭据。 */
    suspend fun logout()
}
