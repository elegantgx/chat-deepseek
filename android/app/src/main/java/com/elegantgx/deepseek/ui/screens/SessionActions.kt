package com.elegantgx.deepseek.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsField
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 12 会话抽屉的「会话操作」：长按会话行打开菜单，重命名/删除各一个确认弹窗（共用
 * `DsConfirmDialog`）。纯函数与浮层放一起，让「保存键何时可点」能脱离 Compose 单测。
 */

/** 列表行与重命名框共用同一个显示标题：空标题一律显示调用方给的空标题文案。 */
internal fun displaySessionTitle(title: String, untitled: String): String =
    title.ifBlank { untitled }

/**
 * 重命名「保存」是否真的会改标题：返回要写回的 trim 标题，不该改时返回 null。判据照 Web
 * `SessionItem.tsx`：空白输入、只改首尾空格都不算改名；当前标题为空时拿「新对话」比较。
 */
internal fun renameTarget(draft: String, currentTitle: String, untitled: String): String? {
    val trimmed = draft.trim()
    if (trimmed.isEmpty() || trimmed == displaySessionTitle(currentTitle, untitled)) {
        return null
    }
    return trimmed
}

/**
 * 重命名框：预填当前显示标题（空标题预填「新对话」），保存键按 [renameTarget] 的判据禁用。
 *
 * 输入框草稿只活在这个对话框里：取消即丢弃，不写回列表，也不进草稿层。
 */
@Composable
internal fun RenameSessionDialog(
    currentTitle: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val untitled = tr(R.string.untitled_chat)
    val displayTitle = displaySessionTitle(currentTitle, untitled)
    var draft by remember(displayTitle) { mutableStateOf(displayTitle) }
    val target = renameTarget(draft, currentTitle, untitled)
    DsConfirmDialog(
        title = tr(R.string.android_rename_chat),
        confirmText = stringResource(R.string.account_save),
        onConfirm = { target?.let(onSave) },
        onDismiss = onDismiss,
        confirmEnabled = target != null,
        content = {
            DsField(
                value = draft,
                onValueChange = { draft = it },
                label = tr(R.string.android_title),
            )
        },
    )
}

/**
 * 删除确认框：文案与 Web 的 `deleteSessionModalContentTitle` 对齐。[deleting] 期间两钮禁用
 * 并显示「正在删除…」——删除要先停生成、等在途保存，重复点只会再排一次。
 */
@Composable
internal fun DeleteSessionDialog(
    deleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    DsConfirmDialog(
        title = stringResource(R.string.delete_session_modal_content_title),
        body = buildString {
            append(stringResource(R.string.delete_session_with_files_description))
            if (deleting) {
                append("\n")
                append(stringResource(R.string.android_deleting))
            }
        },
        confirmText = stringResource(R.string.delete),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        danger = true,
        working = deleting,
    )
}
