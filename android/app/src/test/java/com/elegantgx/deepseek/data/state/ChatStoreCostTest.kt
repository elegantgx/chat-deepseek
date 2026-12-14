package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.model.Block
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.model.Usage as ModelUsage
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.pricing.BASE_PRICING_JSON
import com.elegantgx.deepseek.data.pricing.PriceTier
import com.elegantgx.deepseek.data.pricing.Pricing
import com.elegantgx.deepseek.data.pricing.StoredUsageCost
import com.elegantgx.deepseek.data.pricing.UsageCostLineKind
import com.elegantgx.deepseek.data.pricing.parsePricing
import com.elegantgx.deepseek.data.stream.ContentBlock
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import com.elegantgx.deepseek.data.stream.Usage as StreamUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatStoreCostTest {

    @Test
    fun `流收尾按本轮 usage 计算费用并随会话落盘`() = runBlocking {
        val fixed = fixedAt()
        val pricing = flashPricing()
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = costEvents(streamUsage(61, 40)) }
        val store = newStore(
            fake,
            source,
            pricing = MutableStateFlow<Pricing?>(pricing),
            clock = { fixed },
        )
        store.init()
        store.newChat()

        assertTrue(store.send("问"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val reply = store.session(id)!!.visibleMessages.last() as Message.Assistant
        val cost = assertNotNull(reply.cost)
        assertEquals(PriceTier.OFF_PEAK, cost.tier)
        assertDecimal("0.000221", cost.amount)
        assertEquals(UsageCostLineKind.CACHE_HIT, cost.lines[1].kind)
        assertDecimal("0", cost.lines[1].amount)

        val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertEquals(StoredUsageCost.json(cost), saved.raw["cost"], "费用要随收尾的整包 PUT 落库")
    }

    @Test
    fun `没有新 usage 的回合不写费用`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply { events = textEvents("没有用量的回答") }
        val store = newStore(
            fake,
            source,
            pricing = MutableStateFlow<Pricing?>(flashPricing()),
            clock = { fixedAt() },
        )
        store.init()
        store.newChat()

        assertTrue(store.send("问"))
        store.awaitIdle()

        val reply = store.session(store.state.value.activeId!!)!!.visibleMessages.last() as Message.Assistant
        assertNull(reply.cost)
        assertFalse(reply.raw.containsKey("cost"))
        val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertFalse(saved.raw.containsKey("cost"))
    }

    @Test
    fun `价目缺失或模型无法解析时不写费用`() = runBlocking {
        suspend fun sendWith(pricing: Pricing?): Message.Assistant {
            val fake = FakeSessions()
            val source = FakeReplySource().apply { events = costEvents(streamUsage(61, 40)) }
            val store = newStore(
                fake,
                source,
                pricing = MutableStateFlow<Pricing?>(pricing),
                clock = { fixedAt() },
            )
            store.init()
            store.newChat()
            assertTrue(store.send("问"))
            store.awaitIdle()
            val reply = store.session(store.state.value.activeId!!)!!
                .visibleMessages.last() as Message.Assistant
            val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
            assertFalse(saved.raw.containsKey("cost"), "算不出费用时落盘的也是没有 cost 的消息")
            return reply
        }

        val noPricing = sendWith(null)
        assertNull(noPricing.cost)
        assertFalse(noPricing.raw.containsKey("cost"))

        // 测试价目只有 model-a，默认模型 deepseek-flash 解析不到 -> 不猜价格。
        val unknownModel = sendWith(assertNotNull(parsePricing(BASE_PRICING_JSON)))
        assertNull(unknownModel.cost)
        assertFalse(unknownModel.raw.containsKey("cost"))
    }

    @Test
    fun `续写拿到新 usage 时覆盖旧费用`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = costEvents(streamUsage(61, 40), stop = StopReason.MAX_TOKENS)
        }
        val store = newStore(
            fake,
            source,
            pricing = MutableStateFlow<Pricing?>(flashPricing()),
            clock = { fixedAt() },
        )
        store.init()
        store.newChat()
        assertTrue(store.send("问"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val first = store.session(id)!!.visibleMessages.last() as Message.Assistant
        assertDecimal("0.000221", assertNotNull(first.cost).amount)

        source.events = costEvents(streamUsage(100, 100), stop = StopReason.MAX_TOKENS)
        assertTrue(store.continueReply(id, first.id))
        store.awaitIdle()

        val continued = store.session(id)!!.visibleMessages.last() as Message.Assistant
        val cost = assertNotNull(continued.cost)
        assertDecimal("0.0005", cost.amount)
        val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertEquals(StoredUsageCost.json(cost), saved.raw["cost"], "新费用要覆盖旧值并落盘")
    }

    @Test
    fun `请求没带回新 usage 时保留旧费用`() = runBlocking {
        val fake = FakeSessions()
        val source = FakeReplySource().apply {
            events = costEvents(streamUsage(61, 40), stop = StopReason.MAX_TOKENS)
        }
        val store = newStore(
            fake,
            source,
            pricing = MutableStateFlow<Pricing?>(flashPricing()),
            clock = { fixedAt() },
        )
        store.init()
        store.newChat()
        assertTrue(store.send("问"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val first = store.session(id)!!.visibleMessages.last() as Message.Assistant
        val oldCost = assertNotNull(first.cost)

        source.events = emptyList()
        source.failure = ApiException(0, "network", "断网")
        assertTrue(store.continueReply(id, first.id))
        store.awaitIdle()

        val failed = store.session(id)!!.visibleMessages.last() as Message.Assistant
        assertEquals(ReplyStatus.ERROR, failed.status)
        assertEquals(oldCost, failed.cost, "usage 没变时不重算也不删除旧费用")
        val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertEquals(StoredUsageCost.json(oldCost), saved.raw["cost"])
    }

    @Test
    fun `续写时价目缺失就移除旧费用`() = runBlocking {
        val fake = FakeSessions()
        val pricing = MutableStateFlow<Pricing?>(flashPricing())
        val source = FakeReplySource().apply {
            events = costEvents(streamUsage(61, 40), stop = StopReason.MAX_TOKENS)
        }
        val store = newStore(
            fake,
            source,
            pricing = pricing,
            clock = { fixedAt() },
        )
        store.init()
        store.newChat()
        assertTrue(store.send("问"))
        store.awaitIdle()

        val id = store.state.value.activeId!!
        val first = store.session(id)!!.visibleMessages.last() as Message.Assistant
        assertNotNull(first.cost)

        pricing.value = null
        source.events = costEvents(streamUsage(100, 100), stop = StopReason.MAX_TOKENS)
        assertTrue(store.continueReply(id, first.id))
        store.awaitIdle()

        val continued = store.session(id)!!.visibleMessages.last() as Message.Assistant
        assertNull(continued.cost)
        assertFalse(continued.raw.containsKey("cost"), "算不出费用时删掉 cost 键")
        val saved = ChatSession.from(fake.saves.last()).visibleMessages.last() as Message.Assistant
        assertFalse(saved.raw.containsKey("cost"))
    }

    @Test
    fun `settleInterrupted 清理未完成回复的费用，已完成回复保留`() {
        val cost = assertNotNull(StoredUsageCost.parse(costJson()))
        val pending = Message.assistant(
            id = "p1",
            createdAt = 1,
            model = "deepseek-flash",
            status = ReplyStatus.PENDING,
        ).withCost(cost)
        val streaming = Message.assistant(
            id = "s1",
            createdAt = 1,
            model = "deepseek-flash",
            status = ReplyStatus.STREAMING,
        ).withCost(cost)
        val done = Message.assistant(
            id = "d1",
            createdAt = 1,
            model = "deepseek-flash",
            status = ReplyStatus.DONE,
        ).withCost(cost)
        val session = ChatSession.empty("s", "", 0)
            .withMessages(listOf(pending, streaming, done))

        val settled = settleInterrupted(session)
        for (id in listOf("p1", "s1")) {
            val message = settled.message(id) as Message.Assistant
            assertEquals(ReplyStatus.STOPPED, message.status)
            assertNull(message.cost)
            assertFalse(message.raw.containsKey("cost"), "未完成回复的 cost 要删键")
        }
        val kept = settled.message("d1") as Message.Assistant
        assertNotNull(kept.cost, "已完成回复的费用不能被清")
    }

    @Test
    fun `打开带费用的未完成会话时收尾并清费用写回`() = runBlocking {
        val cost = assertNotNull(StoredUsageCost.parse(costJson()))
        val streaming = Message.assistant(
            id = "s1",
            createdAt = 1,
            model = "deepseek-flash",
            status = ReplyStatus.STREAMING,
        ).withCost(cost)
        val fake = FakeSessions()
        fake.docs["s1"] = doc("s1", messages = listOf(streaming.raw))
        val store = newStore(fake)
        store.init()
        store.selectSession("s1")
        store.ensureSessionLoaded("s1").join()
        store.awaitIdle()

        val reply = store.session("s1")!!.messages.single() as Message.Assistant
        assertEquals(ReplyStatus.STOPPED, reply.status)
        assertNull(reply.cost)
        val saved = ChatSession.from(fake.saves.last()).messages.single() as Message.Assistant
        assertNull(saved.cost)
    }

    @Test
    fun `旧会话里的新回合只给新消息写费用且累计为空`() = runBlocking {
        val fixed = fixedAt()
        val pricing = flashPricing()
        val oldUser = Message.user(id = "old-u", content = "旧问", createdAt = fixed - 2000)
        val oldAssistant = Message.assistant(
            id = "old-a",
            createdAt = fixed - 1000,
            model = "deepseek-flash",
            status = ReplyStatus.DONE,
            blocks = listOf(Block.text("旧答")),
        ).withUsage(ModelUsage.of(11, 0, 0, 7))
        val fake = FakeSessions()
        fake.docs["old"] = linearDoc("old", listOf(oldUser.raw, oldAssistant.raw))
        val source = FakeReplySource().apply { events = costEvents(streamUsage(61, 40)) }
        val store = newStore(
            fake,
            source,
            pricing = MutableStateFlow<Pricing?>(pricing),
            clock = { fixed },
        )
        store.init()
        store.selectSession("old")
        store.ensureSessionLoaded("old").join()
        store.awaitIdle()

        val loadedOld = (store.session("old")!!.message("old-a") as Message.Assistant)
        assertNull(loadedOld.cost, "旧消息没有 cost，打开时不能按当前价目补算")
        assertFalse(loadedOld.raw.containsKey("cost"))

        assertTrue(store.send("新问题"))
        store.awaitIdle()

        val session = store.session("old")!!
        val newReply = session.visibleMessages.last() as Message.Assistant
        assertDecimal("0.000221", assertNotNull(newReply.cost).amount)
        val oldAfter = session.message("old-a") as Message.Assistant
        assertNull(oldAfter.cost, "新回合只给这条新消息写费用")
        assertFalse(oldAfter.raw.containsKey("cost"))
        assertNull(StoredUsageCost.sessionTotal(session), "旧历史缺 cost，累计仍为 null")
        val saved = ChatSession.from(fake.saves.last())
        assertNull((saved.message("old-a") as Message.Assistant).cost)
        assertNotNull((saved.message(newReply.id) as Message.Assistant).cost)
        Unit
    }

    private fun flashPricing(): Pricing = assertNotNull(
        parsePricing(BASE_PRICING_JSON.replace("\"model-a\"", "\"deepseek-flash\"")),
    )

    private fun fixedAt(): Long = LocalDateTime.parse("2026-03-02T13:00")
        .atZone(ZoneId.of("Asia/Shanghai"))
        .toInstant()
        .toEpochMilli()

    private fun streamUsage(input: Int, output: Int): StreamUsage = StreamUsage(
        inputTokens = input,
        cacheCreationInputTokens = 0,
        cacheReadInputTokens = 0,
        outputTokens = output,
    )

    private fun costEvents(
        usage: StreamUsage,
        stop: StopReason = StopReason.END_TURN,
        text: String = "回答",
    ): List<StreamEvent> = listOf(
        StreamEvent.MessageStart(usage),
        StreamEvent.BlockStart(0, ContentBlock.Text("", emptyList())),
        StreamEvent.BlockDelta(0, Delta.Text(text)),
        StreamEvent.BlockStop(0),
        StreamEvent.MessageDelta(stop, null, usage),
        StreamEvent.MessageStop,
    )

    private fun costJson(): JsonObject = Json.parseToJsonElement(
        """
        {
          "tier": "peak",
          "lines": [
            { "kind": "cacheMiss", "unitPrice": 1, "tokens": 61, "amount": 0.000061 },
            { "kind": "cacheHit", "unitPrice": 0.02, "tokens": 0, "amount": 0 },
            { "kind": "output", "unitPrice": 4, "tokens": 40, "amount": 0.00016 }
          ],
          "amount": 0.000221,
          "contextPercent": 0
        }
        """.trimIndent(),
    ) as JsonObject

    private fun assertDecimal(expected: String, actual: BigDecimal) {
        assertEquals(
            0,
            actual.compareTo(BigDecimal(expected)),
            "期望 $expected，实际 $actual",
        )
    }
}
