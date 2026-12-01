package com.elegantgx.deepseek.data.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * WAV 封装是「录音 → ASR」之间唯一需要自己写的字节层：录音设备在 JVM 上不可用，
 * 头字段写错（字节序、块长、采样率）只会在真机上传后被服务端拒，所以这里逐字段钉住。
 */
class WavEncodingTest {

    @Test
    fun `WAV 头字段与采样数一致`() {
        // 100ms 的 16-bit 单声道 PCM（16000 × 2 × 0.1 = 3200 字节）。
        val pcm = ByteArray(3_200) { (it and 0xFF).toByte() }

        val wav = pcm16WavOrNull(pcm)!!

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals(36 + pcm.size, leInt(wav, 4))
        assertEquals("WAVE", ascii(wav, 8, 4))
        assertEquals("fmt ", ascii(wav, 12, 4))
        assertEquals("fmt 块长度", 16, leInt(wav, 16))
        assertEquals("PCM 格式", 1, leShort(wav, 20))
        assertEquals("单声道", 1, leShort(wav, 22))
        assertEquals("采样率", 16_000, leInt(wav, 24))
        assertEquals("byteRate", 32_000, leInt(wav, 28))
        assertEquals("blockAlign", 2, leShort(wav, 32))
        assertEquals("bitsPerSample", 16, leShort(wav, 34))
        assertEquals("data", ascii(wav, 36, 4))
        assertEquals(pcm.size, leInt(wav, 40))
        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
    }

    @Test
    fun `空录音或半个采样返回 null，奇数长度只取完整采样`() {
        assertNull(pcm16WavOrNull(ByteArray(0)))
        assertNull(pcm16WavOrNull(ByteArray(1)))

        val wav = pcm16WavOrNull(ByteArray(5))!!
        assertEquals(44 + 4, wav.size)
        assertEquals("多出来的半个字节不能进 data 块", 4, leInt(wav, 40))
    }

    @Test
    fun `时长按每秒 32KB 换算`() {
        assertEquals(1.0, pcmDurationSeconds(ByteArray(32_000)), 0.0001)
        assertEquals(0.0, pcmDurationSeconds(ByteArray(0)), 0.0001)
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String =
        bytes.copyOfRange(offset, offset + length).toString(Charsets.US_ASCII)

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun leShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
}
