package com.elegantgx.deepseek.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.elegantgx.deepseek.data.history.ArchiveLimitException
import com.elegantgx.deepseek.data.history.ExportedArchive
import com.elegantgx.deepseek.data.history.exportFileName
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.ConnectionInfo
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.data.text.UiTextException
import com.elegantgx.deepseek.ui.components.DsConfirmDialog
import com.elegantgx.deepseek.ui.components.DsFormMessage
import com.elegantgx.deepseek.ui.components.DsMessageTone
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPillField
import com.elegantgx.deepseek.ui.components.DsPrimaryButton
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsDimens
import com.elegantgx.deepseek.ui.theme.DsShapes
import com.elegantgx.deepseek.ui.theme.DsType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 30–33 数据管理。导出/导入都走系统文件选择器（SAF），导入先拷进 `cacheDir` 再交给 ZIP 读取器
 * （SAF 给的是流，归档读取要按偏移随机读）。32/33 在稿子里是「数据管理页上盖一层」，
 * 底页仍画 [DataManageScreen]，确认框统一用共享的 `.modal`（[DsConfirmDialog]）。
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
        scope.launchApiAction(
            onEvent = onEvent,
            onFailure = { e ->
                // 导出超出 ZIP32 上限不是「文件损坏」，别复用导入归档的错误文案。
                error = if (e is ArchiveLimitException) {
                    UiText.res(R.string.android_export_too_large)
                } else {
                    e.failureText()
                }
            },
            onFinally = { working = false },
        ) {
            // 归档里的错误/拒绝模板写「导出时界面上的话」：resolver 用当前 Context 构造。
            val resolve: (UiText) -> String = { text -> text.resolve(context) }
            // SAF 在用户选路径时就已经把空文件建出来了；导出/拷贝中途失败必须把它删掉，
            // 否则用户手里会留一个 0B 或半截 ZIP。先在本机 cache 把归档完整写出来，再一次性
            // 抄进 SAF，最后按字节数核对——成功就是完整文件，失败就什么都不留。
            var archive: ExportedArchive? = null
            try {
                val generated = runtime.exportHistory(resolve)
                archive = generated
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw UiTextException(UiText.res(R.string.android_write_failed))
                    output.use { generated.writeTo(it) }
                    val written = context.contentResolver.openFileDescriptor(uri, "r")
                        ?.use { it.statSize } ?: -1L
                    // -1 表示 provider 报不出大小（云端文档常见），按成功处理；有大小就必须一致。
                    if (written >= 0 && written != generated.size) {
                        throw UiTextException(UiText.res(R.string.android_write_failed))
                    }
                }
                notice = UiText.res(R.string.android_exported)
            } catch (e: CancellationException) {
                discardDocument(context, uri)
                throw e
            } catch (e: Throwable) {
                discardDocument(context, uri)
                throw e
            } finally {
                // 大历史导出是落到 cache 的临时文件：不管拷贝成功失败都要删。
                archive?.discard()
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
                    // 稿子这张危险卡只有一行红字 + 垃圾桶，没有箭头。
                    showChevron = false,
                    onClick = { onEvent(UiEvent.OpenDeleteAll) },
                )
            }

            if (error != null || notice != null) {
                Spacer(modifier = Modifier.height(16.dp))
                DsFormMessage(text = error?.text())
                DsFormMessage(text = notice?.text(), tone = DsMessageTone.Success)
            }

            // 稿子 `.loop-note`：共享的 DsNote 已经是 12/18、左缩进 17、上留 24。
            DsNote(text = tr(R.string.android_delete_all_note))
        }
    }
}

/**
 * 31 API Key。服务端不返回明文，输入框从空开始；保存前先让服务端验一次（与网页端一致），
 * 验不过不落库。稿子只有「胶囊输入 + 整宽确认」，没有状态行/清除按钮/说明段落。
 */
@Composable
fun DataApiKeyScreen(
    ui: UiState,
    runtime: ChatRuntime,
    onEvent: (UiEvent) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }

    ScreenScaffold(title = "API Key", ui = ui, onEvent = onEvent) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 稿子 `data-apikey` 只有「胶囊输入 + 确认」；已保存与否由 30 的 API Key 行说明。
            DsPillField(
                value = key,
                onValueChange = { key = it; error = null },
                placeholder = tr(R.string.android_api_key_placeholder),
                enabled = !working,
                error = error != null,
                password = true,
                keyboardType = KeyboardType.Password,
            )
            if (error != null) {
                Spacer(modifier = Modifier.height(12.dp))
                DsFormMessage(text = error?.text())
            }
            Spacer(modifier = Modifier.height(20.dp))
            DsPrimaryButton(
                text = tr(R.string.android_confirm),
                onClick = {
                working = true
                error = null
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
    DsConfirmDialog(
        title = tr(R.string.android_delete_all_title),
        body = tr(R.string.android_delete_all_note),
        confirmText = tr(R.string.delete),
        danger = true,
        working = working,
        error = error?.text(),
        onConfirm = {
            working = true
            error = null
            scope.launchApiAction(
                onEvent = onEvent,
                onFailure = {
                    error = it.failureText()
                    working = false
                },
            ) {
                runtime.clearHistory()
                onEvent(UiEvent.ConfirmDialog)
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
    DsConfirmDialog(
        title = tr(R.string.android_import_title),
        body = progress?.let { (done, total) ->
            tr(R.string.android_importing_progress, "done" to done, "total" to total)
        } ?: tr(R.string.android_import_body),
        confirmText = tr(R.string.android_import),
        danger = true,
        working = working,
        error = error?.text(),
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

/**
 * 删掉 SAF 刚创建出来的文档。失败（provider 不支持删除等）只当尽力而为：能删掉是最干净的，
 * 删不掉也不能让错误处理本身再抛一个异常盖住真正的原因。
 */
private fun discardDocument(context: Context, uri: Uri) {
    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}
