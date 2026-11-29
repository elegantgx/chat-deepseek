package com.elegantgx.deepseek.data.connection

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

    // ---------- 03 / 04 / 05 / 06 / 08 ----------
    data object InitLocal : UiEvent
    data object RetryInit : UiEvent
    data object SubmitAccount : UiEvent

    /** 提交被服务端拒（不是字段错）：留在本屏贴红字，不换屏。 */
    data object AccountRejected : UiEvent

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
    data object SubmitLogin : UiEvent
    data object Connect : UiEvent
    data object Disconnect : UiEvent
    data object Reconnect : UiEvent

    // ---------- 聊天 ----------
    data object LongPressMessage : UiEvent
    data object SelectText : UiEvent
    data object CopyText : UiEvent
    data object SelectAll : UiEvent
    data object Regenerate : UiEvent
    data object Speak : UiEvent
    data object HoldToTalk : UiEvent
    data object SlideToCancel : UiEvent
    data object ReleaseSend : UiEvent
    data object ReleaseCancel : UiEvent
    data object SlideBack : UiEvent
    data object OpenSourceCard : UiEvent
    data object OpenBrowse : UiEvent
    data object CloseBrowse : UiEvent
    data object MessageSent : UiEvent

    // ---------- 系统 ----------

    /** ipc 起来了，顺带把「初始化过没、登录过没、服务在不在跑」带回来。 */
    data class IpcReady(
        val initialized: Boolean,
        val loggedIn: Boolean,
        val serveRunning: Boolean,
    ) : UiEvent

    data object IpcFailed : UiEvent
    data object InitFinished : UiEvent
    data object InitFailed : UiEvent
    data object ServeStarted : UiEvent
    data object ServeFailed : UiEvent
    data object ServeStopped : UiEvent
    data object ProbeOk : UiEvent
    data object ProbeFailed : UiEvent
    data object LoginOk : UiEvent
    data object LoginFailed : UiEvent

    /** 任何 `/api/v1` 回 401：统一推登录页，本机去 46、远程去 16。 */
    data object AuthExpired : UiEvent

    /** 网络错误 / 5xx：统一落 45。业务错误不走这里，留在原屏贴字。 */
    data object RequestFailed : UiEvent
}
