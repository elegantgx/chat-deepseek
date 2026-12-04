package com.elegantgx.deepseek.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.connection.ConnectionController
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.ui.screens.AccountCreateScreen
import com.elegantgx.deepseek.ui.screens.AccountManageScreen
import com.elegantgx.deepseek.ui.screens.AccountPasswordScreen
import com.elegantgx.deepseek.ui.screens.AccountUsernameScreen
import com.elegantgx.deepseek.ui.screens.AppearanceDialogScreen
import com.elegantgx.deepseek.ui.screens.BackupDeleteConfirmScreen
import com.elegantgx.deepseek.ui.screens.BackupDetailScreen
import com.elegantgx.deepseek.ui.screens.BackupRestoreConfirmScreen
import com.elegantgx.deepseek.ui.screens.DataApiKeyScreen
import com.elegantgx.deepseek.ui.screens.DataDeleteConfirmScreen
import com.elegantgx.deepseek.ui.screens.DataImportConfirmScreen
import com.elegantgx.deepseek.ui.screens.DataManageScreen
import com.elegantgx.deepseek.ui.screens.FontSizeScreen
import com.elegantgx.deepseek.ui.screens.HealthzOkScreen
import com.elegantgx.deepseek.ui.screens.HealthzScreen
import com.elegantgx.deepseek.ui.screens.LanguageDialogScreen
import com.elegantgx.deepseek.ui.screens.LaunchScreen
import com.elegantgx.deepseek.ui.screens.LicenseScreen
import com.elegantgx.deepseek.ui.screens.LocalLoginScreen
import com.elegantgx.deepseek.ui.screens.LogoutDialog
import com.elegantgx.deepseek.ui.screens.PickerScreen
import com.elegantgx.deepseek.ui.screens.RemoteDetailScreen
import com.elegantgx.deepseek.ui.screens.RemoteFailedScreen
import com.elegantgx.deepseek.ui.screens.RemoteLoginScreen
import com.elegantgx.deepseek.ui.screens.RemoteOfflineScreen
import com.elegantgx.deepseek.ui.screens.ServerAccountsAddScreen
import com.elegantgx.deepseek.ui.screens.chat.ChatWithDrawer
import com.elegantgx.deepseek.ui.screens.ServerAccountsScreen
import com.elegantgx.deepseek.ui.screens.ServerBackupsScreen
import com.elegantgx.deepseek.ui.screens.ServerFailedScreen
import com.elegantgx.deepseek.ui.screens.ServerHostScreen
import com.elegantgx.deepseek.ui.screens.ServerLocalScreen
import com.elegantgx.deepseek.ui.screens.ServerPreparingScreen
import com.elegantgx.deepseek.ui.screens.ServerReadyScreen
import com.elegantgx.deepseek.ui.screens.ServerStoppedScreen
import com.elegantgx.deepseek.ui.screens.ServerUninitScreen
import com.elegantgx.deepseek.ui.screens.SettingsScreen
import com.elegantgx.deepseek.ui.screens.chat.BrowseScreen
import com.elegantgx.deepseek.ui.screens.chat.ChatScreen

/**
 * 全 App 唯一的「现在画哪一屏」分叉点：`when (ui.route)`。
 *
 * 这里**不做判断**——不去看「登录没登录」「服务在不在跑」，那些都已经在
 * [com.elegantgx.deepseek.data.connection.transition] 的表里算完了。
 *
 * [when] 不写 `else`：新增一个 [Route] 就编不过，直到有人给它写一屏。
 * 这是故意的——默认分支恰恰是「新屏悄悄走进了上一屏的界面」的入口。
 */
@Composable
fun AppRoot(controller: ConnectionController, runtime: ChatRuntime, admin: LocalAdmin) {
    val ui by controller.state.collectAsStateWithLifecycle()
    val info by runtime.info.collectAsStateWithLifecycle()
    // 「断开」会把 info 清空；19/45 的账户行用断开前最后一份已连接身份补（只认同一台）。
    var lastKnownInfo by remember { mutableStateOf<ConnectionInfo?>(null) }
    LaunchedEffect(info) {
        if (info.target != null && info.username.isNotBlank()) {
            lastKnownInfo = info
        }
    }
    val chat by runtime.chatState.collectAsStateWithLifecycle()
    val send: (UiEvent) -> Unit = remember(controller) {
        { event: UiEvent ->
            controller.send(event)
            Unit
        }
    }

    // 冷启动：Activity 重建会再走一次，controller 自己保证只做一次。
    LaunchedEffect(controller) { controller.boot() }

    // 系统返回键就是出口表里那条全局的 `Back` 边：有来路弹一层，栈空回 01。
    // 01 自己不再拦，交给系统退出 App。浮层（38/39/42 的 Dialog/Sheet）有各自的
    // dismiss 回调，会先消费掉返回键，走不到这里。
    BackHandler(enabled = ui.route != Route.Launch) { send(UiEvent.Back) }

    when (val route = ui.route) {
        // ---------- 01 / 02 ----------
        Route.Launch -> LaunchScreen(ui, send)
        is Route.Picker -> PickerScreen(ui, send)

        // ---------- 03 / 04 / 05 / 06 / 08 ----------
        Route.ServerUninit -> ServerUninitScreen(ui, admin, send)
        Route.ServerPreparing -> ServerPreparingScreen(ui, admin, send)
        Route.ServerFailed -> ServerFailedScreen(ui, admin, send)
        Route.AccountCreate -> AccountCreateScreen(ui, send)
        Route.ServerReady -> ServerReadyScreen(ui, admin, send)

        // ---------- 09 / 10 ----------
        Route.ServerStopped -> ServerStoppedScreen(ui, admin, send)
        Route.ServerLocal -> ServerLocalScreen(ui, admin, send)

        // ---------- 14 / 44 / 16 / 46 / 18 / 19 / 45 ----------
        Route.Healthz -> HealthzScreen(ui, send)
        is Route.HealthzOk -> HealthzOkScreen(ui, send)
        is Route.RemoteLogin -> RemoteLoginScreen(ui, send)
        Route.LocalLogin -> LocalLoginScreen(ui, send)
        is Route.RemoteDetail -> RemoteDetailScreen(ui, info, send)
        is Route.RemoteOffline -> RemoteOfflineScreen(ui, lastKnownInfo, send)
        is Route.RemoteFailed -> RemoteFailedScreen(ui, lastKnownInfo, send)

        // ---------- 11 / 12 / 13 / 37–42 ----------
        // 11 与 37 是同一屏的两种数据状态（空态 / 有消息），所以共用一个 Composable，
        // 靠 store.activeId 分叉；第一条消息发出去后由状态机把 11 换成 37。
        // 38/39/42 是盖在 37 上的浮层（浮卡 / 选中态 / 来源抽屉）；40/41 的录音浮层也一样。
        // 40/41 必须和 37 共用同一个 Composable：换屏会换组合，按住中的手势会被销毁，
        // 松手事件就收不到了（手势挂在输入卡里，浮层只是它的另一种画法）。
        // 11/37/12 共用一个宿主：抽屉进度跟手，页面连续推拉；12 不再单独换一棵界面。
        is Route.ChatWelcome, is Route.ChatMain, is Route.ChatDrawer -> ChatWithDrawer(
            runtime = runtime,
            ui = ui,
            chat = chat,
            info = info,
            onEvent = send,
            onOpenSession = { id -> runtime.store.value?.selectSession(id) },
        )
        is Route.ChatMenu, is Route.ChatSelect,
        is Route.SourceCard, is Route.ChatHold, is Route.ChatHoldCancel,
        -> ChatScreen(runtime = runtime, ui = ui, onEvent = send)
        is Route.Settings -> SettingsScreen(ui = ui, info = info, onEvent = send)

        // ---------- 20–26 本机管理 ----------
        Route.ServerAccounts -> ServerAccountsScreen(ui, info, admin, send)
        Route.ServerAccountsAdd -> ServerAccountsAddScreen(ui, info, admin, send)
        Route.ServerBackups -> ServerBackupsScreen(ui, admin, send)
        Route.BackupDetail -> BackupDetailScreen(ui, admin, send)
        Route.BackupRestoreConfirm -> BackupRestoreConfirmScreen(ui, admin, runtime, send)
        Route.BackupDeleteConfirm -> BackupDeleteConfirmScreen(ui, admin, send)
        Route.ServerHost -> ServerHostScreen(ui, admin, send)

        // ---------- 47 ----------
        // 稿子 47 是「设置页上盖一层确认弹窗」：47 不换页，13 还在下面、被遮罩压暗。
        // 只画弹窗会把背景留空（以前就是这样：弹窗浮在一片空底上）。
        is Route.LogoutConfirm -> SettingsScreen(ui = ui, info = info, onEvent = send) {
            LogoutDialog(ui, send)
        }

        // ---------- 27–36：设置子树（数据面 /api/v1） ----------
        is Route.AccountManage -> AccountManageScreen(ui, info, runtime, send)
        is Route.AccountUsername -> AccountUsernameScreen(ui, info, runtime, send)
        is Route.AccountPassword -> AccountPasswordScreen(ui, runtime, send)
        is Route.DataManage -> DataManageScreen(ui, info, runtime, send)
        is Route.DataApiKey -> DataApiKeyScreen(ui, runtime, send)
        is Route.DataDeleteConfirm -> DataDeleteConfirmScreen(ui, info, runtime, send)
        is Route.DataImportConfirm -> DataImportConfirmScreen(ui, info, runtime, send)
        is Route.FontSize -> FontSizeScreen(ui, info, runtime, send)
        is Route.AppearanceDialog -> AppearanceDialogScreen(ui, info, runtime, send)
        is Route.LanguageDialog -> LanguageDialogScreen(ui, info, runtime, send)

        // ---------- 43 站内浏览 ----------
        // 43 是整页（WebView + App 顶栏），不盖在聊天上：地址与标题由路由带着。
        is Route.ChatBrowse -> BrowseScreen(
            url = route.url,
            title = route.title,
            onClose = { send(UiEvent.CloseBrowse) },
        )

        // ---------- 许可 ----------
        is Route.License -> LicenseScreen(ui, send)
    }
}
