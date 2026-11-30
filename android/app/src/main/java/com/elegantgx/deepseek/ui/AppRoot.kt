package com.elegantgx.deepseek.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.connection.ConnectionController
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.ui.screens.AccountCreateScreen
import com.elegantgx.deepseek.ui.screens.BackupDeleteConfirmScreen
import com.elegantgx.deepseek.ui.screens.BackupDetailScreen
import com.elegantgx.deepseek.ui.screens.BackupRestoreConfirmScreen
import com.elegantgx.deepseek.ui.screens.ChatScreen
import com.elegantgx.deepseek.ui.screens.DrawerScreen
import com.elegantgx.deepseek.ui.screens.HealthzOkScreen
import com.elegantgx.deepseek.ui.screens.HealthzScreen
import com.elegantgx.deepseek.ui.screens.LaunchScreen
import com.elegantgx.deepseek.ui.screens.LocalLoginScreen
import com.elegantgx.deepseek.ui.screens.LogoutDialog
import com.elegantgx.deepseek.ui.screens.PickerScreen
import com.elegantgx.deepseek.ui.screens.RemoteDetailScreen
import com.elegantgx.deepseek.ui.screens.RemoteFailedScreen
import com.elegantgx.deepseek.ui.screens.RemoteLoginScreen
import com.elegantgx.deepseek.ui.screens.RemoteOfflineScreen
import com.elegantgx.deepseek.ui.screens.ServerAccountsAddScreen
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
import com.elegantgx.deepseek.ui.screens.TodoScreen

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
    val chat by runtime.chatState.collectAsStateWithLifecycle()
    val send: (UiEvent) -> Unit = remember(controller) {
        { event: UiEvent ->
            controller.send(event)
            Unit
        }
    }

    // 冷启动：Activity 重建会再走一次，controller 自己保证只做一次。
    LaunchedEffect(controller) { controller.boot() }

    when (ui.route) {
        // ---------- 01 / 02 ----------
        Route.Launch -> LaunchScreen(ui, send)
        is Route.Picker -> PickerScreen(ui, info, send)

        // ---------- 03 / 04 / 05 / 06 / 08 ----------
        Route.ServerUninit -> ServerUninitScreen(ui, send)
        Route.ServerPreparing -> ServerPreparingScreen(ui, send)
        Route.ServerFailed -> ServerFailedScreen(ui, send)
        Route.AccountCreate -> AccountCreateScreen(ui, send)
        Route.ServerReady -> ServerReadyScreen(ui, send)

        // ---------- 09 / 10 ----------
        Route.ServerStopped -> ServerStoppedScreen(ui, info, send)
        Route.ServerLocal -> ServerLocalScreen(ui, info, send)

        // ---------- 14 / 44 / 16 / 46 / 18 / 19 / 45 ----------
        Route.Healthz -> HealthzScreen(ui, send)
        is Route.HealthzOk -> HealthzOkScreen(ui, send)
        is Route.RemoteLogin -> RemoteLoginScreen(ui, send)
        Route.LocalLogin -> LocalLoginScreen(ui, send)
        is Route.RemoteDetail -> RemoteDetailScreen(ui, info, send)
        is Route.RemoteOffline -> RemoteOfflineScreen(ui, send)
        is Route.RemoteFailed -> RemoteFailedScreen(ui, send)

        // ---------- 11 / 12 / 13 / 37 ----------
        is Route.ChatWelcome, is Route.ChatMain -> ChatScreen(
            runtime = runtime,
            info = info,
            onSettings = { controller.send(UiEvent.OpenDrawer) },
            onNewChat = {
                // 空态与有消息的聊天都要回到「没有活动会话」，再让状态机换到 11。
                runtime.store.value?.newChat()
                controller.send(UiEvent.NewChat)
            },
        )
        is Route.ChatDrawer -> DrawerScreen(
            ui = ui,
            chat = chat,
            info = info,
            onEvent = send,
            onOpenSession = { id -> runtime.store.value?.selectSession(id) },
        )
        is Route.Settings -> SettingsScreen(
            info = info,
            onBack = { controller.send(UiEvent.Back) },
            onServer = { controller.send(UiEvent.OpenServerDetail) },
            onLogout = { controller.send(UiEvent.Logout) },
        )

        // ---------- 20–26 本机管理 ----------
        Route.ServerAccounts -> ServerAccountsScreen(ui, info, admin, send)
        Route.ServerAccountsAdd -> ServerAccountsAddScreen(ui, info, admin, send)
        Route.ServerBackups -> ServerBackupsScreen(ui, admin, send)
        Route.BackupDetail -> BackupDetailScreen(ui, admin, send)
        Route.BackupRestoreConfirm -> BackupRestoreConfirmScreen(ui, admin, runtime, send)
        Route.BackupDeleteConfirm -> BackupDeleteConfirmScreen(ui, admin, send)
        Route.ServerHost -> ServerHostScreen(ui, admin, send)

        // ---------- 47 ----------
        is Route.LogoutConfirm -> LogoutDialog(ui, send)

        // ---------- 还没接的（27–36、38–43） ----------
        is Route.AccountManage, is Route.AccountUsername, is Route.AccountPassword,
        is Route.DataManage, is Route.DataApiKey, is Route.DataDeleteConfirm, is Route.DataImportConfirm,
        is Route.FontSize, is Route.AppearanceDialog, is Route.LanguageDialog, is Route.License,
        is Route.ChatMenu, is Route.ChatSelect, is Route.ChatHold, is Route.ChatHoldCancel,
        is Route.SourceCard, is Route.ChatBrowse,
        -> TodoScreen(ui.route, ui, send)
    }
}
