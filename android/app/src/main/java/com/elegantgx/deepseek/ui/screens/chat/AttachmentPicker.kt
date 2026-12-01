package com.elegantgx.deepseek.ui.screens.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.state.MAX_DRAFT_FILES
import com.elegantgx.deepseek.ui.i18n.formatTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 附件来源：拍照 / 相册 / 文件三个入口。
 *
 * 来源浮层是**输入卡里的内联一块**（不是弹窗）：[isOpen] 为真时输入卡下方展开三个来源，
 * 同时输入卡的「+」变成「×」（点一下收起）。画法归 `ChatInputBar`，这里只提供状态与动作，
 * 换皮（3a-2 的三块瓷砖）只动界面，不碰三个 launcher。
 *
 * **这里不做数量/大小/格式校验**：校验归状态层的 `addDraftFiles` / `validateDraftFiles`，
 * 三个入口都只是「把来源变成 [OutgoingFile]」。放这里重复一遍，只会出现两处规则慢慢走岔。
 */
internal class AttachmentPickerState(
    /** 来源浮层是否展开；输入卡的「+」据此变成「×」。 */
    val isOpen: State<Boolean>,
    /** 「+」/「×」：展开或收起来源。 */
    val toggle: () -> Unit,
    /** 收起来源（选完一个来源时调用）。 */
    val close: () -> Unit,
    /** 启动某个来源。 */
    val pick: (AttachmentSource) -> Unit,
)

/**
 * 附件来源。选哪个来源（这里的三个 launcher）和怎么画（抽屉 / 3a-2 的瓷砖）分开：
 * 画法只回调一个来源，不碰 contract，换皮时不用碰启动逻辑。
 */
internal enum class AttachmentSource { CAMERA, GALLERY, FILES }

/**
 * 接线三个来源并返回 [AttachmentPickerState]。
 *
 * - 拍照：`TakePicture` + [FileProvider]，不需要 `CAMERA` 权限（拍照的是系统相机 App）；
 * - 相册：`PickMultipleVisualMedia`，旧系统会自动回退到 `ACTION_OPEN_DOCUMENT`，同样不要存储权限；
 * - 文件：保持原来的 `OpenMultipleDocuments` + 任意 MIME 语义不变。
 *
 * 只有「相册」用系统图片选择器而不是 `ACTION_GET_CONTENT`：通配选择器会把相机/下载目录里的
 * 视频也放进来，而视频格式不在上传白名单里，选了必被拒；相册只收图片，少走一次必然失败的拒绝。
 */
@Composable
internal fun rememberAttachmentPicker(
    onPicked: (List<OutgoingFile>) -> Unit,
    onError: (String) -> Unit,
): AttachmentPickerState {
    val context = LocalContext.current
    val resolver = context.contentResolver
    // 在主线程的 scope 里收尾：读完回主线程再改界面状态，不在 IO 线程碰 Compose 状态。
    val scope = rememberCoroutineScope()
    val sheetOpen = remember { mutableStateOf(false) }
    // 拍照时本 App 退到后台，系统可能回收进程；Uri 只存成字符串才能跟着 saved state 回来，
    // 否则回来时相机刚写完的文件没人认领。
    var pendingPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }

    /** 三个来源共用的收尾：取消（空列表）不是错误，读失败整批放弃。 */
    fun readUris(uris: List<Uri>) {
        if (uris.isEmpty()) {
            return
        }
        scope.launch {
            // 读字节可能很慢（云盘文件要现下载），整批放 IO；回调回到主线程。
            val fallbackName = context.getString(R.string.android_attachment)
            val files = withContext(Dispatchers.IO) {
                readOutgoingFiles(resolver, uris, fallbackName)
            }
            if (files == null) {
                // 整批放弃而不是跳过坏的那个：半批附件会让用户以为「选中的都加上了」。
                onError(context.getString(R.string.android_attachment_read_failed))
            } else {
                onPicked(files)
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        // 上限取状态层同一个常量：一次能选多少张由这里限制，「草稿里最多几个」仍归状态层判断。
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_DRAFT_FILES),
    ) { uris -> readUris(uris) }

    // 系统文件选择器：能看到的都能选，哪些格式最终会被拒由状态层统一判断。
    val filesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> readUris(uris) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { saved ->
        val path = pendingPhotoPath
        pendingPhotoPath = null
        if (!saved || path == null) {
            // 用户在相机里取消（返回 false）不是错误，什么都不做；占位文件已经没用了，顺手删掉。
            path?.let { File(it).delete() }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val photo = withContext(Dispatchers.IO) { readCapturedPhoto(File(path)) }
            if (photo == null) {
                onError(context.getString(R.string.android_attachment_read_failed))
            } else {
                onPicked(listOf(photo))
            }
        }
    }

    /** 建占位文件、换成 FileProvider Uri 再拉起系统相机；任何一步不可用都归到同一句错误文案。 */
    fun launchCamera() {
        val photoFile = try {
            createPhotoFile(context)
        } catch (error: Exception) {
            onError(context.getString(R.string.android_photo_failed))
            return
        }
        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
        } catch (error: Exception) {
            // 路径没在 file_provider_paths.xml 里暴露时 getUriForFile 会抛，这属于配置错误；
            // 对用户仍按「拍照不可用」报，不把异常抛到界面线程。
            photoFile.delete()
            onError(context.getString(R.string.android_photo_failed))
            return
        }
        pendingPhotoPath = photoFile.absolutePath
        try {
            cameraLauncher.launch(uri)
        } catch (error: Exception) {
            // 没有相机 App（部分模拟器/精简系统）会在 launch 时抛 ActivityNotFoundException。
            pendingPhotoPath = null
            photoFile.delete()
            onError(context.getString(R.string.android_photo_failed))
        }
    }

    /** 一个来源对应一个真实动作；画法（抽屉/瓷砖）只决定调用哪一个，不重复写启动逻辑。 */
    fun launch(source: AttachmentSource) {
        when (source) {
            AttachmentSource.CAMERA -> launchCamera()
            AttachmentSource.GALLERY -> galleryLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
            // */* 是刻意的：系统选择器里能看到的都能选，哪些格式最终会被拒由状态层统一判断。
            AttachmentSource.FILES -> filesLauncher.launch(arrayOf("*/*"))
        }
    }

    return AttachmentPickerState(
        isOpen = sheetOpen,
        toggle = { sheetOpen.value = !sheetOpen.value },
        close = { sheetOpen.value = false },
        pick = { source ->
            sheetOpen.value = false
            launch(source)
        },
    )
}

/**
 * 在 `cacheDir/attachments/` 下建一张拍照占位文件（目录不存在就建）。
 *
 * 目录名与 `res/xml/file_provider_paths.xml` 里暴露的 cache 子目录必须一致：
 * FileProvider 只允许分享配置里列出的路径，放整个 cacheDir 进去等于把所有临时文件都变成可分享 Uri。
 */
private fun createPhotoFile(context: Context): File {
    val dir = File(context.cacheDir, PHOTO_DIR_NAME)
    if (!dir.isDirectory && !dir.mkdirs()) {
        throw IOException(
            formatTemplate(
                context.getString(R.string.android_photo_dir_failed),
                "path" to dir.absolutePath,
            ),
        )
    }
    // 文件名带时间戳：用户能看到「photo-<时间戳>.jpg」这样的名字，同一毫秒内重名时
    // createNewFile 返回 false 也无所谓，相机写入会整份覆盖，不另生成随机名只是为了可读。
    return File(dir, "photo-${System.currentTimeMillis()}.jpg").apply { createNewFile() }
}

/**
 * 把相机写完的临时文件读成 [OutgoingFile]，读完就删。
 *
 * 上传用的是内存里的 `bytes`，临时文件只是在「系统相机写盘」与「本进程读回」之间打一个中转；
 * 留着的话用户每拍一张就在 cache 里多一张原图，直到系统清缓存才消失。
 * 读失败返回 null（调用方按整批放弃处理），空文件同理：相机返回成功却没写内容时，
 * 传一个 0 字节附件上去只会让服务端报错。
 */
internal fun readCapturedPhoto(file: File): OutgoingFile? {
    try {
        val bytes = file.readBytes()
        if (bytes.isEmpty()) {
            return null
        }
        return OutgoingFile(
            id = UUID.randomUUID().toString(),
            name = file.name,
            // TakePicture 写出的就是 JPEG，不看扩展名也不查 MIME：相机 App 给的临时文件没有可靠类型。
            isImage = true,
            mimeType = PHOTO_MIME_TYPE,
            bytes = bytes,
        )
    } catch (error: Exception) {
        return null
    } finally {
        file.delete()
    }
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
    fallbackName: String,
): List<OutgoingFile>? {
    val files = ArrayList<OutgoingFile>(uris.size)
    for (uri in uris) {
        val file = try {
            readOutgoingFile(resolver, uri, fallbackName)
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
private fun readOutgoingFile(
    resolver: ContentResolver,
    uri: Uri,
    fallbackName: String,
): OutgoingFile? {
    val (name, size) = queryNameAndSize(resolver, uri, fallbackName)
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

/** 读 DISPLAY_NAME 与 SIZE；缺列/空值都按缺省处理（名字兜底由调用方传，大小 0 交给调用方当未知）。 */
private fun queryNameAndSize(
    resolver: ContentResolver,
    uri: Uri,
    fallbackName: String,
): Pair<String, Long> {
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
    return (name?.takeIf { it.isNotBlank() } ?: fallbackName) to size
}

/** 拍照临时文件目录名；要与 `res/xml/file_provider_paths.xml` 的 cache-path 保持一致。 */
private const val PHOTO_DIR_NAME = "attachments"

/** 系统相机拍出来的一律按 JPEG 处理（与网页端上传图片的 MIME 判定同一口径）。 */
private const val PHOTO_MIME_TYPE = "image/jpeg"

/** SIZE 只作缓冲初值时的上限；超过它就不必按原尺寸预分配。 */
private const val BYTES_HINT_LIMIT = 8L * 1024L * 1024L
