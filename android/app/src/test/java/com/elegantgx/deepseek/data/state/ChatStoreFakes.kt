package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.files.UploadRequest
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.stream.ContentBlock
import com.elegantgx.deepseek.data.stream.Delta
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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

    // ---- 历史导入/导出：记录调用，导入用事务语义（先清空再写入） ----

    val imported = mutableListOf<List<SessionDoc>>()
    val deletedFiles = mutableListOf<String>()
    var deleteAllFilesCalls = 0
    val downloads = mutableMapOf<String, ByteArray>()
    var importError: Throwable? = null
    var importGate: CompletableDeferred<Unit>? = null
    val importStarted = CompletableDeferred<Unit>()

    override suspend fun importAll(sessions: List<SessionDoc>) {
        if (!importStarted.isCompleted) {
            importStarted.complete(Unit)
        }
        importGate?.await()
        importError?.let { throw it }
        imported += sessions
        docs.clear()
        sessions.forEach { docs[it.id] = it }
    }

    override suspend fun deleteFile(id: String) {
        deletedFiles += id
    }

    override suspend fun deleteAllFiles() {
        deleteAllFilesCalls += 1
    }

    override suspend fun downloadFile(id: String): ByteArray? = downloads[id]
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

    /** 按请求顺序各抛一个错（先于事件抛出）；用完即弃，用来模拟「第一发失败、重发成功」。 */
    val queue = mutableListOf<Throwable>()

    override fun stream(body: JsonObject): Flow<StreamEvent> = flow {
        bodies += body
        startGate?.await()
        queue.removeFirstOrNull()?.let { throw it }
        events.forEach { emit(it) }
        hold?.await()
        failure?.let { throw it }
    }
}

internal fun CoroutineScope.newStore(
    fake: ChatSessions,
    source: ReplySource = ReplySource { emptyFlow() },
    settings: MutableStateFlow<GenerationSettings> = MutableStateFlow(GenerationSettings()),
    ids: () -> String = { "id-${counter.incrementAndGet()}" },
    uploads: FileUploader = FakeUploads(),
    localFiles: LocalFiles = MemoryFiles(),
    stagingFiles: LocalFiles = MemoryFiles(),
): ChatStore = ChatStore(
    backend = fake,
    scope = this,
    replySource = source,
    settings = settings,
    ids = ids,
    uploads = uploads,
    localFiles = localFiles,
    stagingFiles = stagingFiles,
)

/** 可编排的上传：记录每次请求，可以让它失败，也可以把 id 改写成别的值。 */
internal class FakeUploads : FileUploader {

    val requests = mutableListOf<UploadRequest>()
    var failure: Throwable? = null

    /** 服务端给的 id；默认与本地 id 相同（服务端就是按这个 id 保存的）。 */
    var serverId: (UploadRequest) -> String = { it.id }

    override suspend fun upload(request: UploadRequest): String {
        requests += request
        failure?.let { throw it }
        return serverId(request)
    }
}

/** 内存版原件存储，替代网页端的 IndexedDB。 */
internal class MemoryFiles : LocalFiles {

    val saved = LinkedHashMap<String, ByteArray>()

    override suspend fun save(id: String, bytes: ByteArray) {
        saved[id] = bytes
    }

    override suspend fun load(id: String): ByteArray? = saved[id]

    override suspend fun delete(id: String) {
        saved.remove(id)
    }

    override suspend fun clear() {
        saved.clear()
    }
}

/** 默认开关的一次性快照；测试中途要改开关就直接传 `MutableStateFlow`。 */
internal fun settingsOf(value: GenerationSettings): MutableStateFlow<GenerationSettings> =
    MutableStateFlow(value)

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

/**
 * 线性会话（没有 `rootMessageId`）：老数据与 Web 建的部分会话都是这个形状。
 * 注意别用 [doc]——它显式写 `rootMessageId: null`，那是「空的分支树」，可见路径会是空的。
 */
internal fun linearDoc(id: String, messages: List<JsonElement>, title: String = id): SessionDoc =
    SessionDoc.from(
        buildJsonObject {
            put("id", id)
            put("title", title)
            put("createdAt", 1)
            put("updatedAt", 1)
            put("messages", JsonArray(messages))
        },
    )

/** 回放一段最常见的流：一个文本块、若干增量、可选标题，正常结束。 */
internal fun textEvents(
    vararg parts: String,
    title: String? = null,
    stop: StopReason = StopReason.END_TURN,
): List<StreamEvent> {
    val events = mutableListOf<StreamEvent>(
        StreamEvent.BlockStart(0, ContentBlock.Text("", emptyList())),
    )
    parts.forEach { events += StreamEvent.BlockDelta(0, Delta.Text(it)) }
    events += StreamEvent.BlockStop(0)
    events += StreamEvent.MessageDelta(stop, null, null, title)
    events += StreamEvent.MessageStop
    return events
}

/**
 * 测试里的「打字 + 发送」：先把文字放进当前会话的草稿再提交，与界面走同一条路径。
 * 带附件时等上传收尾——界面这时发送按钮还是灰的；上传失败就直接发不出去。
 */
internal suspend fun ChatStore.send(text: String, files: List<OutgoingFile> = emptyList()): Boolean {
    val target = state.value.activeId
    setDraftText(target, text)
    if (files.isNotEmpty()) {
        addDraftFiles(target, files)?.let { return false }
        awaitState {
            val uploads = getDraft(target).attachments.map { it.upload }
            uploads.all { it is DraftUpload.Done } || uploads.any { it is DraftUpload.Failed }
        }
    }
    return sendMessage(target)
}

/** 等到条件成立；流是异步的，断言前必须等它跑到。 */
internal suspend fun awaitCondition(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
    withTimeout(timeoutMs) {
        while (!predicate()) {
            delay(1)
        }
    }
}

/** 读 JSON 里的字符串（`content` 可能是对象/数组，调用方自己保证类型）。 */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

