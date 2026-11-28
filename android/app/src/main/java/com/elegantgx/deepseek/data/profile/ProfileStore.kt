package com.elegantgx.deepseek.data.profile

import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * `accounts.json` 的读写。
 *
 * 刻意不做内存缓存：文件只有几 KB，每次都读盘，换来的是一条简单保证——**谁读到的都是最新的**。
 * 账号/档案的改动频率是「用户手动操作级」，不值得为它引一层缓存与失效逻辑。
 *
 * 写盘必须原子（临时文件 + fsync + rename）：这个文件在 App 被杀、断电时都可能正在写，
 * 半截的 JSON 会让用户丢掉所有账号。
 */
class ProfileStore(
    private val file: File,
    private val json: Json = DEFAULT_JSON,
) {

    /**
     * 读档案本。文件不存在 → 空档案本；文件损坏 → **先改名留证**再从空档案本重建。
     *
     * 不静默覆盖损坏文件：一次偶发崩溃就被抹掉全部账号，比读不出来更糟。
     */
    @Synchronized
    fun load(): ProfileBook {
        if (!file.exists()) {
            return ProfileBook()
        }
        val text = runCatching { file.readText() }.getOrNull() ?: return ProfileBook()
        return runCatching { json.decodeFromString(ProfileBook.serializer(), text) }.getOrElse {
            runCatching {
                file.renameTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"))
            }
            ProfileBook()
        }
    }

    /** 全量写回。调用方负责先 [load] 再改，或者直接用 [update]。 */
    @Synchronized
    fun save(book: ProfileBook) {
        val dir = file.parentFile ?: error("${file.name} 没有父目录")
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(json.encodeToString(ProfileBook.serializer(), book).toByteArray(Charsets.UTF_8))
            out.flush()
            // 不 sync 的话，rename 之后掉电可能留下「文件名对、内容是空」的档案本。
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            // 某些文件系统上目标已存在时 rename 会失败；先删再改名，仍是同目录内的原子替换。
            file.delete()
            check(tmp.renameTo(file)) { "写 ${file.name} 失败" }
        }
    }

    /** 读—改—写。整段持锁，避免两个账号先后写入时丢掉对方。 */
    @Synchronized
    fun update(block: (ProfileBook) -> ProfileBook): ProfileBook {
        val next = block(load())
        save(next)
        return next
    }

    companion object {
        const val FILE_NAME = "accounts.json"

        /** 未知字段一律忽略：以后加字段，旧版本 App 读到新文件也不至于把账号全清空。 */
        val DEFAULT_JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
