package com.elegantgx.deepseek.data.speech

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** 每次阻塞读 100ms 的 PCM（16 kHz × 2 字节）。越小停止越跟手，但系统调用更频繁。 */
private const val READ_CHUNK_BYTES = 3_200

/** 用户可见的失败文案；麦克风打不开、读失败都归成同一句，不把设备细节甩给用户。 */
private val ERROR_TEXT = UiText.res(R.string.android_recording_failed)

/**
 * 录音出口。真机上是 [AudioRecordSource]，单测里换成 fake——JVM 上的 `android.media` 只是 stub。
 *
 * [release] 必须能打断正在阻塞的 [read]（真机是 `AudioRecord.stop/release`，fake 用闩锁），
 * 否则停止录音要等下一次 read 返回，最长会拖到一整个块。
 */
interface PcmSource {
    fun start()

    /** 阻塞读一块；返回实际字节数，`<= 0` 表示设备结束或出错。 */
    fun read(buffer: ByteArray): Int

    /** 停止并释放；必须幂等。 */
    fun release()
}

/**
 * 语音输入录音器：采 16 kHz 单声道 16-bit PCM，松手时返回原始 PCM，交给
 * [pcm16WavOrNull] 封装后上传 `/api/v1/speech/asr`。
 *
 * 与 [ReadAloudPlayer] 对称：录/放都在数据层收口，界面只负责手势与提示。
 * 超过 [VOICE_MAX_SECONDS] 自动收尾并回调 [start] 的 `onLimit`（服务端上限同为 120 秒）。
 *
 * 线程模型：读循环跑在 [io]；`stop()` 是 suspend，会等读循环把最后一块吐出来再返回，
 * 所以返回的字节是完整到「松开那一刻」的。异常一律吞掉并从 [errors] 发一句文案，
 * 绝不让录音失败把界面崩掉。
 */
class VoiceRecorder(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sourceFactory: () -> PcmSource = { AudioRecordSource() },
) {
    private val lock = Any()
    private var session: Session? = null

    /** release() 之后不再开新录音：页面都销毁了，再开麦克风就没人负责关掉。 */
    private var closed = false

    private val _errors = MutableSharedFlow<UiText>(extraBufferCapacity = 1)

    /** 用户可见的失败文案（一次性事件），由界面用 Snackbar 收。 */
    val errors: SharedFlow<UiText> = _errors.asSharedFlow()

    /**
     * 开始录音。已经在录、页面已释放、设备打不开时返回 false；失败原因（设备异常）走 [errors]。
     * 权限由界面层先要，这里只当麦克风可用。
     */
    fun start(onLimit: () -> Unit): Boolean {
        synchronized(lock) {
            if (closed || !scope.isActive || session != null) {
                return false
            }
            val source = try {
                sourceFactory()
            } catch (_: Throwable) {
                reportError()
                return false
            }
            val current = Session(source)
            session = current
            current.job = scope.launch { record(current, onLimit) }
            return true
        }
    }

    /**
     * 停止录音并返回原始 PCM（16-bit 单声道 16 kHz）。
     * 已取消、没录到声音、或根本没在录时返回 null。
     */
    suspend fun stop(): ByteArray? {
        val current = synchronized(lock) { session } ?: return null
        current.stopRequested = true
        // 打断阻塞中的 read：只置标志位的话，最长要等一整个块（100ms）才收尾。
        current.source.release()
        current.done.await()
        synchronized(lock) {
            if (session === current) {
                session = null
            }
        }
        return if (current.cancelled) null else current.pcm
    }

    /**
     * 放弃本次录音（上滑取消 / 退到后台 / 页面销毁）：不返回任何数据。
     *
     * 这里**立刻把 session 摘掉**，不等读循环收尾：取消之后马上就能按住第二次，
     * 否则旧 session 会一直占着「已经在录」的位置，麦克风在这一页就再也起不来。
     */
    fun cancel() {
        val current = synchronized(lock) {
            val active = session ?: return
            if (session === active) {
                session = null
            }
            active
        }
        current.cancelled = true
        current.stopRequested = true
        current.source.release()
    }

    /** 页面销毁时调用；之后再 [start] 不会生效。 */
    fun release() {
        synchronized(lock) {
            if (closed) {
                return
            }
            closed = true
        }
        cancel()
    }

    private suspend fun record(current: Session, onLimit: () -> Unit) {
        val out = ByteArrayOutputStream()
        val capBytes = VOICE_MAX_SECONDS * VOICE_SAMPLE_RATE * 2
        try {
            withContext(io) {
                current.source.start()
                val buffer = ByteArray(READ_CHUNK_BYTES)
                while (!current.stopRequested) {
                    val read = current.source.read(buffer)
                    if (read <= 0) {
                        break
                    }
                    out.write(buffer, 0, read)
                    if (out.size() >= capBytes) {
                        current.limitReached = true
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            // 页面/作用域销毁取消的，不是用户能看到的错误。
            throw e
        } catch (_: Throwable) {
            current.failed = true
            reportError()
        } finally {
            // 正常松开、取消、到上限、异常四条路径都要把设备放掉并唤醒 stop()。
            current.source.release()
            // 取消或设备出错都算「这次没有可用的录音」：交给界面同一句提示
            // （没录到声音 / 录音失败），不要拿一段空字节冒充录音去上传。
            current.pcm = if (current.cancelled || current.failed) null else out.toByteArray()
            current.done.complete(Unit)
            // 到上限是「自动收尾」，等于用户松手；回调里由界面去转写。
            if (current.limitReached && !current.cancelled) {
                onLimit()
            }
        }
    }

    private fun reportError() {
        _errors.tryEmit(ERROR_TEXT)
    }

    private class Session(val source: PcmSource) {
        var job: Job? = null
        var stopRequested = false
        var cancelled = false
        var failed = false
        var limitReached = false
        var pcm: ByteArray? = null
        val done = CompletableDeferred<Unit>()
    }
}

/**
 * AudioRecord 出口：16 kHz 单声道 16-bit，音源用 `VOICE_RECOGNITION`（为语音识别调过增益与降噪，
 * 比 `MIC` 更适合转写）。
 *
 * `read`（io 线程）与 `release`（界面线程）共用一把锁：不能在 native 还阻塞在 read 时销毁对象。
 * 解锁要靠 `stop()`——这里先 stop 再 release，阻塞中的 read 会返回错误码，读循环随即收尾。
 */
class AudioRecordSource : PcmSource {

    private val lock = Any()
    private var record: AudioRecord? = null
    private var released = false

    override fun start() {
        val minBuffer = AudioRecord.getMinBufferSize(
            VOICE_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            error("麦克风不可用")
        }
        val bufferSize = maxOf(minBuffer, READ_CHUNK_BYTES)
        val audio = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            VOICE_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (audio.state != AudioRecord.STATE_INITIALIZED) {
            audio.release()
            error("麦克风不可用")
        }
        synchronized(lock) {
            // 打开设备期间用户已经取消：这个对象没人要了，直接放掉。
            if (released) {
                audio.release()
                return
            }
            record = audio
        }
        audio.startRecording()
        if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            release()
            error("麦克风启动失败")
        }
    }

    override fun read(buffer: ByteArray): Int {
        val audio = synchronized(lock) { record } ?: return -1
        return audio.read(buffer, 0, buffer.size)
    }

    override fun release() {
        val audio = synchronized(lock) {
            if (released) {
                return
            }
            released = true
            record.also { record = null }
        } ?: return
        try {
            audio.stop()
        } catch (_: Throwable) {
            // 设备已经坏了/没在录，stop 会抛；释放动作不能因此中断。
        }
        try {
            audio.release()
        } catch (_: Throwable) {
            // 同上：这里已经在界面线程之外，不能再把异常抛回去。
        }
    }
}
