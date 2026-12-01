package com.elegantgx.deepseek.data.speech

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 录音器的状态机：松手拿到全部 PCM、取消丢弃、到上限自动收尾、设备异常上报。
 *
 * 真机的 `AudioRecord` 在 JVM 上只是 stub，所以录音出口换成脚本化的 [PcmSource]；
 * 这里验的是「读循环 / 停止 / 取消 / 上限」之间那几处最容易写错的地方。
 */
class VoiceRecorderTest {

    @Test(timeout = 10_000)
    fun `停止时返回松手前的全部 PCM`() = runBlocking {
        val first = ByteArray(10) { 1 }
        val second = ByteArray(10) { 2 }
        val source = ScriptedSource(listOf(first, second))
        val recorder = VoiceRecorder(this, Dispatchers.Default) { source }

        recorder.start(onLimit = {})
        withTimeout(5_000) { while (source.readCount.get() < 2) delay(5) }

        val pcm = recorder.stop()

        assertEquals(20, pcm!!.size)
        assertArrayEquals(first + second, pcm)
    }

    @Test(timeout = 10_000)
    fun `取消丢弃已录到的数据`() = runBlocking {
        val source = ScriptedSource(listOf(ByteArray(32) { 3 }))
        val recorder = VoiceRecorder(this, Dispatchers.Default) { source }

        recorder.start(onLimit = {})
        withTimeout(5_000) { while (source.readCount.get() < 1) delay(5) }
        recorder.cancel()

        assertNull("取消的录音不能返回给界面上传", recorder.stop())
    }

    @Test(timeout = 20_000)
    fun `到 120 秒上限自动收尾并回调一次`() = runBlocking {
        // 无限吐块的出口：读循环会因为累计时长到上限而自己停。
        val source = ScriptedSource(endless = true)
        val recorder = VoiceRecorder(this, Dispatchers.Default) { source }
        val reached = CompletableDeferred<Unit>()

        recorder.start(onLimit = { reached.complete(Unit) })
        withTimeout(10_000) { reached.await() }

        val pcm = recorder.stop()
        assertTrue(pcm != null && pcm.size >= VOICE_MAX_SECONDS * VOICE_SAMPLE_RATE * 2)
    }

    @Test(timeout = 10_000)
    fun `设备打不开时上报文案并返回空录音`() = runBlocking {
        val source = ScriptedSource(failOnStart = true)
        val recorder = VoiceRecorder(this, Dispatchers.Default) { source }
        val error = async(start = CoroutineStart.UNDISPATCHED) { recorder.errors.first() }

        assertTrue("建出口成功就算 start 成功，设备错误在后台报", recorder.start(onLimit = {}))

        assertEquals(
            UiText.res(R.string.android_recording_failed),
            withTimeout(5_000) { error.await() },
        )
        assertNull(recorder.stop())
    }

    @Test(timeout = 10_000)
    fun `录音中不能重复开始，release 之后也不能再开始`() = runBlocking {
        val source = ScriptedSource(emptyList())
        val recorder = VoiceRecorder(this, Dispatchers.Default) { source }

        assertTrue(recorder.start(onLimit = {}))
        assertFalse(recorder.start(onLimit = {}))
        recorder.cancel()
        recorder.stop()
        recorder.release()

        assertFalse(recorder.start(onLimit = {}))
    }

    /**
     * 脚本化录音出口：[chunks] 顺序吐出，吐完就阻塞等 [release]——真实 AudioRecord 的
     * read 也是阻塞的，停止必须能把它叫醒，否则这里会挂住测试。
     */
    private class ScriptedSource(
        private val chunks: List<ByteArray> = emptyList(),
        private val failOnStart: Boolean = false,
        private val endless: Boolean = false,
    ) : PcmSource {
        private val lock = Any()
        private var index = 0
        private var released = false
        val readCount = AtomicInteger()

        override fun start() {
            if (failOnStart) {
                error("麦克风坏了")
            }
        }

        override fun read(buffer: ByteArray): Int {
            while (true) {
                val next = synchronized(lock) {
                    when {
                        released -> null
                        index < chunks.size -> chunks[index++]
                        endless -> ByteArray(buffer.size) { 7 }
                        else -> null
                    }
                }
                if (next != null && synchronized(lock) { !released }) {
                    val size = minOf(next.size, buffer.size)
                    next.copyInto(buffer, 0, 0, size)
                    readCount.incrementAndGet()
                    return size
                }
                if (synchronized(lock) { released }) {
                    return -1
                }
                // 没有更多数据（或刚好被 release 抢先）：等一小会儿再看，模拟阻塞读。
                Thread.sleep(2)
            }
        }

        override fun release() {
            synchronized(lock) { released = true }
        }
    }
}
