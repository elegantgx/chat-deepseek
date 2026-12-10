package com.elegantgx.deepseek.data.speech

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadAloudTest {

    @Test
    fun `toggle 后立刻开始收字节，读完回到 null 并归还焦点`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val chunks = MutableSharedFlow<ByteArray>()
        // MutableSharedFlow 自己不会结束；take(2) 让「这一条读完」有终点。
        h.player.toggle("m1") { chunks.take(2) }
        assertEquals("m1", h.player.playingMessageId.value, "toggle 之后立刻进入朗读态")

        chunks.send(byteArrayOf(0, 1, 2, 3))
        awaitCondition { sink.written.contentEquals(byteArrayOf(0, 1, 2, 3)) }

        chunks.send(byteArrayOf(4, 5, 6, 7))
        awaitCondition { h.player.playingMessageId.value == null }
        assertTrue(
            sink.written.contentEquals(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7)),
            "读到的字节要按顺序写进出口",
        )
        assertEquals(1, sink.releaseCount, "正常读完也要释放出口")
        awaitCondition { h.focus.abandonCount == 1 }
        assertTrue(!h.focus.held, "正常读完必须归还焦点")
        h.release()
    }

    @Test
    fun `同一条再 toggle 一次就停止并释放出口`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val chunks = MutableSharedFlow<ByteArray>()
        h.player.toggle("m1") { chunks }
        chunks.send(byteArrayOf(1, 2))
        awaitCondition { sink.written.size == 2 }

        h.player.toggle("m1") { error("同一条停止时不应该再开始新的朗读") }

        assertNull(h.player.playingMessageId.value, "同一条再点 = 停止")
        awaitCondition { sink.releaseCount == 1 }
        assertEquals(1, h.factoryCalls, "停止不需要建新的出口")
        assertEquals(1, h.focus.abandonCount, "停止要归还焦点")
        chunks.send(byteArrayOf(9, 9))
        assertTrue(sink.written.contentEquals(byteArrayOf(1, 2)), "停止后不能再有写入")
        h.release()
        assertEquals(1, h.focus.abandonCount, "重复 release/stop 不能重复归还焦点")
    }

    @Test
    fun `换一条会释放旧出口并开始新的一条`() = runBlocking {
        val h = Harness()
        val first = FakeSink()
        val second = FakeSink()
        h.queue(first, second)
        val firstChunks = MutableSharedFlow<ByteArray>()
        val secondChunks = MutableSharedFlow<ByteArray>()

        h.player.toggle("a") { firstChunks }
        firstChunks.send(byteArrayOf(1, 2))
        awaitCondition { first.written.size == 2 }

        h.player.toggle("b") { secondChunks }
        assertEquals("b", h.player.playingMessageId.value, "换一条时状态跟着换")
        awaitCondition { first.releaseCount == 1 }

        secondChunks.send(byteArrayOf(3, 4))
        awaitCondition { second.written.contentEquals(byteArrayOf(3, 4)) }

        // 旧一条的流再往下发也不能再出声。
        firstChunks.send(byteArrayOf(9, 9))
        assertTrue(first.written.contentEquals(byteArrayOf(1, 2)), "旧的一条已经停掉，不能再写")
        // 换条是「先还旧的、再请新的」，所以只归还过一次焦点。
        assertEquals(1, h.focus.abandonCount)
        assertTrue(h.focus.held, "新的一条持有焦点")
        h.release()
    }

    @Test
    fun `source 抛异常时报错、清状态、释放出口并归还焦点`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val errors = mutableListOf<UiText>()
        h.scope.launch { h.player.errors.collect { errors += it } }

        h.player.toggle("m1") { throw IllegalStateException("socket 断了，模拟网络失败") }

        awaitCondition { errors.isNotEmpty() }
        assertEquals(listOf(UiText.res(R.string.android_tts_failed)), errors)
        awaitCondition { h.player.playingMessageId.value == null }
        awaitCondition { sink.releaseCount == 1 }
        awaitCondition { h.focus.abandonCount == 1 }
        assertTrue(!h.focus.held, "异常也要归还焦点")
        h.release()
    }

    @Test
    fun `release 后不再写入、可以重复调用并归还焦点`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val chunks = MutableSharedFlow<ByteArray>()
        h.player.toggle("m1") { chunks }
        chunks.send(byteArrayOf(1, 2))
        awaitCondition { sink.written.size == 2 }

        h.player.release()
        assertNull(h.player.playingMessageId.value, "释放后状态归 null")
        awaitCondition { sink.releaseCount == 1 }
        assertEquals(1, h.focus.abandonCount, "页面释放要归还焦点")

        chunks.send(byteArrayOf(3, 4))
        assertTrue(sink.written.contentEquals(byteArrayOf(1, 2)), "release 之后不能再写")
        // 页面销毁可能重复调用；重复 release / stop 不能崩，也不能重复释放出口。
        h.player.release()
        h.player.stop()
        assertEquals(1, sink.releaseCount, "重复 release 必须幂等")
        assertEquals(1, h.focus.abandonCount, "重复 release/stop 不能重复归还焦点")
        h.release()
    }

    @Test
    fun `空流按正常结束收尾，不报错`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val errors = mutableListOf<UiText>()
        h.scope.launch { h.player.errors.collect { errors += it } }

        h.player.toggle("m1") { emptyFlow() }

        awaitCondition { h.player.playingMessageId.value == null }
        assertEquals(1, sink.releaseCount, "空流也要释放出口")
        assertEquals(0, sink.written.size)
        assertTrue(errors.isEmpty(), "空流不是错误")
        h.release()
    }

    @Test
    fun `奇数字节块会留半个采样到下一块拼`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val chunks = MutableSharedFlow<ByteArray>()
        h.player.toggle("m1") { chunks.take(2) }

        // 第一块只有一个字节：PCM16 采样被切成两半，先攒着不写。
        chunks.send(byteArrayOf(0x11))
        // 第二块补齐第一个采样；末尾的 0x33 是下一个采样的前半，读完后就丢掉。
        chunks.send(byteArrayOf(0x22, 0x33))

        awaitCondition { sink.written.size == 2 }
        assertTrue(
            sink.written.contentEquals(byteArrayOf(0x11, 0x22)),
            "半采样要和下一块拼起来，不能前后错位",
        )
        awaitCondition { h.player.playingMessageId.value == null }
        h.release()
    }

    @Test
    fun `起播前先申请焦点，拿到之后才建轨道，被拒时走错误通道`() = runBlocking {
        val denied = Harness()
        denied.focus.granted = false
        val errors = mutableListOf<UiText>()
        denied.scope.launch { denied.player.errors.collect { errors += it } }

        denied.player.toggle("m1") { error("没拿到焦点就不该开始收流") }

        assertEquals(1, denied.focus.requestCount)
        assertEquals(0, denied.factoryCalls, "没拿到焦点就不能建 AudioTrack")
        assertNull(denied.player.playingMessageId.value)
        assertEquals(0, denied.focus.abandonCount, "没拿到焦点就没有可归还的")
        awaitCondition { errors.isNotEmpty() }
        assertEquals(
            listOf(UiText.res(R.string.android_tts_audio_focus)),
            errors,
            "要告诉用户为什么没声",
        )
        assertEquals(listOf("request"), denied.order, "顺序必须是先申请焦点")
        denied.release()

        val h = Harness()
        h.queue(FakeSink())
        h.player.toggle("m1") { MutableSharedFlow() }
        assertEquals(listOf("request", "sink"), h.order.take(2), "先申请焦点、再建轨道")
        assertEquals(1, h.focus.requestCount)
        h.release()
    }

    @Test
    fun `永久失焦停止并清理，短暂失焦暂停恢复，DUCK 降音`() = runBlocking {
        val lost = Harness()
        val lostSink = FakeSink()
        lost.queue(lostSink)
        val lostChunks = MutableSharedFlow<ByteArray>()
        lost.player.toggle("m1") { lostChunks }
        lostChunks.send(byteArrayOf(1, 2))
        awaitCondition { lostSink.written.size == 2 }
        lost.focus.emit(FocusChange.LOSS)
        assertNull(lost.player.playingMessageId.value, "永久失焦要停止")
        assertEquals(1, lostSink.releaseCount, "永久失焦要释放轨道")
        assertEquals(1, lost.focus.abandonCount, "永久失焦要归还焦点")
        lostChunks.send(byteArrayOf(9, 9))
        assertTrue(lostSink.written.contentEquals(byteArrayOf(1, 2)), "停止后不能再有写入")
        assertEquals(0, lostSink.pauseCount + lostSink.resumeCount, "永久失焦是停止，不该走暂停/恢复")
        lost.release()

        val pause = Harness()
        val pauseSink = FakeSink()
        pause.queue(pauseSink)
        val pauseChunks = MutableSharedFlow<ByteArray>()
        pause.player.toggle("m1") { pauseChunks.take(2) }
        pauseChunks.send(byteArrayOf(1, 2))
        awaitCondition { pauseSink.written.size == 2 }
        pause.focus.emit(FocusChange.LOSS_TRANSIENT)
        awaitCondition { pauseSink.pauseCount == 1 }
        assertEquals("m1", pause.player.playingMessageId.value, "短暂失焦是暂停，不是停止")
        assertEquals(0, pause.focus.abandonCount, "暂停期间还持有焦点")
        pause.focus.emit(FocusChange.GAIN)
        awaitCondition { pauseSink.resumeCount == 1 }
        pauseChunks.send(byteArrayOf(3, 4))
        awaitCondition { pause.player.playingMessageId.value == null }
        assertTrue(
            pauseSink.written.contentEquals(byteArrayOf(1, 2, 3, 4)),
            "恢复后要接着写，不重放也不丢字节",
        )
        pause.release()

        val duck = Harness()
        val duckSink = FakeSink()
        duck.queue(duckSink)
        val duckChunks = MutableSharedFlow<ByteArray>()
        duck.player.toggle("m1") { duckChunks }
        duckChunks.send(byteArrayOf(1, 2))
        awaitCondition { duckSink.written.size == 2 }
        duck.focus.emit(FocusChange.DUCK)
        awaitCondition { duckSink.volume == 0.2f }
        assertEquals("m1", duck.player.playingMessageId.value, "DUCK 不停止播放")
        duck.focus.emit(FocusChange.GAIN)
        awaitCondition { duckSink.volume == 1f }
        assertEquals("m1", duck.player.playingMessageId.value)
        duck.release()
    }

        private class Harness {
        private val scopeJob = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + scopeJob)
        private val pending = mutableListOf<FakeSink>()

                val order = mutableListOf<String>()
        val focus = FakeAudioFocus(order)

                var factoryCalls = 0
            private set

        val player = ReadAloudPlayer(
            scope = scope,
            io = Dispatchers.Unconfined,
            sinkFactory = { _, _ ->
                factoryCalls++
                order += "sink"
                pending.removeAt(0)
            },
            audioFocus = focus,
        )

        fun queue(vararg sinks: FakeSink) {
            pending.addAll(sinks)
        }

        fun release() {
            player.release()
            scopeJob.cancel()
        }
    }

        private class FakeSink : PcmSink {
        private val data = mutableListOf<Byte>()
        private var closed = false

        var releaseCount = 0
            private set
        var pauseCount = 0
            private set
        var resumeCount = 0
            private set

                var volume = 1f
            private set

                val written: ByteArray
            get() = synchronized(this) { data.toByteArray() }

        override fun write(buffer: ByteArray, offset: Int, size: Int): Int = synchronized(this) {
            if (closed) {
                -1
            } else {
                for (i in offset until offset + size) data.add(buffer[i])
                size
            }
        }

        override fun release() {
            synchronized(this) {
                // 和真出口一样幂等：stop 路径与任务收尾可能各调一次。
                if (closed) return
                closed = true
                releaseCount++
            }
        }

        override fun pause() {
            synchronized(this) { pauseCount++ }
        }

        override fun resume() {
            synchronized(this) { resumeCount++ }
        }

        override fun setVolume(volume: Float) {
            synchronized(this) { this.volume = volume }
        }
    }

        private class FakeAudioFocus(private val order: MutableList<String>) : AudioFocus {
        var granted = true
        var requestCount = 0
            private set
        var abandonCount = 0
            private set

        var held = false
            private set

        private var listener: ((FocusChange) -> Unit)? = null

        override fun request(onChange: (FocusChange) -> Unit): Boolean {
            requestCount++
            order += "request"
            if (!granted) {
                return false
            }
            held = true
            listener = onChange
            return true
        }

        override fun abandon() {
            // 幂等：没持有焦点时什么都不做（真机实现同样容忍重复调用）。
            if (!held) return
            held = false
            listener = null
            abandonCount++
            order += "abandon"
        }

        fun emit(change: FocusChange) {
            listener?.invoke(change)
        }
    }
}

private suspend fun MutableSharedFlow<ByteArray>.send(chunk: ByteArray) {
    withTimeout(5_000) { emit(chunk) }
}

private suspend fun awaitCondition(predicate: () -> Boolean) {
    withTimeout(5_000) {
        while (!predicate()) {
            delay(1)
        }
    }
}
