package com.elegantgx.deepseek.data.speech

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 服务端 TTS 的采样率；裸 PCM 固定 24 kHz，播放器不协商。 */
private const val SAMPLE_RATE = 24_000

/**
 * 短暂失焦被要求「只降低音量」（DUCK）时用的音量。
 *
 * 0.2 是常见的 duck 档位：还能听清但不盖过导航播报/提示音；恢复时回到 1f。
 */
private const val DUCKED_VOLUME = 0.2f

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
private val ERROR_TEXT = UiText.res(R.string.android_tts_failed)

/**
 * 没拿到音频焦点时的文案。
 *
 * 与 [ERROR_TEXT] 分开：这一种是「现在不能出声」（其它应用正占着音频），重试往往立刻又失败，
 * 用户需要知道原因而不是反复点。
 */
private val FOCUS_ERROR_TEXT = UiText.res(R.string.android_tts_audio_focus)

/**
 * 朗读播放器：吃 `ApiClient.synthesizeSpeech` 的裸 PCM 流（24 kHz、单声道、16-bit 小端），边收边写 AudioTrack。
 *
 * 语义照 Web 端 `src/services/speech/readAloud.ts`：同一时间只读一条；同一条再点 = 停止；
 * 换一条 = 停旧读新；发送、停止生成、切会话由调用方调 [stop]。
 *
 * 音频焦点：起播前经 [audioFocus] 申请，拿不到就不建轨道；永久失焦停止、短暂失焦暂停并在
 * 恢复后继续、DUCK 降音量。停止/读完/异常/页面释放四条收尾路径都把焦点还回去。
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
    /** 音频焦点；真机是 [AndroidAudioFocus]，JVM 单测换成 fake。 */
    private val audioFocus: AudioFocus,
) {
    private val _playingMessageId = MutableStateFlow<String?>(null)

    /** 正在朗读的消息 id；null 表示没有在播。 */
    val playingMessageId: StateFlow<String?> = _playingMessageId.asStateFlow()

    private val _errors = MutableSharedFlow<UiText>(extraBufferCapacity = 1)

    /** 用户可见的失败文案（一次性事件）；播放器自己已经收尾。 */
    val errors: SharedFlow<UiText> = _errors.asSharedFlow()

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
            // 焦点必须在建轨道之前申请：拿不到就不该出声（否则会和正在播的应用叠在一起），
            // 走现有错误通道告诉用户，而不是先放一半再失败。
            if (!audioFocus.request(::onFocusChange)) {
                reportFocusError()
                return
            }
            // 建新轨必须和「释放旧轨」在同一把锁里：否则快速连点两次时新轨可能已经 play()，
            // 旧轨却还没 release，两路声音会短暂叠加。建轨本身只是分配一块 native 缓冲区，很快。
            val sink = try {
                sinkFactory(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO)
            } catch (_: Throwable) {
                // 建轨失败（厂商实现、音频服务挂了）也不能把异常抛给界面；焦点已经拿到，
                // 这条路径不会走到任何收尾逻辑，必须在这里还回去。
                audioFocus.abandon()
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
     * 必须在 [lock] 内调用：取消任务、清状态、释放出口、归还音频焦点。
     *
     * 先把状态置 null 再释放轨道，界面不会看到「状态还是正在朗读，但轨道已经被放掉」。
     * 焦点无论有没有在播都还一次：[abandon] 幂等，request 失败的路径本来就没拿到，
     * 这样不用为「此刻是否真的持有焦点」再维护一份状态。
     */
    private fun stopLocked() {
        val playback = current
        if (playback != null) {
            current = null
            _playingMessageId.value = null
            playback.job?.cancel()
            releaseSink(playback.sink)
        }
        audioFocus.abandon()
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
                        writeAll(playback, bytes, writable)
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
     * 短暂失焦时先等 [Playback.paused] 再写：轨道已经 pause 了，继续往缓冲区塞只会在写满后
     * 把 io 线程永久堵在 `AudioTrack.write` 上（暂停时缓冲区不会排空），恢复焦点时反而
     * 拿不到轨道锁。等在这里还顺带把背压传回网络层，不会白收一段注定要丢的音频。
     *
     * 负数是 AudioTrack 错误码；如果正是 stop()/release() 放掉轨道导致的，任务已经被取消，
     * ensureActive 会转成取消收尾，不会给用户弹错误。
     */
    private suspend fun writeAll(playback: Playback, bytes: ByteArray, size: Int) {
        var offset = 0
        while (offset < size) {
            currentCoroutineContext().ensureActive()
            if (playback.paused.value) {
                // 焦点恢复时由 onFocusChange 先 resume 轨道、再把 paused 置回 false。
                playback.paused.first { paused -> !paused }
            }
            val slice = minOf(WRITE_SLICE_BYTES, size - offset)
            val written = playback.sink.write(bytes, offset, slice)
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
                // 正常读完/异常都在这里归还焦点；必须在锁内，否则可能和 toggle 的
                // 「停旧 → 请新」交错，把新一条刚拿到的焦点放掉。
                audioFocus.abandon()
            }
        }
        // 正常读完、异常，以及停止路径都会释放；stopLocked 可能已经先放过一次，
        // 所以出口的 release 必须幂等（见 [PcmSink] 与 [AudioTrackSink]）。
        releaseSink(playback.sink)
    }

    /**
     * 焦点回调（真机在主线程）。
     *
     * 只对「当前这条播放」起作用：停止/换条之后旧回调才到的话 [current] 已经不是它，
     * 什么都不做。轨道操作也一律吞异常——焦点回调里抛出去会崩掉主线程。
     */
    private fun onFocusChange(change: FocusChange) {
        synchronized(lock) {
            val playback = current ?: return
            when (change) {
                FocusChange.GAIN -> {
                    // 先恢复轨道再放行写入：反过来的话 io 线程可能先写满暂停中的缓冲区，
                    // resume 就得等它从 write 里出来。
                    if (playback.paused.value) {
                        swallowSinkError { playback.sink.resume() }
                        playback.paused.value = false
                    }
                    if (playback.ducked) {
                        playback.ducked = false
                        swallowSinkError { playback.sink.setVolume(1f) }
                    }
                }
                // 永久失焦：停止并清理（stopLocked 会取消 Job、释放轨道、归还焦点）。
                FocusChange.LOSS -> stopLocked()
                FocusChange.LOSS_TRANSIENT -> if (!playback.paused.value) {
                    playback.paused.value = true
                    swallowSinkError { playback.sink.pause() }
                }
                FocusChange.DUCK -> if (!playback.ducked) {
                    playback.ducked = true
                    swallowSinkError { playback.sink.setVolume(DUCKED_VOLUME) }
                }
            }
        }
    }

    /** 焦点回调不能把异常抛回系统线程；轨道可能刚好被释放，失败也没有补救动作。 */
    private fun swallowSinkError(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // 吞掉即可：轨道已经不可用，后续写入会走正常失败/收尾路径。
        }
    }

    /** 错误是带下发的一次性事件：不阻塞收尾、不重放；界面用 Snackbar 收。 */
    private fun reportError() {
        _errors.tryEmit(ERROR_TEXT)
    }

    private fun reportFocusError() {
        _errors.tryEmit(FOCUS_ERROR_TEXT)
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

        /**
         * 短暂失焦期间为 true：写入者在这里等，恢复时由焦点回调先 resume 轨道再置回 false。
         * 用 StateFlow 而不是布尔量，是为了让 io 线程挂起等待而不是轮询空转。
         */
        val paused = MutableStateFlow(false)

        /** 是否处于 DUCK 降音量状态；恢复 GAIN 时按它决定要不要把音量还原。 */
        var ducked = false
    }
}

/**
 * 播放出口。真机上是 [AudioTrackSink]；单测里换成 fake，JVM 上的 android.media 只是 stub。
 *
 * `fun interface` 只允许一个抽象方法，所以 [release] / [pause] / [resume] / [setVolume]
 * 都带默认空实现——SAM 转换只为 [write] 保留；真出口与需要断言的 fake 会覆盖它们。
 * 音频焦点变化只通过这几个方法影响声音，播放器本身不直接碰 AudioTrack。
 */
fun interface PcmSink {
    /** 返回实际写入字节数；负数是 AudioTrack 的错误码。 */
    fun write(buffer: ByteArray, offset: Int, size: Int): Int

    /** 释放底层轨道。实现必须幂等：停止与任务收尾可能各调一次。 */
    fun release() {}

    /** 短暂失焦时暂停；实现必须幂等且不能抛异常（焦点回调里调用）。 */
    fun pause() {}

    /** 焦点恢复后继续播放。 */
    fun resume() {}

    /** 调音量，1f 是原音量；DUCK 时降到 [DUCKED_VOLUME]。 */
    fun setVolume(volume: Float) {}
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

    /**
     * 焦点相关的轨道控制都走同一把 writeLock：pause/resume/setVolume 与 release 一样不能在
     * native 正在 write 的时候并发调用。播放器已经保证「暂停期间不发起 write」，
     * 所以这里等到的最多是已经发出的那一片（约 85 ms），不会永远卡住。
     */
    override fun pause() = control { it.pause() }

    override fun resume() = control { it.play() }

    override fun setVolume(volume: Float) = control { it.setVolume(volume) }

    private fun control(action: (AudioTrack) -> Unit) {
        synchronized(writeLock) {
            val track = audioTrack ?: return
            try {
                action(track)
            } catch (_: Exception) {
                // 焦点回调里不能抛：轨道可能刚好被释放/厂商实现拒绝重复操作，
                // 没有补救动作（下一次写入会走正常失败路径）。
            }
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
