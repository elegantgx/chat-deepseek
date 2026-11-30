package com.elegantgx.deepseek.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.history.exportFileName
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 30–33 数据管理。
 *
 * 导出/导入都走系统的文件选择器（SAF）：App 不需要存储权限，也不必自己挑目录。
 * 导入的文件先拷进 `cacheDir` 再交给 ZIP 读取器——SAF 给的是流，而归档读取要按偏移随机读。
 */

@Composable
fun DataManageScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val export = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }
        working = true
        error = null
        notice = null
        scope.launch {
            try {
                val archive = runtime.exportHistory()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(archive.bytes) }
                        ?: error("这个位置写不进去")
                }
                notice = "已导出 ${archive.name}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    error = e.failureText()
                }
            } finally {
                working = false
            }
        }
    }

    ScreenScaffold(
        title = "数据管理",
        ui = ui,
        onEvent = onEvent,
        subtitle = info.serverLabel.ifBlank { null },
    ) {
        SettingsGroup {
            SettingsRow(
                title = "API Key",
                value = if (info.hasApiKey) "已保存" else "未保存",
                onClick = { onEvent(UiEvent.OpenApiKey) },
            )
        }

        SettingsGroup {
            SettingsRow(
                title = "导出所有历史对话",
                detail = if (working) "正在打包…" else null,
                enabled = !working,
                onClick = { export.launch(exportFileName()) },
            )
            SettingsDivider()
            SettingsRow(
                title = "导入历史对话",
                enabled = !working,
                onClick = { onEvent(UiEvent.OpenImport) },
            )
        }

        SettingsGroup {
            SettingsRow(
                title = "删除所有对话",
                danger = true,
                enabled = !working,
                onClick = { onEvent(UiEvent.OpenDeleteAll) },
            )
        }

        FormError(error)
        FormNotice(notice)
        Text(
            "删除后无法找回，服务器上的附件和草稿也会一起删除。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 31 API Key。服务端永远不返回明文，所以输入框**从空开始**，已保存时只显示状态；
 * 保存前先让服务端拿它请求一次 DeepSeek（与网页端一致），验不过就不落库。
 */
@Composable
fun DataApiKeyScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "API Key",
        ui = ui,
        onEvent = onEvent,
        subtitle = if (info.hasApiKey) "已配置" else "未配置",
    ) {
        Text(
            if (info.hasApiKey) {
                "服务端已经保存了一个 Key。要换就输入新的，旧的会在保存成功后失效。"
            } else {
                "Key 只保存在服务端并加密存储，App 与网页都读不回来。"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        FormField(
            value = key,
            onValueChange = { key = it; error = null; notice = null },
            label = "API Key",
            enabled = !working,
            placeholder = "sk-…",
            password = true,
            keyboardType = KeyboardType.Password,
        )
        FormError(error)
        FormNotice(notice)
        WideButton(text = "确认", ui = ui, enabled = key.isNotBlank() && !working) {
            working = true
            error = null
            notice = null
            scope.launch {
                try {
                    runtime.saveApiKey(key.trim())
                    onEvent(UiEvent.SubmitApiKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e is ApiException && e.isSessionExpired()) {
                        onEvent(UiEvent.AuthExpired)
                    } else if (e is ApiException && e.status == 401) {
                        // 走到这里说明会话还在，401 是 DeepSeek 对 Key 的拒绝。
                        error = "这个 Key 无效。"
                    } else {
                        error = e.failureText()
                    }
                } finally {
                    working = false
                }
            }
        }
        if (info.hasApiKey) {
            WideOutlinedButton(text = "清除已保存的 Key", ui = ui, enabled = !working) {
                working = true
                error = null
                notice = null
                scope.launch {
                    try {
                        runtime.clearApiKey()
                        key = ""
                        notice = "已清除。"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (e is ApiException && e.isSessionExpired()) {
                            onEvent(UiEvent.AuthExpired)
                        } else {
                            error = e.failureText()
                        }
                    } finally {
                        working = false
                    }
                }
            }
        }
    }
}

/** 32 删除确认：稿子是在数据管理页上盖一层，所以本屏把 30 画在下面。 */
@Composable
fun DataDeleteConfirmScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    DataManageScreen(ui, info, runtime, onEvent)
    ConfirmDialog(
        title = "删除所有对话？",
        body = "删除后无法找回，服务器上的附件和草稿也会一起删除。",
        confirmText = "删除",
        danger = true,
        working = working,
        error = error,
        onConfirm = {
            working = true
            error = null
            scope.launch {
                try {
                    runtime.clearHistory()
                    onEvent(UiEvent.ConfirmDialog)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (e is ApiException && e.isSessionExpired()) {
                        onEvent(UiEvent.AuthExpired)
                    } else {
                        error = e.failureText()
                        working = false
                    }
                }
            }
        },
        onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
    )
}

/**
 * 33 导入确认。点「导入」才打开文件选择器：先让用户看清「会覆盖现有全部对话」，
 * 再让他去挑文件，顺序反了就成了「选完了才知道后果」。
 */
@Composable
fun DataImportConfirmScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val pick = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }
        working = true
        error = null
        progress = null
        scope.launch {
            val file = File(context.cacheDir, "import-${UUID.randomUUID()}.zip")
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("读不到这个文件")
                }
                runtime.importHistory(file) { done, total -> progress = done to total }
                onEvent(UiEvent.ConfirmDialog)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e is ApiException && e.isSessionExpired()) {
                    onEvent(UiEvent.AuthExpired)
                } else {
                    error = e.failureText()
                }
            } finally {
                file.delete()
                working = false
                progress = null
            }
        }
    }

    DataManageScreen(ui, info, runtime, onEvent)
    ConfirmDialog(
        title = "导入历史对话？",
        body = progress?.let { (done, total) -> "正在导入 $done / $total 个会话…" }
            ?: "文件会覆盖现有的全部对话和附件，原来的内容无法找回。",
        confirmText = "导入",
        danger = true,
        working = working,
        error = error,
        onConfirm = {
            error = null
            pick.launch(
                arrayOf(
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/octet-stream",
                ),
            )
        },
        onDismiss = { if (!working) onEvent(UiEvent.CancelDialog) },
    )
}
