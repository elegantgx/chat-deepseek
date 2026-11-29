package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 状态层测试共用的假后端与假流；时序闸门都做成 `CompletableDeferred`，由测试逐个放行。 */
internal class FakeSessions : ChatSessions {

    val docs = LinkedHashMap<String, SessionDoc>()

    /** 每次保存传进来的快照；`saves.size` 就是「写了几次」。 */
    val saves = mutableListOf<SessionDoc>()

    var listCalls = 0
    var getCalls = 0
    var renameCalls = 0
    var deleteCalls = 0

    var listError: Throwable? = null
    var saveError: Throwable? = null
    var deleteError: Throwable? = null

    /** 删除成功过（或正在删除）的 id：之后再有保存进来就是「删除后写回」。 */
    val deletedIds = mutableSetOf<String>()

    /** 删除之后仍然被保存的会话；正常应为空。 */
    val savedAfterDelete = mutableListOf<SessionDoc>()

    var getGate: CompletableDeferred<Unit>? = null
    var saveGate: CompletableDeferred<Unit>? = null
    var deleteGate: CompletableDeferred<Unit>? = null
    val deleteStarted = CompletableDeferred<Unit>()

    override suspend fun list(): List<ChatSummary> {
        listCalls += 1
        listError?.let { throw it }
        return docs.values.map { ChatSummary(it.id, it.title, it.createdAt, it.updatedAt) }
    }

    override suspend fun get(id: String): SessionDoc? {
        getCalls += 1
        // 先取快照再等闸门：模拟「请求发出后、数据回来前」被改名。
        val stored = docs[id]
        getGate?.await()
        return stored
    }

    override suspend fun save(doc: SessionDoc): Long {
        saves += doc
        if (doc.id in deletedIds) {
            savedAfterDelete += doc
        }
        saveGate?.await()
        saveError?.let { throw it }
        docs[doc.id] = doc
        return saves.size.toLong()
    }

    override suspend fun rename(id: String, title: String, now: Long): Boolean {
        renameCalls += 1
        val stored = docs[id] ?: return false
        docs[id] = stored.withTitle(title).withUpdatedAt(now)
        return true
    }

    override suspend fun delete(id: String) {
        deleteCalls += 1
        deleteStarted.complete(Unit)
        deleteGate?.await()
        deleteError?.let { throw it }
        deletedIds += id
        docs.remove(id)
    }
}

/** 可编排的假流：先等闸门、再按顺序发事件，最后可以挂住（测停止）或抛错。 */
internal class FakeReplySource : ReplySource {

    /** 每次请求的请求体；顺序与发送顺序一致。 */
    val bodies = mutableListOf<JsonObject>()

    var events: List<StreamEvent> = emptyList()
    var failure: Throwable? = null

    /** 收集开始前等待：让测试先看到「占位回复已挂上、请求还没发」的中间态。 */
    var startGate: CompletableDeferred<Unit>? = null

    /** 事件发完后挂住不结束：用来测停止与删除。 */
    var hold: CompletableDeferred<Unit>? = null

    override fun stream(body: JsonObject): Flow<StreamEvent> = flow {
        bodies += body
        startGate?.await()
        events.forEach { emit(it) }
        hold?.await()
        failure?.let { throw it }
    }
}

internal fun CoroutineScope.newStore(
    fake: ChatSessions,
    source: ReplySource = ReplySource { emptyFlow() },
    settings: GenerationSettings = GenerationSettings(),
    ids: () -> String = { "id-${counter.incrementAndGet()}" },
): ChatStore = ChatStore(
    backend = fake,
    scope = this,
    replySource = source,
    settings = kotlinx.coroutines.flow.MutableStateFlow(settings),
    ids = ids,
)

private val counter = java.util.concurrent.atomic.AtomicInteger()

/** 等到状态满足条件；流是异步的，断言前必须等它跑到。 */
internal suspend fun ChatStore.awaitState(
    timeoutMs: Long = 5_000,
    predicate: (ChatState) -> Boolean,
) {
    withTimeout(timeoutMs) {
        while (!predicate(state.value)) {
            delay(1)
        }
    }
}

internal fun doc(
    id: String,
    title: String = id,
    updatedAt: Long = 1,
    messages: List<JsonElement> = emptyList(),
): SessionDoc = SessionDoc.from(
    buildJsonObject {
        put("id", id)
        put("title", title)
        put("createdAt", 1)
        put("updatedAt", updatedAt)
        put("messages", JsonArray(messages))
        put("rootMessageId", JsonNull)
    },
)
