package com.elegantgx.deepseek.data.history

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * 归档的随机读入口，替换网页端的 `File.slice`。
 *
 * 为什么不用 `ZipInputStream`：它顺序解压，不校验中央目录、data descriptor、CRC 与路径规则，
 * 也不拒绝 ZIP64/加密/分卷——而这些正是 `zipReader.ts` 用来挡住畸形归档的检查。
 * 导入必须和 Web 一样能说清楚「这个文件哪里不对」，所以自己按偏移读。
 */
interface ZipSource {

    val size: Long

    /** 读 [length] 字节；读不满说明文件被截断，抛 [ArchiveException]。 */
    fun read(offset: Long, length: Int): ByteArray
}

/** 测试与内存归档用；正式导入用 [FileZipSource]。 */
class ByteArrayZipSource(private val bytes: ByteArray) : ZipSource {

    override val size: Long get() = bytes.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset + length > bytes.size) {
            throw ArchiveException()
        }
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

/** 真机上的归档：用户在 SAF 里选中的文件先拷进应用目录，再按偏移读。 */
class FileZipSource(private val file: File) : ZipSource, Closeable {

    private var handle: RandomAccessFile? = null

    private fun handle(): RandomAccessFile =
        handle ?: RandomAccessFile(file, "r").also { handle = it }

    override val size: Long get() = file.length()

    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset + length > size) {
            throw ArchiveException()
        }
        if (length == 0) {
            return ByteArray(0)
        }
        val bytes = ByteArray(length)
        val stream = handle()
        stream.seek(offset)
        stream.readFully(bytes)
        return bytes
    }

    override fun close() {
        handle?.close()
        handle = null
    }
}
