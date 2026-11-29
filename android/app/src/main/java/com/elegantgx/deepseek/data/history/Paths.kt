package com.elegantgx.deepseek.data.history

import java.text.Normalizer

/**
 * ZIP 条目名规则，对应 `src/services/chat/history/paths.ts`。
 *
 * 条目顺序固定：manifest → user（可能缺失）→ 全部会话 JSON → index → 全部图片。
 * 所有比较都按 NFC（读写两端一致），否则 macOS 生成的归档会「自己写的自己认不出」。
 */

const val MANIFEST_PATH = "manifest.json"

const val USER_PATH = "user.json"

const val INDEX_PATH = "chat_session_index.json"

fun sessionPath(sessionId: String): String = "chat_sessions/$sessionId.json"

/** 会话自己的图片目录，带结尾斜杠。 */
fun sessionFilesDir(sessionId: String): String = "chat_sessions/${sessionId}_files/"

private val SESSION_PATH = Regex("^chat_sessions/([^/]+)\\.json$")

/** 会话 JSON 条目对应的会话 ID；其他条目返回 null。 */
fun parseSessionPath(path: String): String? = SESSION_PATH.find(path)?.groupValues?.get(1)

private val FILE_OWNER = Regex("^chat_sessions/([^/]+)_files/")

/** 图片条目所属的会话 ID（`importArchive.ts` 的 `fileOwner`）。 */
fun sessionOwnerOfFile(path: String): String? = FILE_OWNER.find(path)?.groupValues?.get(1)

/** 安全路径片段：路径分隔符映射为 `_`，空值、`.` 与 `..` 映射为 `unnamed`。 */
private fun safeName(name: String): String {
    val result = name.replace('/', '_').replace('\\', '_')
    return if (result.isEmpty() || result == "." || result == "..") "unnamed" else result
}

fun imagePath(sessionId: String, fileId: String, fileName: String): String =
    "${sessionFilesDir(sessionId)}${safeName(fileId)}_${safeName(fileName)}".nfc()

fun String.nfc(): String = Normalizer.normalize(this, Normalizer.Form.NFC)
