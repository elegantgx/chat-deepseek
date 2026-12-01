package com.elegantgx.deepseek.data.connection

import com.elegantgx.deepseek.data.text.UiText

/**
 * 驱动 [Route] 变化的事件。分两类：
 *
 * - **用户意图**：点了某个按钮、按了返回。
 * - **系统结果**：ipc 探测回来了、初始化成了、请求失败了。
 *
 * 状态机只认事件，不认「谁调用」；所以同一个目标既能被用户点出来，也能被系统推出来，
 * 都走同一条边。事件名尽量跟稿子上的按钮一致，对表的时候一眼能认。
 *
 * 表单内容（用户名、密码、地址输入框的实时文字）不进事件：它们是界面的局部状态，
 * 只有按下提交时，界面才带着结果发一个事件。
 */
sealed interface UiEvent {
    /** 任何屏幕的返回/关闭；目标由栈决定，不再为每屏造一个「回到 X」。 */
    data object Back : UiEvent

    // ---------- 01 / 02 ----------
    data object OpenPicker : UiEvent
    data object PickLocal : UiEvent

    /** 远程卡或「连接远程」：两者都先进 14 探活。 */
    data object PickRemote : UiEvent

    // ---------- 冷启动 ----------
    /**
     * 进程起来了。界面只在第一次挂载时发一次；Activity 重建重复发是 no-op。
     *
     * 它不是一个屏幕上的动作——`Launch` 既是 01，也是「还没决定去哪」的那个瞬间。
     */
    data object Boot : UiEvent

    /** 档案是空的：这台设备上从没有过任何服务器。 */
    data object BootedNoProfile : UiEvent

    /** 有档案，但没有一条可用凭据（登出过）。 */
    data object BootedNoCredential : UiEvent

    /** 数据目录被清过，本机需要重新初始化。 */
    data object BootedUninitialized : UiEvent

    /** 服务在跑但没有登录态。[server] 说清是本机还是哪台远程。 */
    data class BootedNeedLogin(val server: Server) : UiEvent

    /** 有凭据但服务端不认了（401）。 */
    data class BootedAuthExpired(val server: Server) : UiEvent

    /** 会话恢复成功，直接进聊天。 */
    data class BootedReady(val server: Server) : UiEvent

    /** 本机服务拉不起来。 */
    data object BootedServeFailed : UiEvent

    /** ipc 本身起不来。 */
    data object BootedIpcFailed : UiEvent

    /** 远程连不上（网络错误），不是凭据问题。 */
    data class BootedNetworkFailed(val server: Server) : UiEvent

    // ---------- 03 / 04 / 05 / 06 / 08 ----------
    data object InitLocal : UiEvent
    data object RetryInit : UiEvent
    data class SubmitAccount(val username: String, val password: String) : UiEvent

    /** 提交被服务端拒（不是字段错）：留在本屏贴红字，不换屏。 */
    data object AccountRejected : UiEvent

    /** 本地就该挡住的输入错（空字段、地址没有主机名）：正文就是那句红字。 */
    data class InputRejected(val message: UiText) : UiEvent

    /** 06 的「创建」真成了：建完 Owner 才有 08。 */
    data object AccountCreated : UiEvent

    /** 08 这类过程屏：显示完就走，没有按钮可点。 */
    data object AutoAdvance : UiEvent

    // ---------- 09 / 10 ----------
    data object StartService : UiEvent
    data object RestartService : UiEvent
    data object StopService : UiEvent
    data object OpenServerAccounts : UiEvent
    data object OpenBackups : UiEvent
    data object OpenHost : UiEvent
    data object SaveHost : UiEvent

    // ---------- 本机账户 / 备份 ----------
    data object AddAccount : UiEvent
    data object CreateLocalAccount : UiEvent
    data class OpenBackup(val id: String) : UiEvent
    data object RestoreBackup : UiEvent
    data object DeleteBackup : UiEvent
    data object CancelDialog : UiEvent
    data object ConfirmDialog : UiEvent

    /**
     * 24 的「恢复并重启」失败。
     *
     * [serviceRunning] 是执行器回报的现场：服务还在就跑，留在 24 贴红字；已经停了就落 09，
     * 否则 24 会显示「运行中」而实际没服务。消息来自 ipc 的 detail（例如归档损坏），
     * 不在状态机里另编一句。
     */
    data class BackupRestoreFailed(val message: UiText, val serviceRunning: Boolean) : UiEvent

    // ---------- 11 / 12 / 13 / 37 ----------
    data object OpenDrawer : UiEvent
    data object CloseDrawer : UiEvent
    data object OpenSession : UiEvent
    data object NewChat : UiEvent
    data object OpenSettings : UiEvent
    data object OpenServerDetail : UiEvent
    data object OpenAccountManage : UiEvent
    data object OpenDataManage : UiEvent
    data object OpenLanguage : UiEvent
    data object OpenAppearance : UiEvent
    data object OpenFontSize : UiEvent
    data object OpenLicense : UiEvent

    // ---------- 账号 / 数据 ----------
    data object OpenUsername : UiEvent
    data object OpenPassword : UiEvent
    data object SubmitUsername : UiEvent
    data object SubmitPassword : UiEvent
    data object SwitchUser : UiEvent
    data object OpenApiKey : UiEvent
    data object SubmitApiKey : UiEvent
    data object ExportHistory : UiEvent
    data object OpenImport : UiEvent
    data object OpenDeleteAll : UiEvent

    // ---------- 退出 ----------
    data object Logout : UiEvent
    data object ConfirmLogout : UiEvent

    // ---------- 远程 ----------
    data class SubmitOrigin(val origin: String) : UiEvent

    /**
     * 带着一组凭据提交登录。44 的「登录」也用它（那时还没填凭据，用户名密码为空）：
     * 同一个按钮在同一条链上走两段，状态机自己看当前在哪屏就知道该干什么。
     */
    data class SubmitLogin(val username: String, val password: String) : UiEvent
    data object Connect : UiEvent
    data object Disconnect : UiEvent
    data object Reconnect : UiEvent

    // ---------- 聊天 ----------

    /**
     * 长按了哪条消息。载荷与 `Route.ChatMenu` 的构造参数是同一个值：
     * 事件只负责「说要打开」，状态机把它钉进路由，之后所有动作都从路由读目标，
     * 不再在事件里重复带一遍。
     */
    data class LongPressMessage(val messageId: String) : UiEvent

    /** 进入 39：整条消息进选中态。 */
    data class SelectText(val messageId: String) : UiEvent

    data object CopyText : UiEvent
    data object SelectAll : UiEvent
    data object Regenerate : UiEvent
    data object Speak : UiEvent
    data object HoldToTalk : UiEvent
    data object SlideToCancel : UiEvent
    data object ReleaseSend : UiEvent
    data object ReleaseCancel : UiEvent
    data object SlideBack : UiEvent

    /**
     * 打开某条回复的 42 来源卡。
     *
     * [sourceIndex] 是正文角标的来源编号（`[citation:N]` 的 N）：非 null 时只显示这一条；
     * null 是「N 个网页」入口，显示完整来源总览。
     */
    data class OpenSourceCard(val messageId: String, val sourceIndex: Int? = null) : UiEvent

    /** 在 App 内打开一个网页（42 → 43）：地址与标题在打开的这一刻就定下来。 */
    data class OpenBrowse(val url: String, val title: String) : UiEvent

    data object CloseBrowse : UiEvent
    data object MessageSent : UiEvent

    // ---------- 系统 ----------

    /**
     * ipc 起来了，顺带把「初始化过没、服务在不在跑、数据面会话还能不能用」带回来。
     *
     * [sessionReady] 只有服务在跑时才可能为真：执行器会顺手用磁盘上的 cookie 恢复一次，
     * 恢复得出就说明「这台拿来就能聊」。
     */
    data class IpcReady(
        val initialized: Boolean,
        val sessionReady: Boolean,
        val serveRunning: Boolean,
    ) : UiEvent

    data object IpcFailed : UiEvent
    data object InitFinished : UiEvent
    data object InitFailed : UiEvent
    data object ServeStarted : UiEvent
    data object ServeFailed : UiEvent
    data object ServeStopped : UiEvent

    /** 服务起来了，但数据面没有登录态：去 46 重新登录（本机注册过就不该再走首次流程）。 */
    data object ServeNeedLogin : UiEvent
    /**
     * 探活成功，**带着测通的那个地址**。
     *
     * 14 屏自己不存地址（地址只在输入框里），所以结果必须把它带回来：没有地址的
     * 「测试成功」说不清测的是哪台，就是上一轮探活的迟到回报落到了 44。
     */
    data class ProbeOk(val origin: String) : UiEvent
    data object ProbeFailed : UiEvent
    data object LoginOk : UiEvent
    data object LoginFailed : UiEvent

    /** 任何 `/api/v1` 回 401：统一推登录页，本机去 46、远程去 16。 */
    data object AuthExpired : UiEvent

    /** 网络错误 / 5xx：统一落 45。业务错误不走这里，留在原屏贴字。 */
    data object RequestFailed : UiEvent
}
