package com.elegantgx.deepseek.data.history

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.sequences.SequenceScope

/**
 * 归档读取，逐条对照 `src/services/chat/history/zipReader.ts`。
 *
 * 支持单卷 ZIP32 的 STORE / DEFLATE；ZIP64、加密、分卷与非 UTF-8 的非 ASCII 文件名一律拒绝。
 * 每个条目都校验「中央目录 ↔ 本地头 ↔ data descriptor」三处一致，正文边读边算 CRC，
 * 读完再核对大小——只信任中央目录会让截断的归档被当成完整的导入进去。
 */
class ZipReader(private val source: ZipSource) {

    private var cached: List<ZipEntry>? = null
    private var directoryOffset = 0L

    /** 本地文件头签名 `PK\x03\x04`，用于在解析前区分 ZIP 与其他文件。 */
    fun isZipFile(): Boolean =
        source.size >= 4 && u32(source.read(0, 4), 0) == LOCAL_SIG

    /** 按物理顺序返回可读条目（目录已校验并跳过）。 */
    fun entries(): List<ZipEntry> = cached ?: readDirectory().also { cached = it }

    /**
     * 逐块读出条目正文；读完校验 CRC 与大小，不符抛 [ArchiveException]。
     * 调用方不需要的条目也必须走一遍（[skip]），否则尾部损坏不会被发现。
     */
    fun stream(entry: ZipEntry): Sequence<ByteArray> = sequence {
        val start = readEntryOffset(entry)
        val crc = CRC32()
        val written = longArrayOf(0)
        if (entry.method == METHOD_STORE) {
            var offset = 0L
            while (offset < entry.compressedSize) {
                val length = minOf(READ_CHUNK_BYTES.toLong(), entry.compressedSize - offset).toInt()
                emit(source.read(start + offset, length), crc, written, entry.size)
                offset += length
            }
        } else if (entry.compressedSize > 0 || entry.size > 0) {
            val inflater = Inflater(true)
            val buffer = ByteArray(INFLATE_CHUNK_BYTES)
            try {
                var offset = 0L
                while (offset < entry.compressedSize) {
                    val length = minOf(READ_CHUNK_BYTES.toLong(), entry.compressedSize - offset).toInt()
                    inflater.setInput(source.read(start + offset, length))
                    offset += length
                    while (true) {
                        val count = inflate(inflater, buffer)
                        if (count == 0) {
                            break
                        }
                        emit(buffer.copyOf(count), crc, written, entry.size)
                    }
                    if (inflater.finished()) {
                        break
                    }
                }
                if (!inflater.finished()) {
                    // 数据流不完整：再喂一次空输入，仍然结束不了就是坏档。
                    inflater.setInput(EMPTY)
                    val count = inflate(inflater, buffer)
                    if (count > 0) {
                        emit(buffer.copyOf(count), crc, written, entry.size)
                    }
                    if (!inflater.finished()) {
                        throw ArchiveException()
                    }
                }
            } finally {
                inflater.end()
            }
        }
        if (written[0] != entry.size || crc.value != entry.crc) {
            throw ArchiveException()
        }
        // 读完正文再检查描述符，避免提前跳到条目末尾。
        checkDataDescriptor(entry, start + entry.compressedSize)
    }

    fun readBytes(entry: ZipEntry): ByteArray {
        val output = ByteArrayOutputStream(minOf(entry.size, 1L shl 20).toInt())
        for (chunk in stream(entry)) {
            output.write(chunk)
        }
        return output.toByteArray()
    }

    /** 不需要的条目也要读完，以校验大小与 CRC。 */
    fun skip(entry: ZipEntry) {
        for (chunk in stream(entry)) {
            // 丢弃数据。
        }
    }

    private suspend fun SequenceScope<ByteArray>.emit(
        chunk: ByteArray,
        crc: CRC32,
        written: LongArray,
        limit: Long,
    ) {
        written[0] += chunk.size
        if (written[0] > limit) {
            throw ArchiveException()
        }
        crc.update(chunk, 0, chunk.size)
        if (chunk.isNotEmpty()) {
            yield(chunk)
        }
    }

    private fun inflate(inflater: Inflater, buffer: ByteArray): Int = try {
        inflater.inflate(buffer)
    } catch (_: DataFormatException) {
        throw ArchiveException()
    }

    private fun readDirectory(): List<ZipEntry> {
        if (source.size < 22) {
            invalid()
        }
        val tailStart = (source.size - 22 - 0xffff).coerceAtLeast(0)
        val tail = source.read(tailStart, (source.size - tailStart).toInt())
        var end = tail.size - 22
        while (end >= 0 && (u32(tail, end) != EOCD_SIG || end + 22 + u16(tail, end + 20) != tail.size)) {
            end--
        }
        if (end < 0) {
            invalid()
        }
        val count = u16(tail, end + 10)
        val size = u32(tail, end + 12)
        val offset = u32(tail, end + 16)
        if (
            u16(tail, end + 4) != 0 ||
            u16(tail, end + 6) != 0 ||
            u16(tail, end + 8) != count ||
            count == 0xffff ||
            size == 0xffffffffL ||
            offset == 0xffffffffL ||
            offset + size != tailStart + end
        ) {
            invalid()
        }
        directoryOffset = offset
        val entries = ArrayList<ZipEntry>()
        val paths = HashSet<String>()
        var cursor = 0L
        for (index in 0 until count) {
            if (cursor + 46 > size) {
                invalid()
            }
            val view = source.read(offset + cursor, 46)
            if (u32(view, 0) != CENTRAL_SIG) {
                invalid()
            }
            val flags = u16(view, 8)
            val method = u16(view, 10)
            val crc = u32(view, 16)
            val compressedSize = u32(view, 20)
            val entrySize = u32(view, 24)
            val nameLength = u16(view, 28)
            val extraLength = u16(view, 30)
            val commentLength = u16(view, 32)
            val next = cursor + 46 + nameLength + extraLength + commentLength
            val entryOffset = u32(view, 42)
            // 只允许 deflate 选项、data descriptor 与 UTF-8 标志。
            if (
                flags and 0x80e.inv() != 0 ||
                (method != METHOD_STORE && method != METHOD_DEFLATE) ||
                compressedSize == 0xffffffffL ||
                entrySize == 0xffffffffL ||
                (method == METHOD_STORE && compressedSize != entrySize) ||
                entryOffset >= offset ||
                u16(view, 34) != 0 ||
                ((u32(view, 38) shr 16) and 0xf000) == 0xa000L ||
                next > size
            ) {
                invalid()
            }
            val name = source.read(offset + cursor + 46, nameLength)
            val path = decodePath(name, flags)
            // 目录和同名文件也不能互相覆盖。
            val identity = if (path.endsWith('/')) path.dropLast(1) else path
            if (identity in paths || (path.endsWith('/') && entrySize != 0L)) {
                invalid()
            }
            paths += identity
            checkExtra(source.read(offset + cursor + 46 + nameLength, extraLength))
            entries += ZipEntry(
                path = path,
                size = entrySize,
                offset = entryOffset,
                name = name,
                flags = flags,
                method = method,
                crc = crc,
                compressedSize = compressedSize,
            )
            cursor = next
        }
        if (cursor != size) {
            invalid()
        }
        val ordered = entries.sortedBy { it.offset }
        // 每个条目的正文不能越过下一个条目的起点（或中央目录），否则偏移就是伪造的。
        return ordered.mapIndexed { index, entry ->
            val boundary = ordered.getOrNull(index + 1)?.offset ?: offset
            val withBoundary = entry.copy(boundary = boundary)
            if (withBoundary.path.endsWith('/')) {
                val start = readEntryOffset(withBoundary)
                checkDataDescriptor(withBoundary, start + withBoundary.compressedSize)
                null
            } else {
                withBoundary
            }
        }.filterNotNull()
    }

    private fun readEntryOffset(entry: ZipEntry): Long {
        if (entry.offset + 30 > entry.boundary) {
            invalid()
        }
        val view = source.read(entry.offset, 30)
        val nameLength = u16(view, 26)
        val extraLength = u16(view, 28)
        val start = entry.offset + 30 + nameLength + extraLength
        val end = start + entry.compressedSize
        if (
            u32(view, 0) != LOCAL_SIG ||
            u16(view, 6) != entry.flags ||
            u16(view, 8) != entry.method ||
            nameLength != entry.name.size ||
            end > entry.boundary ||
            (entry.flags and 0x8 != 0 && end + 12 > entry.boundary)
        ) {
            invalid()
        }
        for ((position, expected) in listOf(14 to entry.crc, 18 to entry.compressedSize, 22 to entry.size)) {
            val actual = u32(view, position)
            if (actual != expected && (entry.flags and 0x8 == 0 || actual != 0L)) {
                invalid()
            }
        }
        val metadata = source.read(entry.offset + 30, nameLength + extraLength)
        for (index in 0 until nameLength) {
            if (metadata[index] != entry.name[index]) {
                invalid()
            }
        }
        checkExtra(metadata.copyOfRange(nameLength, nameLength + extraLength))
        return start
    }

    private fun checkDataDescriptor(entry: ZipEntry, end: Long) {
        if (entry.flags and 0x8 == 0) {
            return
        }
        if (end + 12 > entry.boundary) {
            invalid()
        }
        val descriptor = source.read(end, minOf(16L, entry.boundary - end).toInt())
        val shift = if (u32(descriptor, 0) == DESCRIPTOR_SIG) 4 else 0
        if (
            shift + 12 > descriptor.size ||
            u32(descriptor, shift) != entry.crc ||
            u32(descriptor, shift + 4) != entry.compressedSize ||
            u32(descriptor, shift + 8) != entry.size
        ) {
            invalid()
        }
    }

    /** ZIP64、分卷与加密文件不属于导出格式，一律拒绝。 */
    private fun checkExtra(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            if (offset + 4 > bytes.size || u16(bytes, offset) == 1) {
                invalid()
            }
            offset += 4 + u16(bytes, offset + 2)
            if (offset > bytes.size) {
                invalid()
            }
        }
    }

    private fun decodePath(bytes: ByteArray, flags: Int): String {
        // 非 UTF-8 编码的 ZIP 文件名仅接受 ASCII，确保附件路径解码准确。
        if (flags and 0x800 == 0 && bytes.any { (it.toInt() and 0xff) > 0x7f }) {
            invalid()
        }
        val decoded = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            invalid()
        }
        val path = decoded.nfc()
        if (path.isEmpty() || path.contains('\\') || path.contains('\u0000') || DRIVE.matchesAt(path, 0)) {
            invalid()
        }
        val trimmed = if (path.endsWith('/')) path.dropLast(1) else path
        if (trimmed.split('/').any { it.isEmpty() || it == "." || it == ".." }) {
            invalid()
        }
        return path
    }

    private fun invalid(): Nothing = throw ArchiveException()

    private fun u16(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)

    private fun u32(bytes: ByteArray, at: Int): Long =
        (bytes[at].toLong() and 0xff) or
            ((bytes[at + 1].toLong() and 0xff) shl 8) or
            ((bytes[at + 2].toLong() and 0xff) shl 16) or
            ((bytes[at + 3].toLong() and 0xff) shl 24)

    private companion object {
        const val LOCAL_SIG: Long = 0x04034b50
        const val CENTRAL_SIG: Long = 0x02014b50
        const val EOCD_SIG: Long = 0x06054b50
        const val DESCRIPTOR_SIG: Long = 0x08074b50

        const val METHOD_STORE = 0
        const val METHOD_DEFLATE = 8

        const val READ_CHUNK_BYTES = 256 * 1024
        const val INFLATE_CHUNK_BYTES = 8 * 1024

        val EMPTY = ByteArray(0)
        val DRIVE = Regex("^[A-Za-z]:")
    }
}

/**
 * 一个归档条目。[boundary] 是下一条目的起点（或中央目录起点），用来识别伪造的偏移/长度；
 * [name] 保留原始字节，本地头里的名字必须与中央目录逐字节一致。
 */
data class ZipEntry(
    val path: String,
    val size: Long,
    val offset: Long,
    internal val name: ByteArray,
    internal val flags: Int,
    internal val method: Int,
    internal val crc: Long,
    internal val compressedSize: Long,
    internal val boundary: Long = Long.MAX_VALUE,
) {
    override fun equals(other: Any?): Boolean = other is ZipEntry &&
        other.path == path && other.size == size && other.offset == offset

    override fun hashCode(): Int = path.hashCode() * 31 + offset.hashCode()
}
