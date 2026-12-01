package com.elegantgx.deepseek.data.speech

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

/**
 * 朗读播放器的收尾语义，对应 Web 端 `src/services/speech/readAloud.ts`：
 * 同一条再点 = 停止；换一条 = 停旧读新；读完/异常/停止/释放都要把状态、Job、出口收干净。
 *
 * 全部跑在 `Dispatchers.Unconfined` 上：toggle 后 Job 立刻开始收集，emit 的副作用同步可见，
 * 用例不依赖延迟。真正的 AudioTrack 不在这里出现——JVM 上 android.media 只是 stub。
 *
 * 断言前统一用 [awaitCondition] 等副作用：SharedFlow 的 emit 返回与消费者处理之间没有顺序保证。
 */
class ReadAloudTest {

    @Test
    fun `toggle 后立刻开始收字节，读完回到 null`() = runBlocking {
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
        chunks.send(byteArrayOf(9, 9))
        assertTrue(sink.written.contentEquals(byteArrayOf(1, 2)), "停止后不能再有写入")
        h.release()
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
        h.release()
    }

    @Test
    fun `source 抛异常时报错、清状态并释放出口`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val errors = mutableListOf<String>()
        h.scope.launch { h.player.errors.collect { errors += it } }

        h.player.toggle("m1") { throw IllegalStateException("socket 断了，模拟网络失败") }

        awaitCondition { errors.isNotEmpty() }
        assertEquals(listOf("朗读失败，请稍后重试。"), errors)
        awaitCondition { h.player.playingMessageId.value == null }
        awaitCondition { sink.releaseCount == 1 }
        h.release()
    }

    @Test
    fun `release 后不再写入且可以重复调用`() = runBlocking {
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

        chunks.send(byteArrayOf(3, 4))
        assertTrue(sink.written.contentEquals(byteArrayOf(1, 2)), "release 之后不能再写")
        // 页面销毁可能重复调用；重复 release / stop 不能崩，也不能重复释放出口。
        h.player.release()
        h.player.stop()
        assertEquals(1, sink.releaseCount, "重复 release 必须幂等")
        h.release()
    }

    @Test
    fun `空流按正常结束收尾，不报错`() = runBlocking {
        val h = Harness()
        val sink = FakeSink()
        h.queue(sink)
        val errors = mutableListOf<String>()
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

    /** 每个用例一套干净的作用域与假出口；`io` 也用 Unconfined，播放逻辑同步跑完。 */
    private class Harness {
        private val scopeJob = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + scopeJob)
        private val pending = mutableListOf<FakeSink>()

        /** 建了几次出口；用来断言「同一条停止时不该多建一条」。 */
        var factoryCalls = 0
            private set

        val player = ReadAloudPlayer(
            scope = scope,
            io = Dispatchers.Unconfined,
            sinkFactory = { _, _ ->
                factoryCalls++
                pending.removeAt(0)
            },
        )

        fun queue(vararg sinks: FakeSink) {
            pending.addAll(sinks)
        }

        fun release() {
            player.release()
            scopeJob.cancel()
        }
    }

    /** 假出口：记下写进来的字节；释放做成幂等，和 [AudioTrackSink] 的契约一致。 */
    private class FakeSink : PcmSink {
        private val data = mutableListOf<Byte>()
        private var closed = false

        var releaseCount = 0
            private set

        /** 所有写入按顺序拼起来；播放器会切片写，断言看内容而不是每次 write 的边界。 */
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
    }
}

/** 发一块假 PCM；带超时，避免取消后的残留订阅让 emit 永远挂着把测试拖死。 */
private suspend fun MutableSharedFlow<ByteArray>.send(chunk: ByteArray) {
    withTimeout(5_000) { emit(chunk) }
}

/** 等条件成立；流式副作用是异步的，断言前必须等它跑到。 */
private suspend fun awaitCondition(predicate: () -> Boolean) {
    withTimeout(5_000) {
        while (!predicate()) {
            delay(1)
        }
    }
}
