package com.elegantgx.deepseek.data.files

import java.io.File
import java.io.FileOutputStream

/**
 * 待发送的附件：元数据 + 原件字节。
 *
 * 网页端把原件存进 IndexedDB，发送时按附件 id 取回补传；Android 这里是同样的分工，
 * 只是存储换成应用私有目录里的一个文件（见 [DirLocalFiles]）。
 * [id] 由界面生成（通常是 UUID），上传时作为服务端附件 id 一起提交——服务端用它保存原件，
 * 消息里的附件 id 与服务端文件 id 因此保持一致。
 */
class OutgoingFile(
    val id: String,
    val name: String,
    val isImage: Boolean,
    val mimeType: String,
    val bytes: ByteArray,
) {
    val size: Long get() = bytes.size.toLong()
}

/** 待补传的原件：发送前落一份，之后即使进程重启也能重新上传。 */
interface LocalFiles {

    suspend fun save(id: String, bytes: ByteArray)

    suspend fun load(id: String): ByteArray?

    suspend fun delete(id: String)

    /**
     * 清空全部原件：历史被整库替换（导入/清空）后，旧会话一件都不剩，这些字节再没有归属。
     * 失败当尽力而为，不该挡住替换本身。
     */
    suspend fun clear()
}

/**
 * 把原件放在 `files/attachments/<id>`。
 *
 * 用临时文件 + rename 落盘：上传与读取可能并发，半个文件比找不到更糟。
 * id 只允许 `[A-Za-z0-9_.-]`，避免调用方传进来的字符串变成 `../` 穿越。
 */
class DirLocalFiles(private val dir: File) : LocalFiles {

    override suspend fun save(id: String, bytes: ByteArray) {
        val target = fileOf(id)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(temp).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            throw java.io.IOException("附件落盘失败：${target.name}")
        }
    }

    override suspend fun load(id: String): ByteArray? {
        val file = fileOf(id)
        return if (file.isFile) file.readBytes() else null
    }

    override suspend fun delete(id: String) {
        fileOf(id).delete()
    }

    /** 只删目录里的普通文件；目录本身留着，下一次 [save] 还要用。 */
    override suspend fun clear() {
        dir.listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    private fun fileOf(id: String): File {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }) {
            "附件 id 只能包含字母数字与 _-.：$id"
        }
        return File(dir, id)
    }
}

/** 一次上传请求；字段与服务端 `POST /api/v1/files` 的 multipart 一一对应。 */
class UploadRequest(
    val id: String,
    val name: String,
    val isImage: Boolean,
    val mimeType: String,
    /** 图片不用传；PDF/Word/PPT 要版面解析，其余按 user_data 上传。 */
    val purpose: String?,
    val bytes: ByteArray,
)

/** 上传一个附件并返回服务端文件 id；失败抛 `ApiException`。 */
fun interface FileUploader {
    suspend fun upload(request: UploadRequest): String
}

/** 需要服务端做版面解析的扩展名；与 `attachments.ts` 的 `LAYOUT_RECOGNITION_EXTS` 一致。 */
private val LAYOUT_EXTS = setOf("pdf", "doc", "docx", "ppt", "pptx")

/**
 * 上传时的 purpose：图片不传（服务端按 MIME 判断），PDF/Word/PPT 走版面解析，
 * 其余（纯文本、代码、表格、电子书）按 user_data 上传。
 * 传错 purpose 上游会拒，所以这里与网页端保持同一张表。
 */
fun uploadPurpose(name: String, isImage: Boolean): String? {
    if (isImage) {
        return null
    }
    val dot = name.lastIndexOf('.')
    val ext = if (dot > 0) name.substring(dot + 1).lowercase() else ""
    return if (ext in LAYOUT_EXTS) "rich_layout_recognition" else "user_data"
}
