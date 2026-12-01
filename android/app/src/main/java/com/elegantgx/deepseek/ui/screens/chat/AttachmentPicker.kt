package com.elegantgx.deepseek.ui.screens.chat

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.elegantgx.deepseek.data.files.OutgoingFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * 选文件：SAF 多选，读成 [OutgoingFile] 后回调；失败走 [onError]。
 *
 * 这里只做「把 Uri 变成字节 + 文件名 + MIME」这一件事，**不做扩展名白名单和大小校验**：
 * 校验归状态层的 `addDraftFiles` / `validateDraftFiles`，它会对整批给同一个拒绝原因。
 * 放在这里重复一遍，只会出现两处规则慢慢走岔。
 *
 * 返回的函数就是「打开选择器」，由调用方挂到回形针按钮上。
 */
@Composable
internal fun rememberAttachmentPicker(
    onPicked: (List<OutgoingFile>) -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val resolver = LocalContext.current.contentResolver
    // 在主线程的 scope 里收尾：读完回主线程再改界面状态，不在 IO 线程碰 Compose 状态。
    val scope = rememberCoroutineScope()
    // */* 是刻意的：系统选择器里能看到的都能选，哪些格式最终会被拒由状态层统一判断。
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        // 取消选择返回空列表；用户改主意不是错误，什么都不做。
        if (uris.isEmpty()) {
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            // 读字节可能很慢（云盘文件要现下载），整批放 IO；回调回到主线程。
            val files = withContext(Dispatchers.IO) { readOutgoingFiles(resolver, uris) }
            if (files == null) {
                // 整批放弃而不是跳过坏的那个：半批附件会让用户以为「选中的都加上了」。
                onError("读取附件失败")
            } else {
                onPicked(files)
            }
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/**
 * 把一批 Uri 读成 [OutgoingFile]；任一读失败就返回 null（调用方据此放弃整批）。
 *
 * `OutgoingFile.size` 由 `bytes.size` 推出来，所以这里读到的 SIZE 只用来给缓冲一个初值，
 * 真正的长度以读到的字节为准（SAF 对云文件偶尔给 0 或不实的 SIZE）。
 */
private fun readOutgoingFiles(
    resolver: ContentResolver,
    uris: List<Uri>,
): List<OutgoingFile>? {
    val files = ArrayList<OutgoingFile>(uris.size)
    for (uri in uris) {
        val file = try {
            readOutgoingFile(resolver, uri)
        } catch (error: Exception) {
            // 权限撤销、provider 崩溃、流读一半断开都在这里收口；单条失败即整批失败。
            null
        }
        if (file == null) {
            return null
        }
        files += file
    }
    return files
}

/** 读一个 Uri；拿不到名字/类型/字节都按缺省值兜底，读不到字节则返回 null。 */
private fun readOutgoingFile(resolver: ContentResolver, uri: Uri): OutgoingFile? {
    val (name, size) = queryNameAndSize(resolver, uri)
    val mimeType = resolver.getType(uri) ?: "application/octet-stream"
    val bytes = resolver.openInputStream(uri)?.use { input ->
        // 初值封顶 8MB：SIZE 可能是异常大的值，直接拿它开数组会先 OOM，还没读到内容就失败了。
        val initialCapacity = size.coerceIn(0L, BYTES_HINT_LIMIT).toInt()
        ByteArrayOutputStream(initialCapacity).use { output ->
            input.copyTo(output)
            output.toByteArray()
        }
    } ?: return null
    return OutgoingFile(
        // 本地 id 同时就是服务端原件 id：上传时按它保存，消息里的附件 id 与之一致。
        id = UUID.randomUUID().toString(),
        name = name,
        isImage = mimeType.startsWith("image/"),
        mimeType = mimeType,
        bytes = bytes,
    )
}

/** 读 DISPLAY_NAME 与 SIZE；缺列/空值都按缺省处理（名字兜底「附件」，大小 0 交给调用方当未知）。 */
private fun queryNameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long> {
    var name: String? = null
    var size = 0L
    resolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                name = cursor.getString(nameIndex)
            }
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                size = cursor.getLong(sizeIndex)
            }
        }
    }
    return (name?.takeIf { it.isNotBlank() } ?: "附件") to size
}

/** SIZE 只作缓冲初值时的上限；超过它就不必按原尺寸预分配。 */
private const val BYTES_HINT_LIMIT = 8L * 1024L * 1024L
