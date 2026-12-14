package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.chat.ImportSessionsPayload
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.files.UploadRequest
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.chat.SessionDoc
import com.elegantgx.deepseek.data.pricing.Pricing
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File

internal class FakeSessions : ChatSessions {

    val docs = LinkedHashMap<String, SessionDoc>()

        val saves = mutableListOf<SessionDoc>()

    var listCalls = 0
    var getCalls = 0
    var renameCalls = 0
    var deleteCalls = 0

    var listError: Throwable? = null
    var saveError: Throwable? = null
    var deleteError: Throwable? = null

        val deletedIds = mutableSetOf<String>()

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
    var importError: Throwable? = null
    var importGate: CompletableDeferred<Unit>? = null
    val importStarted = CompletableDeferred<Unit>()

    override suspend fun importAll(payload: ImportSessionsPayload) {
        if (!importStarted.isCompleted) {
            importStarted.complete(Unit)
        }
        importGate?.await()
        importError?.let { throw it }
        // 走真实 payload 的写出口：字节数与 byteLength 必须一致，fake 也顺手钉住这个契约。
        val bytes = ByteArrayOutputStream().also { payload.writeTo(it) }.toByteArray()
        require(bytes.size.toLong() == payload.byteLength) {
            "payload.byteLength=${payload.byteLength} 与实际字节 ${bytes.size} 不一致"
        }
        val sessions = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8))
            .jsonObject["sessions"]!!
            .jsonArray
            .map { SessionDoc.from(it.jsonObject) }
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

    override suspend fun downloadFile(id: String): ByteArray? = null
}

internal class FakeReplySource : ReplySource {

        val bodies = mutableListOf<JsonObject>()

    var events: List<StreamEvent> = emptyList()
    var failure: Throwable? = null

        var startGate: CompletableDeferred<Unit>? = null

        var hold: CompletableDeferred<Unit>? = null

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
    stagingDir: File? = null,
    exportDir: File? = null,
    pricing: StateFlow<Pricing?> = MutableStateFlow<Pricing?>(null),
    clock: () -> Long = System::currentTimeMillis,
): ChatStore = ChatStore(
    backend = fake,
    scope = this,
    clock = clock,
    replySource = source,
    settings = settings,
    ids = ids,
    uploads = uploads,
    localFiles = localFiles,
    stagingFiles = stagingFiles,
    stagingDir = stagingDir,
    exportDir = exportDir,
    pricing = pricing,
)

internal class FakeUploads : FileUploader {

    val requests = mutableListOf<UploadRequest>()
    var failure: Throwable? = null

        var serverId: (UploadRequest) -> String = { it.id }

    override suspend fun upload(request: UploadRequest): String {
        requests += request
        failure?.let { throw it }
        return serverId(request)
    }
}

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

internal fun settingsOf(value: GenerationSettings): MutableStateFlow<GenerationSettings> =
    MutableStateFlow(value)

private val counter = java.util.concurrent.atomic.AtomicInteger()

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

internal suspend fun awaitCondition(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
    withTimeout(timeoutMs) {
        while (!predicate()) {
            delay(1)
        }
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
