package com.elegantgx.deepseek.ui.screens

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.history.ArchiveException
import com.elegantgx.deepseek.data.history.ArchiveLimitException
import com.elegantgx.deepseek.data.history.BackupException
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 会话过期只认服务端的 `unauthorized`。
 *
 * 401 不都是会话过期：改密码的旧密码错是 `invalid_credentials`，验 Key 时上游拒的是 Key 本身。
 * 把它们一起送去登录页，用户输错一次旧密码就得重新登录。
 */
internal fun ApiException.isSessionExpired(): Boolean = status == 401 && code == "unauthorized"

/**
 * 界面里「一次接口动作」的统一外壳：过期交给登录页、其余错误交给调用方，收尾只在 finally 里做。
 * 只抽这三件事，动作体与错误文案仍留在各屏——4 处带 401 特判 / 清理 / 提示音的流程不套进来。
 */
internal fun CoroutineScope.launchApiAction(
    onEvent: (UiEvent) -> Unit,
    onFailure: (Throwable) -> Unit,
    onFinally: () -> Unit = {},
    action: suspend () -> Unit,
) {
    launch {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (e is ApiException && e.isSessionExpired()) {
                onEvent(UiEvent.AuthExpired)
            } else {
                onFailure(e)
            }
        } finally {
            onFinally()
        }
    }
}

/**
 * 给用户看的一句话。数据层已经带上 [UiText] 的（归档、校验、语音等）直接用；
 * 服务端的 400/409 自带文案包成 [UiText.Raw] 原样透出；网络错误与归档错误在本地判。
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
    // OOM 不要露出 "Failed to allocate a 240239624 byte allocation…"：用户看不懂，
    // 能做的只有关应用再试；文案不绑定「导入/导出」，两条路径共用。
    this is OutOfMemoryError -> UiText.res(R.string.android_out_of_memory)
    else -> message?.takeIf { it.isNotBlank() }?.let(UiText::raw)
        ?: UiText.res(R.string.android_operation_failed)
}
