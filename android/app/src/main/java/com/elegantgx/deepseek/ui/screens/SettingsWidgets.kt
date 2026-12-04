package com.elegantgx.deepseek.ui.screens

import androidx.compose.runtime.Composable
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.history.ArchiveException
import com.elegantgx.deepseek.data.history.ArchiveLimitException
import com.elegantgx.deepseek.data.history.BackupException
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.i18n.text

/**
 * 设置 / 管理组还留着的几个薄包装：同屏红字、同屏绿字、确认弹窗，
 * 以及把异常翻成一句用户能看懂的话的工具函数。
 *
 * 2026-12-05 换装收尾时删掉了已经没人用的 `SettingsGroup`/`SettingsRow`/`SettingsDivider`/
 * `FormField`/`ChoiceRow`——控件都在 `ui/components/DsForms.kt` 里实现一次，别留两套入口。
 */

/** 同屏红字。与 [ScreenScaffold] 顶部的 `ui.error` 分开：那一条是状态机的，这一条是本次操作的。 */
@Composable
fun FormError(message: UiText?) {
    DsFormMessage(text = message?.text(), tone = DsMessageTone.Error)
}

/** 同屏绿字：保存成功这类「不需要用户处理」的反馈。 */
@Composable
fun FormNotice(message: UiText?) {
    DsFormMessage(text = message?.text(), tone = DsMessageTone.Success)
}

/**
 * 确认对话框。32/33 的稿子是「在数据管理页上盖一层」，调用方把本页内容画在下面即可。
 * [working] 期间两个按钮都禁用：确认已经提交了，再点一次只会发第二遍。
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    working: Boolean = false,
    error: UiText? = null,
) {
    DsConfirmDialog(
        title = title,
        body = body,
        confirmText = confirmText,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        danger = danger,
        working = working,
        error = error?.text(),
    )
}

/**
 * 会话过期只认服务端的 `unauthorized`。
 *
 * 401 不都是会话过期：改密码的旧密码错是 `invalid_credentials`，验 Key 时上游拒的是
 * Key 本身。把它们一起送去登录页，用户输错一次旧密码就得重新登录。
 */
internal fun ApiException.isSessionExpired(): Boolean = status == 401 && code == "unauthorized"

/**
 * 给用户看的一句话。数据层已经带上 [UiText] 的（归档、校验、语音等）直接用；
 * 服务端的 400/409 自带文案（Web 端直接显示）包成 [UiText.Raw] 原样透出；
 * 网络错误与归档错误在本地判、用资源文案。不需要 Context：这里只构造，取值在界面层。
 */
internal fun Throwable.failureText(): UiText = when {
    this is BackupException -> error.message
    this is ArchiveException || this is ArchiveLimitException ->
        UiText.res(R.string.android_archive_invalid)
    this is UiTextException -> text
    this is ApiException && uiText != null -> uiText
    this is ApiException && isNetwork -> UiText.res(R.string.android_network_failed)
    this is ApiException -> message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: UiText.res(R.string.android_operation_failed)
    else -> message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: UiText.res(R.string.android_operation_failed)
}
