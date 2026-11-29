package com.elegantgx.deepseek.data.connection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 逐行照 `docs/android-product.md` §8.1 的出口表断言。
 *
 * 两个方向都要：表里有的边必须走通（[出口表逐行成立]），表外的任何「状态 × 事件」
 * 必须原样返回（[表外的事件一律原样返回]）。后者才是防 if 地狱的那一半——漏写的行为
 * 会以「多了条边」的形式红出来。
 */
class ConnectionMachineTest {
    /** 已断言的（状态, 事件）对；补集就是「表外的格子」。 */
    private val handled = mutableSetOf<Pair<Route, Class<*>>>()

    private fun edge(from: UiState, event: UiEvent, to: Route? = null, check: (UiState) -> Unit = {}) {
        handled += from.route to event.javaClass
        val next = transition(from, event)
        if (to != null) assertEquals(to, next.route, "${from.route} + $event 应到 $to，实际 ${next.route}")
        check(next)
    }

    private fun allRows() {
        // ---------- 01 / 02 ----------
        var s = UiState(route = Route.Launch)
        edge(s, UiEvent.OpenPicker, Route.Picker) { assertEquals(listOf(Route.Launch), it.stack) }

        s = UiState(route = Route.Picker, stack = listOf(Route.Launch), firstUse = false)
        edge(s, UiEvent.PickLocal) { assertEquals(Busy.Probing, it.busy) }
        edge(s, UiEvent.PickRemote, Route.Healthz) {
            assertNull(it.origin)
            assertEquals(listOf(Route.Launch, Route.Picker), it.stack)
        }
        edge(s, UiEvent.IpcReady(initialized = false, loggedIn = false, serveRunning = false), Route.ServerUninit)
        edge(s, UiEvent.IpcReady(initialized = true, loggedIn = false, serveRunning = false), Route.LocalLogin)
        edge(s, UiEvent.IpcReady(initialized = true, loggedIn = true, serveRunning = true), Route.ServerLocal) {
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.IpcReady(initialized = true, loggedIn = true, serveRunning = false), Route.ServerStopped)
        edge(s, UiEvent.IpcFailed, Route.ServerFailed)
        edge(s, UiEvent.Back, Route.Launch)

        // ---------- 03 / 04 / 05 / 06 / 08 ----------
        s = UiState(route = Route.ServerUninit, stack = listOf(Route.Launch))
        edge(s, UiEvent.InitLocal, Route.ServerPreparing) { assertEquals(Busy.Initializing, it.busy) }
        edge(s, UiEvent.OpenPicker, Route.Picker) { assertEquals(false, it.firstUse) }
        edge(s, UiEvent.IpcFailed, Route.ServerFailed)

        s = UiState(route = Route.ServerPreparing, stack = listOf(Route.Launch))
        edge(s, UiEvent.InitFinished, Route.AccountCreate)
        edge(s, UiEvent.InitFailed, Route.ServerFailed)

        s = UiState(route = Route.ServerFailed, stack = listOf(Route.Launch, Route.ServerUninit))
        edge(s, UiEvent.RetryInit, Route.ServerPreparing)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        s = UiState(route = Route.AccountCreate, stack = listOf(Route.Launch))
        edge(s, UiEvent.SubmitAccount, Route.ServerReady)
        edge(s, UiEvent.AccountRejected) { assertNotNull(it.error) }

        s = UiState(route = Route.ServerReady, stack = listOf(Route.Launch))
        edge(s, UiEvent.AutoAdvance, Route.ServerStopped)

        // ---------- 09 / 10 ----------
        s = UiState(route = Route.ServerStopped, stack = listOf(Route.ChatWelcome))
        edge(s, UiEvent.StartService) { assertEquals(Busy.Starting, it.busy) }
        edge(s, UiEvent.ServeStarted, Route.ChatWelcome) { assertEquals(true, it.localRunning) }
        edge(s, UiEvent.ServeFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.OpenServerAccounts, Route.ServerAccounts)
        edge(s, UiEvent.OpenBackups, Route.ServerBackups)
        edge(s, UiEvent.OpenHost, Route.ServerHost)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        s = UiState(route = Route.ServerLocal, stack = listOf(Route.ChatWelcome), localRunning = true)
        edge(s, UiEvent.RestartService) { assertEquals(Busy.Restarting, it.busy) }
        edge(s, UiEvent.StopService) { assertEquals(Busy.Stopping, it.busy) }
        edge(s.copy(busy = Busy.Restarting), UiEvent.ServeStarted, Route.ServerLocal) {
            assertEquals(Busy.None, it.busy)
            assertEquals(true, it.localRunning)
        }
        edge(s, UiEvent.ServeStopped, Route.ServerStopped) { assertEquals(false, it.localRunning) }
        edge(s, UiEvent.ServeFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.OpenServerAccounts, Route.ServerAccounts)
        edge(s, UiEvent.OpenBackups, Route.ServerBackups)
        edge(s, UiEvent.OpenHost, Route.ServerHost)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        // ---------- 11 / 12 / 13 ----------
        s = UiState(route = Route.ChatWelcome, stack = emptyList())
        edge(s, UiEvent.OpenDrawer, Route.ChatDrawer)
        edge(s, UiEvent.HoldToTalk, Route.ChatHold)
        edge(s, UiEvent.NewChat, Route.ChatWelcome)
        edge(s, UiEvent.MessageSent, Route.ChatMain)
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)
        edge(s.copy(origin = "https://chat.example.com"), UiEvent.AuthExpired, Route.RemoteLogin)
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed)

        s = UiState(route = Route.ChatDrawer, stack = listOf(Route.ChatWelcome))
        edge(s, UiEvent.OpenSession, Route.ChatMain)
        edge(s, UiEvent.OpenSettings, Route.Settings)
        edge(s, UiEvent.CloseDrawer, Route.ChatWelcome)
        edge(s, UiEvent.Back, Route.ChatWelcome)

        s = UiState(route = Route.Settings, stack = listOf(Route.ChatWelcome))
        edge(s, UiEvent.OpenServerDetail, Route.ServerStopped)
        edge(s.copy(localRunning = true), UiEvent.OpenServerDetail, Route.ServerLocal)
        edge(s.copy(origin = "https://chat.example.com"), UiEvent.OpenServerDetail, Route.RemoteDetail)
        edge(s, UiEvent.OpenAccountManage, Route.AccountManage)
        edge(s, UiEvent.OpenDataManage, Route.DataManage)
        edge(s, UiEvent.OpenLanguage, Route.LanguageDialog)
        edge(s, UiEvent.OpenAppearance, Route.AppearanceDialog)
        edge(s, UiEvent.OpenFontSize, Route.FontSize)
        edge(s, UiEvent.OpenLicense, Route.License)
        edge(s, UiEvent.Logout, Route.LogoutConfirm)
        edge(s, UiEvent.Back, Route.ChatWelcome)

        // ---------- 37–43 ----------
        s = UiState(route = Route.ChatMain, stack = emptyList())
        edge(s, UiEvent.LongPressMessage, Route.ChatMenu)
        edge(s, UiEvent.SelectText, Route.ChatSelect)
        edge(s, UiEvent.HoldToTalk, Route.ChatHold)
        edge(s, UiEvent.OpenSourceCard, Route.SourceCard)
        edge(s, UiEvent.OpenBrowse, Route.ChatBrowse)
        edge(s, UiEvent.OpenDrawer, Route.ChatDrawer)
        edge(s, UiEvent.AuthExpired, Route.LocalLogin)
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed)

        s = UiState(route = Route.ChatMenu, stack = listOf(Route.ChatMain))
        edge(s, UiEvent.CopyText, Route.ChatMain)
        edge(s, UiEvent.SelectText, Route.ChatMain)
        edge(s, UiEvent.Regenerate, Route.ChatMain)
        edge(s, UiEvent.Speak, Route.ChatMain)
        edge(s, UiEvent.Back, Route.ChatMain)

        s = UiState(route = Route.ChatSelect, stack = listOf(Route.ChatMain))
        edge(s, UiEvent.CopyText, Route.ChatMain)
        edge(s, UiEvent.SelectAll, Route.ChatMain)
        edge(s, UiEvent.Back, Route.ChatMain)

        s = UiState(route = Route.ChatHold, stack = listOf(Route.ChatMain))
        edge(s, UiEvent.ReleaseSend, Route.ChatMain)
        edge(s, UiEvent.SlideToCancel, Route.ChatHoldCancel)

        s = UiState(route = Route.ChatHoldCancel, stack = listOf(Route.ChatMain))
        edge(s, UiEvent.SlideBack, Route.ChatHold)
        edge(s, UiEvent.ReleaseCancel, Route.ChatMain)

        s = UiState(route = Route.SourceCard, stack = listOf(Route.ChatMain))
        edge(s, UiEvent.OpenBrowse, Route.ChatBrowse)
        edge(s, UiEvent.Back, Route.ChatMain)

        s = UiState(route = Route.ChatBrowse, stack = listOf(Route.ChatMain, Route.SourceCard))
        edge(s, UiEvent.CloseBrowse, Route.SourceCard)
        edge(s, UiEvent.Back, Route.SourceCard)

        // ---------- 14 / 44 / 16 / 46 / 18 / 19 / 45 ----------
        s = UiState(route = Route.Healthz, stack = listOf(Route.Picker), origin = "")
        edge(s, UiEvent.SubmitOrigin("https://chat.example.com")) {
            assertEquals("https://chat.example.com", it.origin)
            assertEquals(Busy.Probing, it.busy)
            assertNull(it.error)
        }
        edge(s, UiEvent.ProbeOk, Route.HealthzOk)
        edge(s, UiEvent.ProbeFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.Back, Route.Picker)

        s = UiState(route = Route.HealthzOk, stack = listOf(Route.Picker, Route.Healthz), origin = "https://chat.example.com")
        edge(s, UiEvent.SubmitLogin, Route.RemoteLogin)
        edge(s, UiEvent.Back, Route.Healthz)

        s = UiState(route = Route.RemoteLogin, stack = listOf(Route.ChatMain), origin = "https://chat.example.com")
        edge(s, UiEvent.SubmitLogin) {
            assertEquals(Busy.LoggingIn, it.busy)
            assertNull(it.error)
        }
        edge(s, UiEvent.LoginOk, Route.ChatMain) {
            assertEquals(emptyList(), it.stack)
        }
        edge(s, UiEvent.LoginFailed) {
            assertEquals(Busy.None, it.busy)
            assertNotNull(it.error)
        }
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed)
        edge(s, UiEvent.Back, Route.ChatMain)

        s = UiState(route = Route.LocalLogin, stack = listOf(Route.ChatWelcome))
        edge(s, UiEvent.SubmitLogin) { assertEquals(Busy.LoggingIn, it.busy) }
        edge(s, UiEvent.RequestFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.LoginOk, Route.ChatWelcome)
        edge(s, UiEvent.LoginFailed) { assertNotNull(it.error) }
        edge(s, UiEvent.Back, Route.ChatWelcome)

        s = UiState(route = Route.RemoteDetail, stack = listOf(Route.Settings), origin = "https://chat.example.com")
        edge(s, UiEvent.Disconnect, Route.RemoteOffline)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        s = UiState(route = Route.RemoteOffline, stack = listOf(Route.ChatWelcome), origin = "https://chat.example.com")
        edge(s, UiEvent.Connect) { assertEquals(Busy.Connecting, it.busy) }
        edge(s, UiEvent.ProbeOk, Route.RemoteDetail)
        edge(s, UiEvent.AuthExpired, Route.RemoteLogin)
        edge(s, UiEvent.RequestFailed, Route.RemoteFailed)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        s = UiState(route = Route.RemoteFailed, stack = listOf(Route.ChatWelcome), origin = "https://chat.example.com")
        edge(s, UiEvent.Reconnect) { assertEquals(Busy.Connecting, it.busy) }
        edge(s, UiEvent.ProbeOk, Route.RemoteDetail)
        edge(s, UiEvent.AuthExpired, Route.RemoteLogin)
        edge(s, UiEvent.OpenPicker, Route.Picker)

        // ---------- 20–36：服务器活着才进得去的子页 ----------
        s = UiState(route = Route.ServerAccounts, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.AddAccount, Route.ServerAccountsAdd)
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.ServerAccountsAdd, stack = listOf(Route.ServerLocal, Route.ServerAccounts))
        edge(s, UiEvent.CreateLocalAccount, Route.ServerAccounts)
        edge(s, UiEvent.Back, Route.ServerAccounts)

        s = UiState(route = Route.ServerBackups, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.OpenBackup("b1"), Route.BackupDetail) { assertEquals("b1", it.backupId) }
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.BackupDetail, stack = listOf(Route.ServerLocal, Route.ServerBackups), backupId = "b1")
        edge(s, UiEvent.RestoreBackup, Route.BackupRestoreConfirm)
        edge(s, UiEvent.DeleteBackup, Route.BackupDeleteConfirm)
        edge(s, UiEvent.Back, Route.ServerBackups)

        s = UiState(route = Route.BackupRestoreConfirm, stack = listOf(Route.ServerLocal, Route.BackupDetail), backupId = "b1")
        edge(s, UiEvent.CancelDialog, Route.BackupDetail)
        edge(s, UiEvent.ConfirmDialog, Route.ServerLocal) {
            assertEquals(true, it.localRunning)
            assertNull(it.backupId)
        }

        s = UiState(route = Route.BackupDeleteConfirm, stack = listOf(Route.ServerLocal, Route.BackupDetail), backupId = "b1")
        edge(s, UiEvent.CancelDialog, Route.BackupDetail)
        edge(s, UiEvent.ConfirmDialog, Route.ServerBackups) { assertNull(it.backupId) }

        s = UiState(route = Route.ServerHost, stack = listOf(Route.ServerLocal))
        edge(s, UiEvent.SaveHost, Route.ServerLocal)
        edge(s, UiEvent.Back, Route.ServerLocal)

        s = UiState(route = Route.AccountManage, stack = listOf(Route.Settings))
        edge(s, UiEvent.OpenUsername, Route.AccountUsername)
        edge(s, UiEvent.OpenPassword, Route.AccountPassword)
        edge(s, UiEvent.SwitchUser, Route.LocalLogin)
        edge(s.copy(origin = "https://chat.example.com"), UiEvent.SwitchUser, Route.RemoteLogin)
        edge(s, UiEvent.Back, Route.Settings)

        s = UiState(route = Route.AccountUsername, stack = listOf(Route.Settings, Route.AccountManage))
        edge(s, UiEvent.SubmitUsername, Route.AccountManage)
        edge(s, UiEvent.Back, Route.AccountManage)

        s = UiState(route = Route.AccountPassword, stack = listOf(Route.Settings, Route.AccountManage))
        edge(s, UiEvent.SubmitPassword, Route.AccountManage)
        edge(s, UiEvent.Back, Route.AccountManage)

        s = UiState(route = Route.DataManage, stack = listOf(Route.Settings))
        edge(s, UiEvent.OpenApiKey, Route.DataApiKey)
        edge(s, UiEvent.OpenImport, Route.DataImportConfirm)
        edge(s, UiEvent.OpenDeleteAll, Route.DataDeleteConfirm)
        edge(s, UiEvent.Back, Route.Settings)

        s = UiState(route = Route.DataApiKey, stack = listOf(Route.Settings, Route.DataManage))
        edge(s, UiEvent.SubmitApiKey, Route.DataManage)
        edge(s, UiEvent.Back, Route.DataManage)

        s = UiState(route = Route.DataDeleteConfirm, stack = listOf(Route.Settings, Route.DataManage))
        edge(s, UiEvent.CancelDialog, Route.DataManage)
        edge(s, UiEvent.ConfirmDialog, Route.DataManage)

        s = UiState(route = Route.DataImportConfirm, stack = listOf(Route.Settings, Route.DataManage))
        edge(s, UiEvent.CancelDialog, Route.DataManage)
        edge(s, UiEvent.ConfirmDialog, Route.DataManage)

        s = UiState(route = Route.FontSize, stack = listOf(Route.Settings))
        edge(s, UiEvent.Back, Route.Settings)

        s = UiState(route = Route.License, stack = listOf(Route.Settings))
        edge(s, UiEvent.Back, Route.Settings)

        s = UiState(route = Route.AppearanceDialog, stack = listOf(Route.Settings))
        edge(s, UiEvent.ConfirmDialog, Route.Settings)
        edge(s, UiEvent.Back, Route.Settings)

        s = UiState(route = Route.LanguageDialog, stack = listOf(Route.Settings))
        edge(s, UiEvent.ConfirmDialog, Route.Settings)
        edge(s, UiEvent.Back, Route.Settings)

        // ---------- 47 ----------
        s = UiState(route = Route.LogoutConfirm, stack = listOf(Route.Settings), origin = "https://chat.example.com")
        edge(s, UiEvent.CancelDialog, Route.Settings)
        edge(s, UiEvent.ConfirmLogout, Route.Launch) {
            assertNull(it.origin)
            assertEquals(true, it.firstUse)
            assertEquals(emptyList(), it.stack)
        }
    }

    @Test
    fun 出口表逐行成立() {
        allRows()
    }

    @Test
    fun 表外的事件一律原样返回() {
        allRows()
        for (route in allRoutes) {
            val state = UiState(route = route)
            for (event in allEvents) {
                if (handled.contains(route to event.javaClass)) continue
                assertEquals(state, transition(state, event), "$route + $event 不在表里，却动了")
            }
        }
    }

    private companion object {
        val allRoutes: List<Route> = listOf(
            Route.Launch, Route.Picker, Route.ServerUninit, Route.ServerPreparing, Route.ServerFailed,
            Route.AccountCreate, Route.ServerReady, Route.ServerStopped, Route.ServerLocal,
            Route.ChatWelcome, Route.ChatDrawer, Route.Settings, Route.Healthz, Route.RemoteLogin,
            Route.RemoteDetail, Route.RemoteOffline, Route.ServerAccounts, Route.ServerAccountsAdd,
            Route.ServerBackups, Route.BackupDetail, Route.BackupRestoreConfirm, Route.BackupDeleteConfirm,
            Route.ServerHost, Route.AccountManage, Route.AccountUsername, Route.AccountPassword,
            Route.DataManage, Route.DataApiKey, Route.DataDeleteConfirm, Route.DataImportConfirm,
            Route.FontSize, Route.AppearanceDialog, Route.LanguageDialog, Route.ChatMain, Route.ChatMenu,
            Route.ChatSelect, Route.ChatHold, Route.ChatHoldCancel, Route.SourceCard, Route.ChatBrowse,
            Route.HealthzOk, Route.RemoteFailed, Route.LocalLogin, Route.LogoutConfirm, Route.License,
        )

        val allEvents: List<UiEvent> = listOf(
            UiEvent.Back, UiEvent.OpenPicker, UiEvent.PickLocal, UiEvent.PickRemote,
            UiEvent.InitLocal, UiEvent.RetryInit, UiEvent.SubmitAccount, UiEvent.AccountRejected,
            UiEvent.AutoAdvance, UiEvent.StartService, UiEvent.RestartService, UiEvent.StopService,
            UiEvent.OpenServerAccounts, UiEvent.OpenBackups, UiEvent.OpenHost, UiEvent.SaveHost,
            UiEvent.AddAccount, UiEvent.CreateLocalAccount, UiEvent.OpenBackup("x"),
            UiEvent.RestoreBackup, UiEvent.DeleteBackup, UiEvent.CancelDialog, UiEvent.ConfirmDialog,
            UiEvent.OpenDrawer, UiEvent.CloseDrawer, UiEvent.OpenSession, UiEvent.NewChat,
            UiEvent.OpenSettings, UiEvent.OpenServerDetail, UiEvent.OpenAccountManage,
            UiEvent.OpenDataManage, UiEvent.OpenLanguage, UiEvent.OpenAppearance, UiEvent.OpenFontSize,
            UiEvent.OpenLicense, UiEvent.OpenUsername, UiEvent.OpenPassword, UiEvent.SubmitUsername,
            UiEvent.SubmitPassword, UiEvent.SwitchUser, UiEvent.OpenApiKey, UiEvent.SubmitApiKey,
            UiEvent.ExportHistory, UiEvent.OpenImport, UiEvent.OpenDeleteAll, UiEvent.Logout,
            UiEvent.ConfirmLogout, UiEvent.SubmitOrigin("https://x"), UiEvent.SubmitLogin,
            UiEvent.Connect, UiEvent.Disconnect, UiEvent.Reconnect, UiEvent.LongPressMessage,
            UiEvent.SelectText, UiEvent.CopyText, UiEvent.SelectAll, UiEvent.Regenerate, UiEvent.Speak,
            UiEvent.HoldToTalk, UiEvent.SlideToCancel, UiEvent.ReleaseSend, UiEvent.ReleaseCancel,
            UiEvent.SlideBack, UiEvent.OpenSourceCard, UiEvent.OpenBrowse, UiEvent.CloseBrowse,
            UiEvent.MessageSent, UiEvent.IpcReady(false, false, false), UiEvent.IpcFailed,
            UiEvent.InitFinished, UiEvent.InitFailed, UiEvent.ServeStarted, UiEvent.ServeFailed,
            UiEvent.ServeStopped, UiEvent.ProbeOk, UiEvent.ProbeFailed, UiEvent.LoginOk,
            UiEvent.LoginFailed, UiEvent.AuthExpired, UiEvent.RequestFailed,
        )
    }
}
