package com.elegantgx.deepseek.data.history

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32

/**
 * 归档写出，对应 `src/services/chat/history/zipWriter.ts`。
 *
 * 只写 STORE（不压缩）：会话 JSON 压不压都差不多，图片本身已经压过；而 STORE 让每个条目的
 * 长度与 CRC 能在写本地头时就算出来，不需要 data descriptor。
 *
 * 成品必须能再次被 [ZipReader] 读入——两边的路径规则、大小上限、同名检查因此共用一个标准：
 * 这里多写一个可疑名字，下次导入就会自己判自己损坏。
 */
class ZipWriter(private val out: OutputStream) {

    private val names = HashSet<String>()
    private val central = ByteArrayOutputStream()
    private var count = 0
    private var offset = 0L
    private var dataSize = 0L
    private var directorySize = 0L
    private var finished = false

    fun write(name: String, bytes: ByteArray) {
        check(!finished) { "归档已经结束" }
        val encoded = encodeName(name)
        if (!names.add(encoded.first)) {
            throw IllegalArgumentException("重复的归档条目：$name")
        }
        if (count >= ZIP64_COUNT) {
            throw ArchiveLimitException()
        }
        if (bytes.size.toLong() >= ZIP64_SIZE) {
            throw ArchiveLimitException()
        }
        val crc = CRC32().apply { update(bytes) }.value
        val localOffset = offset

        val header = ByteArrayOutputStream(30 + encoded.second.size)
        header.writeInt(LOCAL_SIG)
        header.writeShort(VERSION)
        header.writeShort(FLAG_UTF8)
        header.writeShort(METHOD_STORE)
        header.writeShort(0) // 时间：与 Web 一致固定 1980-01-01
        header.writeShort(DOS_DATE_1980)
        header.writeInt(crc)
        header.writeInt(bytes.size)
        header.writeInt(bytes.size)
        header.writeShort(encoded.second.size)
        header.writeShort(0)
        header.write(encoded.second)
        out.write(header.toByteArray())
        out.write(bytes)
        offset += 30L + encoded.second.size + bytes.size

        central.writeInt(CENTRAL_SIG)
        central.writeShort(VERSION)
        central.writeShort(VERSION)
        central.writeShort(FLAG_UTF8)
        central.writeShort(METHOD_STORE)
        central.writeShort(0)
        central.writeShort(DOS_DATE_1980)
        central.writeInt(crc)
        central.writeInt(bytes.size)
        central.writeInt(bytes.size)
        central.writeShort(encoded.second.size)
        central.writeShort(0) // extra
        central.writeShort(0) // comment
        central.writeShort(0) // disk
        central.writeShort(0) // internal
        central.writeInt(0) // external
        central.writeInt(localOffset.toInt())
        central.write(encoded.second)

        count += 1
        dataSize += 30L + encoded.second.size + bytes.size
        directorySize += 46L + encoded.second.size
        if (dataSize >= ZIP64_SIZE || directorySize >= ZIP64_SIZE) {
            throw ArchiveLimitException()
        }
    }

    /** 写完中央目录与 EOCD；此后还能继续 [write] 会被拒绝。 */
    fun finish() {
        check(!finished) { "归档已经结束" }
        finished = true
        val directory = central.toByteArray()
        out.write(directory)
        val eocd = ByteArrayOutputStream(22)
        eocd.writeInt(EOCD_SIG)
        eocd.writeShort(0)
        eocd.writeShort(0)
        eocd.writeShort(count)
        eocd.writeShort(count)
        eocd.writeInt(directory.size)
        eocd.writeInt(offset.toInt())
        eocd.writeShort(0)
        out.write(eocd.toByteArray())
        out.flush()
    }

    /** 与读取端相同的路径规则；返回 NFC 后的名字与 UTF-8 字节。 */
    private fun encodeName(name: String): Pair<String, ByteArray> {
        val normalized = name.nfc()
        if (
            normalized.isEmpty() ||
            normalized.contains('\\') ||
            normalized.contains('\u0000') ||
            DRIVE.containsMatchIn(normalized) ||
            (if (normalized.endsWith('/')) normalized.dropLast(1) else normalized)
                .split('/')
                .any { it.isEmpty() || it == "." || it == ".." }
        ) {
            throw IllegalArgumentException("不合法的归档条目名：$name")
        }
        val bytes = normalized.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > 0xffff) {
            throw ArchiveLimitException()
        }
        // 拒绝孤立代理项：编码时被替换成 U+FFFD 会让附件关联的路径悄悄改变。
        val decoded = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("归档条目名含有孤立代理项：$name")
        }
        if (decoded != normalized) {
            throw IllegalArgumentException("归档条目名无法无损编码：$name")
        }
        return normalized to bytes
    }

    private fun ByteArrayOutputStream.writeShort(value: Int) {
        write(value and 0xff)
        write((value shr 8) and 0xff)
    }

    private fun ByteArrayOutputStream.writeInt(value: Long) {
        write((value and 0xff).toInt())
        write(((value shr 8) and 0xff).toInt())
        write(((value shr 16) and 0xff).toInt())
        write(((value shr 24) and 0xff).toInt())
    }

    private fun ByteArrayOutputStream.writeInt(value: Int) = writeInt(value.toLong() and 0xffffffffL)

    private companion object {
        const val LOCAL_SIG = 0x04034b50L
        const val CENTRAL_SIG = 0x02014b50L
        const val EOCD_SIG = 0x06054b50L

        const val VERSION = 20
        const val FLAG_UTF8 = 0x800
        const val METHOD_STORE = 0
        const val DOS_DATE_1980 = 0x21

        const val ZIP64_SIZE = 0xffffffffL
        const val ZIP64_COUNT = 0xffff

        val DRIVE = Regex("^[A-Za-z]:")
    }
}
