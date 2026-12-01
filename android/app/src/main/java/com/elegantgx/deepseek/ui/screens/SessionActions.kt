package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 12 会话抽屉的「会话操作」：12 在稿子里只有会话行右侧的「⋯」（无稿），
 * 3a-1 不画逐行按钮，改成**长按整行**打开底部抽屉。
 *
 * 纯函数（[displaySessionTitle] / [renameTarget]）与浮层放在一起，
 * 让「保存键什么时候可点」这类判断能脱离 Compose 直接单测。文案不在这里硬编码：
 * 空标题的显示值由调用方传进来（资源里的 `untitled_chat`），纯函数保持可测。
 */

/** 列表行与重命名框共用同一个显示标题：空标题一律显示调用方给的空标题文案。 */
internal fun displaySessionTitle(title: String, untitled: String): String =
    title.ifBlank { untitled }

/**
 * 重命名「保存」是否真的会改标题：返回要写回的 trim 后标题，不该改时返回 null。
 *
 * 判据照 Web `SessionItem.tsx` 的 `title.trim() && title.trim() !== displayTitle`：
 * 空白输入不触发改名；只改了首尾空格时也不算改名（否则会为同一个标题白写一次服务端）。
 * 当前标题为空时拿「新对话」参与比较，与输入框预填的内容保持一致。
 */
internal fun renameTarget(draft: String, currentTitle: String, untitled: String): String? {
    val trimmed = draft.trim()
    if (trimmed.isEmpty() || trimmed == displaySessionTitle(currentTitle, untitled)) {
        return null
    }
    return trimmed
}

/** 长按会话行后的底部抽屉：重命名 / 删除 / 取消，不换屏。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionActionSheet(
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            // 删除是不可恢复动作，与 Web 一样用 error 色标出来。
            TextButton(onClick = onRename, modifier = Modifier.fillMaxWidth()) {
                Text(tr(R.string.session_item_menu_rename_option), modifier = Modifier.fillMaxWidth())
            }
            TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr(R.string.delete),
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(tr(R.string.cancel), modifier = Modifier.fillMaxWidth())
            }
        }
    }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.android_rename_chat)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text(tr(R.string.android_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { target?.let(onSave) }, enabled = target != null) {
                Text(stringResource(R.string.account_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * 删除确认框：文案与 Web 的 `deleteSessionModalContentTitle` / `deleteSessionWithFilesDescription` 对齐。
 *
 * [deleting] 期间两个按钮都禁用并显示「正在删除…」：删除要先停生成、等在途保存收尾，
 * 不是瞬间完成，重复点只会再排一次删除。
 */
@Composable
internal fun DeleteSessionDialog(
    deleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text(stringResource(R.string.delete_session_modal_content_title)) },
        text = {
            Column {
                Text(stringResource(R.string.delete_session_with_files_description))
                if (deleting) {
                    Text(stringResource(R.string.android_deleting), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !deleting) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !deleting) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
