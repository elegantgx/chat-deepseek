package com.elegantgx.deepseek.data.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 服务端 TTS 的采样率；裸 PCM 固定 24 kHz，播放器不协商。 */
private const val SAMPLE_RATE = 24_000

/**
 * 一次阻塞写最多喂多少字节。
 *
 * `AudioTrack.write` 是阻塞的，一整块 16 KB 写完要几百毫秒；按小片写并在片间留取消点，
 * stop() 最坏只需要等「正在写的那一片」返回（约 85 ms），停止更跟手。
 */
private const val WRITE_SLICE_BYTES = 4 * 1024

/** AudioTrack 内部缓冲区下限；minBufferSize 可能给负的错误码，所以还要和它取 max。 */
private const val MIN_TRACK_BUFFER_BYTES = 4 * 1024

/** 用户可见的失败文案；具体是网络、协议还是轨道错误都不细分，避免把技术细节甩给用户。 */
private const val ERROR_TEXT = "朗读失败，请稍后重试。"

/**
 * 朗读播放器：吃 `ApiClient.synthesizeSpeech` 的裸 PCM 流（24 kHz、单声道、16-bit 小端），边收边写 AudioTrack。
 *
 * 语义照 Web 端 `src/services/speech/readAloud.ts`：同一时间只读一条；同一条再点 = 停止；
 * 换一条 = 停旧读新；发送、停止生成、切会话由调用方调 [stop]。
 *
 * 播放异常一律在这里吞掉（[scope] 是界面层的，漏出去会崩页面），失败只通过 [errors] 发一条文案；
 * 收尾（清状态、取消 Job、释放轨道）在正常读完、异常、[stop]、[release] 四条路径上都必须做完。
 */
class ReadAloudPlayer(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sinkFactory: (sampleRate: Int, channelMask: Int) -> PcmSink = { rate, mask ->
        AudioTrackSink(rate, mask)
    },
) {
    private val _playingMessageId = MutableStateFlow<String?>(null)

    /** 正在朗读的消息 id；null 表示没有在播。 */
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** 用户可见的失败文案（一次性事件）；播放器自己已经收尾。 */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    /**
     * 串行化「停旧 → 起新」的锁。
     *
     * 没有它的话，两次快速 toggle 可能交错成：第二条读到 `current` 还是旧的（还没换掉）、
     * 各自建一条 AudioTrack 并 play()，于是两路声音叠在一起。锁把「取消旧 Job、释放旧轨、
     * 建新轨、挂新 Job」做成一个不可分割的动作；[finish] 也用同一把锁判断自己是不是「当前」这一条。
     */
    private val lock = Any()

    private var current: Playback? = null

    /** release() 之后不再起新播放：页面都销毁了，再建一条轨道就没人负责放掉。 */
    private var closed = false

    /**
     * 同一条再点一次 = 停止；否则停掉旧的、开始新的。
     *
     * [source] 是 suspend lambda，只有在真正开始收集时才调用，所以点「朗读」之前不会发请求。
     */
    fun toggle(messageId: String, source: suspend () -> Flow<ByteArray>) {
        synchronized(lock) {
            // scope 已经取消（页面已销毁）时 launch 不会执行，建出来的轨道就没人释放了。
            if (closed || !scope.isActive) return
            if (current?.messageId == messageId) {
                stopLocked()
                return
            }
            stopLocked()
            // 建新轨必须和「释放旧轨」在同一把锁里：否则快速连点两次时新轨可能已经 play()，
            // 旧轨却还没 release，两路声音会短暂叠加。建轨本身只是分配一块 native 缓冲区，很快。
            val sink = try {
                sinkFactory(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO)
            } catch (_: Throwable) {
                // 建轨失败（厂商实现、音频服务挂了）也不能把异常抛给界面。
                reportError()
                return
            }
            val playback = Playback(messageId, sink)
            current = playback
            _playingMessageId.value = messageId
            playback.job = scope.launch { play(playback, source) }
        }
    }

    /** 停止当前朗读（发送、停止生成、切换会话等场景调用）。没在播时是空操作。 */
    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    /** 页面销毁时调用：取消任务并释放 AudioTrack；之后再调 toggle 不会再生效。 */
    fun release() {
        synchronized(lock) {
            if (closed) return
            closed = true
            stopLocked()
        }
    }

    /**
     * 必须在 [lock] 内调用：取消任务、清状态、释放出口。
     *
     * 先把状态置 null 再释放轨道，界面不会看到「状态还是正在朗读，但轨道已经被放掉」。
     */
    private fun stopLocked() {
        val playback = current ?: return
        current = null
        _playingMessageId.value = null
        playback.job?.cancel()
        releaseSink(playback.sink)
    }

    private suspend fun play(playback: Playback, source: suspend () -> Flow<ByteArray>) {
        try {
            // 收流和写轨都丢到 io：AudioTrack.write 会阻塞，绝不能在界面线程上承受。
            withContext(io) {
                try {
                    // 上一块剩下的半个 PCM16 采样。服务端按网络块下发，块长度可能是奇数；
                    // 不攒起来直接写会让后面所有采样错位一个字节，听起来就是持续的噪音。
                    var carry: Byte? = null
                    source().collect { chunk ->
                        currentCoroutineContext().ensureActive()
                        if (chunk.isEmpty()) return@collect
                        val bytes = if (carry == null) {
                            chunk
                        } else {
                            ByteArray(chunk.size + 1).also {
                                it[0] = carry!!
                                chunk.copyInto(it, destinationOffset = 1)
                            }
                        }
                        // 凑成完整采样（2 字节）再写；最后多出来的那一个字节留到下一块。
                        val writable = bytes.size - (bytes.size and 1)
                        carry = if (writable == bytes.size) null else bytes[bytes.size - 1]
                        if (writable == 0) return@collect
                        writeAll(playback.sink, bytes, writable)
                    }
                } finally {
                    // 正常读完、流抛异常、被取消都会到这里；取消也走 finally，所以四条收尾路径一致。
                    finish(playback)
                }
            }
        } catch (e: CancellationException) {
            // stop()/release()/换条 取消的，不是错误，不上报。
            throw e
        } catch (_: Throwable) {
            // 流或轨道炸了：先在这里报错；finally 已经把状态和轨道收干净。
            reportError()
        }
    }

    /**
     * 按小片阻塞写。切片之间检查取消，stop() 只需要等当前这一片，不用等整块流写完。
     *
     * 负数是 AudioTrack 错误码；如果正是 stop()/release() 放掉轨道导致的，任务已经被取消，
     * ensureActive 会转成取消收尾，不会给用户弹错误。
     */
    private suspend fun writeAll(sink: PcmSink, bytes: ByteArray, size: Int) {
        var offset = 0
        while (offset < size) {
            currentCoroutineContext().ensureActive()
            val slice = minOf(WRITE_SLICE_BYTES, size - offset)
            val written = sink.write(bytes, offset, slice)
            if (written <= 0) {
                currentCoroutineContext().ensureActive()
                error("AudioTrack 写入失败：$written")
            }
            offset += written
        }
    }

    private fun finish(playback: Playback) {
        synchronized(lock) {
            if (current === playback) {
                current = null
                _playingMessageId.value = null
            }
        }
        // 正常读完、异常，以及停止路径都会释放；stopLocked 可能已经先放过一次，
        // 所以出口的 release 必须幂等（见 [PcmSink] 与 [AudioTrackSink]）。
        releaseSink(playback.sink)
    }

    /** 错误是带下发的一次性事件：不阻塞收尾、不重放；界面用 Snackbar 收。 */
    private fun reportError() {
        _errors.tryEmit(ERROR_TEXT)
    }

    /** 释放出口绝不能再把异常抛回界面层（onDispose 里调用），也不能挡住状态收尾。 */
    private fun releaseSink(sink: PcmSink) {
        try {
            sink.release()
        } catch (_: Throwable) {
            // 轨道已经坏了，没有补救动作；吞掉保证 stop()/release() 永远不会崩页面。
        }
    }

    private class Playback(val messageId: String, val sink: PcmSink) {
        var job: Job? = null
    }
}

/**
 * 播放出口。真机上是 [AudioTrackSink]；单测里换成 fake，JVM 上的 android.media 只是 stub。
 *
 * `fun interface` 只允许一个抽象方法，所以 [release] 带默认空实现——SAM 转换只为 [write] 保留；
 * 真出口与 fake 都会覆盖它。
 */
fun interface PcmSink {
    /** 返回实际写入字节数；负数是 AudioTrack 的错误码。 */
    fun write(buffer: ByteArray, offset: Int, size: Int): Int

    /** 释放底层轨道。实现必须幂等：停止与任务收尾可能各调一次。 */
    fun release() {}
}

/**
 * AudioTrack 出口：媒体音量、语音内容类型、24 kHz 单声道 16-bit、流式模式。
 *
 * 流式播放是「先 play() 再写」：构造完立刻 play，第一块数据写进去就出声，起播延迟就是建轨时间。
 */
class AudioTrackSink(
    sampleRate: Int,
    channelMask: Int,
) : PcmSink {
    /**
     * write()（io 线程）与 release()（界面线程）共用这把锁。
     *
     * 不能在 native 还阻塞在 write 的时候销毁轨道，那会直接 native crash，try/catch 兜不住；
     * 代价是停止时要等正在写的那一片返回（切片后最坏约 85 ms）。
     */
    private val writeLock = Any()

    private var audioTrack: AudioTrack? = null
    private var released = false

    init {
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        // minBufferSize 出错时是负数；两种情况都靠 4096 兜底，再乘 2 留出网络抖动余量。
        val bufferBytes = maxOf(minBuffer * 2, MIN_TRACK_BUFFER_BYTES)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufferBytes)
            .build()
        audioTrack = track
        // MODE_STREAM 下先 play()，之后写入的数据才能被送出；等到第一块写完再 play 会多一段延迟。
        track.play()
    }

    override fun write(buffer: ByteArray, offset: Int, size: Int): Int = synchronized(writeLock) {
        val track = audioTrack
        // 显式 WRITE_BLOCKING：缓冲区满时在调用线程上等待；调用方（io）已经把这个等待挪出主线程。
        if (track == null) {
            -1
        } else {
            track.write(buffer, offset, size, AudioTrack.WRITE_BLOCKING)
        }
    }

    override fun release() {
        synchronized(writeLock) {
            // 幂等：stop()/release() 和任务收尾都可能各调一次，重复调用不能崩。
            if (released) return
            released = true
            val track = audioTrack ?: return
            audioTrack = null
            try {
                track.stop()
            } catch (_: Exception) {
                // 已经停了/未初始化时 stop() 会抛 IllegalStateException；厂商实现别的异常也一并吞掉，
                // 因为下一步要做的释放比「为什么停不下来」重要，而且这里没有补救动作。
            }
            try {
                track.release()
            } catch (_: Exception) {
                // 部分厂商实现会对重复 release 抛异常；页面销毁不能因此崩。
            }
        }
    }
}
