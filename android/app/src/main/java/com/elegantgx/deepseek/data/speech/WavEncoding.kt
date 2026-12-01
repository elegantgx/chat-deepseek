package com.elegantgx.deepseek.data.speech

/** ASR 采样率：与 Web 端 `src/services/speech/recorder.ts` 一致（16 kHz 单声道 16-bit）。 */
const val VOICE_SAMPLE_RATE = 16_000

/** 服务端 ASR 的单次上限（120 秒 / 8 MiB）；到点由 [VoiceRecorder] 自动收尾。 */
const val VOICE_MAX_SECONDS = 120

/**
 * 把裸 PCM（16-bit 小端、单声道）封成 WAV。
 *
 * 服务端 ASR 收的是 WAV/Ogg **文件**而不是裸流，所以上传前必须补 44 字节头。
 * 空录音（或不足一个采样）返回 null：没有声音可识别，传一个 0 字节文件只会让服务端报错。
 *
 * 纯函数放在这里而不是录音器里，是因为 JVM 单测能直接验证 RIFF 头字段——
 * 录音设备在 JVM 上不可用，封装错误（字节序、块长、采样率）却只能靠这层兜住。
 */
fun pcm16WavOrNull(pcm: ByteArray, sampleRate: Int = VOICE_SAMPLE_RATE): ByteArray? {
    // 只取完整采样：多出来的半个字节会让后面所有采样错位，听起来是持续噪音。
    val usable = pcm.size - (pcm.size and 1)
    if (usable <= 0) {
        return null
    }
    val out = ByteArray(WAV_HEADER_BYTES + usable)
    writeAscii(out, 0, "RIFF")
    writeInt(out, 4, 36 + usable) // 文件长度 - 8
    writeAscii(out, 8, "WAVE")
    writeAscii(out, 12, "fmt ")
    writeInt(out, 16, 16) // fmt 块长度
    writeShort(out, 20, 1) // PCM
    writeShort(out, 22, 1) // 单声道
    writeInt(out, 24, sampleRate)
    writeInt(out, 28, sampleRate * 2) // byteRate = rate * channels * bytes/sample
    writeShort(out, 32, 2) // blockAlign
    writeShort(out, 34, 16) // bitsPerSample
    writeAscii(out, 36, "data")
    writeInt(out, 40, usable)
    pcm.copyInto(out, WAV_HEADER_BYTES, 0, usable)
    return out
}

/** 一段 PCM 的时长（秒），只用于判断「录到的声音够不够长」。 */
fun pcmDurationSeconds(pcm: ByteArray, sampleRate: Int = VOICE_SAMPLE_RATE): Double =
    pcm.size.toDouble() / (sampleRate * 2)

private const val WAV_HEADER_BYTES = 44

private fun writeAscii(target: ByteArray, offset: Int, text: String) {
    for (i in text.indices) {
        target[offset + i] = text[i].code.toByte()
    }
}

private fun writeInt(target: ByteArray, offset: Int, value: Int) {
    target[offset] = (value and 0xFF).toByte()
    target[offset + 1] = ((value shr 8) and 0xFF).toByte()
    target[offset + 2] = ((value shr 16) and 0xFF).toByte()
    target[offset + 3] = ((value shr 24) and 0xFF).toByte()
}

private fun writeShort(target: ByteArray, offset: Int, value: Int) {
    target[offset] = (value and 0xFF).toByte()
    target[offset + 1] = ((value shr 8) and 0xFF).toByte()
}
