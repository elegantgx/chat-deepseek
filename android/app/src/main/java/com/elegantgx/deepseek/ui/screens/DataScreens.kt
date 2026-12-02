package com.elegantgx.deepseek.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.Busy
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.history.exportFileName
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsDivider
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 30–33 数据管理（稿子 `data-manage` / `data-apikey` / `data-import-confirm` /
 * `data-delete-confirm`）。
 *
 * 导出/导入都走系统的文件选择器（SAF）：App 不需要存储权限，也不必自己挑目录。
 * 导入的文件先拷进 `cacheDir` 再交给 ZIP 读取器——SAF 给的是流，而归档读取要按偏移随机读。
 *
 * 32/33 在稿子里是「数据管理页上盖一层」，所以这两屏仍把 [DataManageScreen] 画在下面，
 * 只是确认框统一用共享的 `.modal`（[ConfirmDialog]）。视觉阶段不改跳转。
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
    var error by remember { mutableStateOf<UiText?>(null) }
    var notice by remember { mutableStateOf<UiText?>(null) }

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
                // 归档里的错误/拒绝模板写「导出时界面上的话」：resolver 用当前 Context 构造。
                val resolve: (UiText) -> String = { text -> text.resolve(context) }
                val archive = runtime.exportHistory(resolve)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(archive.bytes) }
                        ?: error(context.getString(R.string.android_write_failed))
                }
                notice = UiText.res(R.string.android_exported, "name" to archive.name)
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
        title = stringResource(R.string.android_data_manage),
        ui = ui,
        onEvent = onEvent,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsSettingsGroup {
                DsSettingsRow(
                    title = "API Key",
                    icon = R.drawable.ds_key,
                    value = if (info.hasApiKey) tr(R.string.android_saved) else tr(R.string.android_not_saved),
                    onClick = { onEvent(UiEvent.OpenApiKey) },
                )
            }

            // 稿子：第二张卡与第一张之间 24（`.settings-group + .settings-group`）。
            Spacer(modifier = Modifier.height(24.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = stringResource(R.string.export_all_label),
                    icon = R.drawable.ds_export,
                    subtitle = if (working) tr(R.string.android_packing) else null,
                    enabled = !working,
                    onClick = { export.launch(exportFileName()) },
                )
                DsSettingsDivider()
                DsSettingsRow(
                    title = stringResource(R.string.history_import),
                    icon = R.drawable.ds_import,
                    enabled = !working,
                    onClick = { onEvent(UiEvent.OpenImport) },
                )
            }

            // 危险行是独立卡，与上一张卡之间 30（`.settings-card.is-standalone`）。
            Spacer(modifier = Modifier.height(30.dp))
            DsSettingsGroup {
                DsSettingsRow(
                    title = stringResource(R.string.delete_all_sessions),
                    icon = R.drawable.ds_trash,
                    danger = true,
                    enabled = !working,
                    onClick = { onEvent(UiEvent.OpenDeleteAll) },
                )
            }

            if (error != null || notice != null) {
                Spacer(modifier = Modifier.height(16.dp))
                FormError(error)
                FormNotice(notice)
            }

            // 稿子 `.loop-note`：共享的 DsNote 已经是 12/18、左缩进 17、上留 24。
            DsNote(text = tr(R.string.android_delete_all_note))
        }
    }
}

/**
 * 31 API Key。服务端永远不返回明文，所以输入框**从空开始**，已保存时只显示状态；
 * 保存前先让服务端拿它请求一次 DeepSeek（与网页端一致），验不过就不落库。
 *
 * 稿子 `data-apikey` 是单输入页（胶囊输入 + 整宽确认），所以这里不再放说明段落，
 * 只把「已配置 / 未配置」放在输入框上方，让状态看得见。
 */
@Composable
fun DataApiKeyScreen(
    ui: UiState,
    info: ConnectionInfo,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var key by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }
    var notice by remember { mutableStateOf<UiText?>(null) }

    ScreenScaffold(title = "API Key", ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DsText(
                text = if (info.hasApiKey) {
                    stringResource(R.string.android_configured)
                } else {
                    stringResource(R.string.android_not_configured)
                },
                style = DsType.fieldHint,
                color = dsColors.text3,
            )
            Spacer(modifier = Modifier.height(8.dp))
            DsPillField(
                value = key,
                onValueChange = { key = it; error = null; notice = null },
                placeholder = "sk-…",
                enabled = !working,
                error = error != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            if (error != null) {
                Spacer(modifier = Modifier.height(12.dp))
                FormError(error)
            }
            if (notice != null) {
                Spacer(modifier = Modifier.height(12.dp))
                FormNotice(notice)
            }
            Spacer(modifier = Modifier.height(20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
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
                            error = UiText.res(R.string.android_api_key_invalid)
                        } else {
                            error = e.failureText()
                        }
                    } finally {
                        working = false
                    }
                }
                },
                enabled = key.isNotBlank() && !working && ui.busy == Busy.None,
                height = DsDimens.buttonLarge,
                shape = DsShapes.pill,
                textStyle = DsType.buttonLarge,
            )
            if (info.hasApiKey) {
                Spacer(modifier = Modifier.height(12.dp))
                WideOutlinedButton(text = tr(R.string.android_clear_api_key), ui = ui, enabled = !working) {
                    working = true
                    error = null
                    notice = null
                    scope.launch {
                        try {
                            runtime.clearApiKey()
                            key = ""
                            notice = UiText.res(R.string.android_api_key_cleared)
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
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    DataManageScreen(ui, info, runtime, onEvent)
    ConfirmDialog(
        title = tr(R.string.android_delete_all_title),
        body = tr(R.string.android_delete_all_note),
        confirmText = tr(R.string.delete),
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
    var error by remember { mutableStateOf<UiText?>(null) }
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
                    } ?: error(context.getString(R.string.android_read_failed))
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
        title = tr(R.string.android_import_title),
        body = progress?.let { (done, total) ->
            tr(R.string.android_importing_progress, "done" to done, "total" to total)
        } ?: tr(R.string.android_import_body),
        confirmText = tr(R.string.android_import),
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
