package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.files.FileUploader
import com.elegantgx.deepseek.data.files.LocalFiles
import com.elegantgx.deepseek.data.files.OutgoingFile
import com.elegantgx.deepseek.data.files.UploadRequest
import com.elegantgx.deepseek.data.files.uploadPurpose
import com.elegantgx.deepseek.data.history.ExportedArchive
import com.elegantgx.deepseek.data.history.HistoryStaging
import com.elegantgx.deepseek.data.history.ImportProgress
import com.elegantgx.deepseek.data.history.ZipSource
import com.elegantgx.deepseek.data.history.checkArchiveFormat
import com.elegantgx.deepseek.data.history.FIXED_TEXT_RESOLVER
import com.elegantgx.deepseek.data.history.ResolveText
import com.elegantgx.deepseek.data.history.exportArchive
import com.elegantgx.deepseek.data.history.exportFileName
import com.elegantgx.deepseek.data.history.importArchive
import com.elegantgx.deepseek.data.model.Attachment
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyError
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.net.ApiException
import com.elegantgx.deepseek.data.net.extractFileIds
import com.elegantgx.deepseek.data.net.fileErrorCode
import com.elegantgx.deepseek.data.net.isRetryableUploadError
import com.elegantgx.deepseek.data.pricing.Pricing
import com.elegantgx.deepseek.data.pricing.UsageCostCalculator
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.reply.LatestReminder
import com.elegantgx.deepseek.data.reply.MODEL
import com.elegantgx.deepseek.data.reply.ReplySource
import com.elegantgx.deepseek.data.reply.applyEvent
import com.elegantgx.deepseek.data.reply.canContinueReply
import com.elegantgx.deepseek.data.reply.contextRounds
import com.elegantgx.deepseek.data.reply.generationBody
import com.elegantgx.deepseek.data.reply.settleReply
import com.elegantgx.deepseek.data.reply.toRequestMessages
import com.elegantgx.deepseek.data.stream.StopReason
import com.elegantgx.deepseek.data.stream.StreamEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 会话状态层，对应 `src/services/chat/store.ts` 的「会话列表 / 打开 / 改名 / 删除 / 落盘」
 * 与「发送 + 流式生成」。
 *
 * 关键约束：保存链按会话串行；删除期间不再写回；生成中的回复只改内存（开始与收尾各落盘一次）；
 * 重新生成/编辑提问走 `appendBranch`，切版本只改选中位；草稿（`Drafts.kt`）也归这里管。
 *
 * 与 Web 的差异只有两处：改名失败会进 `sessionSaveErrors`（Web 只写控制台）；删除前等的是
 * 「保存链」而不是动画帧。草稿并进同一个快照，界面只需要订阅一个 `StateFlow`。
 */
class ChatStore(
    private val backend: ChatSessions,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 发一个生成请求；生产实现是 `ApiClient::streamMessage`。 */
    private val replySource: ReplySource,
    /**
     * 深度思考 / 智能搜索 / 语言开关。由设置层推进来而不是在这里发请求：
     * 发送路径必须像 Web 一样同步拿到开关，网络失败留到流本身去暴露。
     */
    private val settings: StateFlow<GenerationSettings> = MutableStateFlow(GenerationSettings()),
    /** 消息与会话 id 的生成器；测试固定它才能断言顺序。 */
    private val ids: () -> String = { UUID.randomUUID().toString() },
    /** 附件上传；生产实现是包了上传前缩放的 `ScalingFileUploader(ApiClient::uploadFile)`。 */
    private val uploads: FileUploader,
    /** 待补传的原件（对标网页端的 IndexedDB）；导入的、只有元数据的附件不在这里。 */
    private val localFiles: LocalFiles,
    /** 导入暂存的落盘位置（独立目录）：失败的导入只清这里，正式原件不受影响。 */
    private val stagingFiles: LocalFiles,
    /**
     * 导入暂存里会话 JSON 的目录；null 表示全内存（JVM 单测没有真实目录）。
     * 生产环境由 `ChatRuntime` 传 `.cache` 之外的 App 私有目录，逐会话落盘避免 OOM。
     */
    private val stagingDir: File? = null,
    /**
     * 导出归档的临时目录；null 表示收进内存（JVM 单测）。生产环境用 App 私有 cache，
     * 大历史先落盘、界面再拷到用户选的位置，不在内存里攒整份 ZIP。
     */
    private val exportDir: File? = null,
    /**
     * 当前连接的价目快照。由 `ChatRuntime` 为每条连接单独创建，随连接一起丢弃，
     * 换服务器后旧连接不会读到新连接的价目；只在回合收尾计算新费用时读取。
     * 默认 null 让单测与「价目未加载」走同一条路径：算不出费用就不写。
     */
    private val pricing: StateFlow<Pricing?> = MutableStateFlow<Pricing?>(null),
) {

    /** 保留最近打开的详情；当前会话与尚未成功保存、正在删除的会话不淘汰。 */
    private val mutable = MutableStateFlow(ChatState())

    val state: StateFlow<ChatState> = mutable.asStateFlow()

    private val initLock = Mutex()

    /** 缓存淘汰用的访问顺序；不用 `LinkedHashMap` 是因为读取会并发发生。 */
    private val access = ConcurrentHashMap<String, Long>()
    private val accessSequence = AtomicLong()

    /** 已修改但还没成功落盘的会话；保存失败时保留，重试成功才释放。 */
    private val unsaved = ConcurrentHashMap.newKeySet<String>()

    /** 正在删除的会话：期间不再写回，避免「删除后又被存回去」。 */
    private val deleting = ConcurrentHashMap.newKeySet<String>()

    /** 每个会话一条保存链：新保存排在旧保存之后，保证后写的快照最后落地。 */
    private val saveJobs = ConcurrentHashMap<String, Job>()

    /** 正在生成的会话：一条流一个句柄，界面点「停止」时从这里拿。 */
    private val streams = ConcurrentHashMap<String, StreamHandle>()

    /** 同一会话合并并发读取。 */
    private val loads = ConcurrentHashMap<String, Job>()

    /** 刚选中、还没来得及落盘的原件；[ensureServerId] 会先存一份再上传。 */
    private val pendingSources = ConcurrentHashMap<String, ByteArray>()

    /** 草稿附件的上传任务：移除草稿、删除会话或整库替换时从这里取消。 */
    private val draftUploads = ConcurrentHashMap<String, Job>()

    /** 同时上传的附件数上限（`attachments.ts` 的 `MAX_CONCURRENT`），排队顺序按选中顺序。 */
    private val uploadSlots = Semaphore(MAX_CONCURRENT_UPLOADS)

    /** 导入暂存（对标 `db.ts` 的模块级 staging）。 */
    private val staging = HistoryStaging(stagingFiles, ids, stagingDir)

    /** 导入、导出、清空串行：否则导出读到一半被清空，或两次替换互相交错。 */
    private val historyQueue = Mutex()

    /**
     * 历史代次：替换历史时 +1，让在途的读取与保存知道「自己读/写的是旧历史」。
     * 少了它，一个慢的 `GET /chats/{id}` 会在导入之后把旧会话塞回缓存。
     */
    @Volatile
    private var historyEpoch: Long = 0

    fun session(id: String): ChatSession? = mutable.value.sessionCache[id]

    /**
     * 加载会话列表（`initChat`）：成功后 `ready=true`；失败只置 `initError`，允许再调一次重试。
     * 并发调用会等同一个锁，不会重复拉列表。
     */
    suspend fun init() {
        if (mutable.value.ready) {
            return
        }
        initLock.withLock {
            if (mutable.value.ready) {
                return
            }
            val epoch = historyEpoch
            mutable.update { it.copy(initError = false) }
            try {
                val summaries = backend.list()
                // 列表读回来时历史可能已经被整库替换：旧结果不能再盖上去。
                if (epoch == historyEpoch) {
                    mutable.update { it.copy(ready = true, sessions = sortSessions(summaries)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (epoch == historyEpoch) {
                    mutable.update { it.copy(initError = true) }
                }
            }
        }
    }

    /** 回到欢迎页；当前会话不淘汰。 */
    fun newChat() {
        if (mutable.value.importingHistory) {
            return
        }
        mutable.update { it.copy(activeId = null) }
        trimSessionCache()
    }

    fun selectSession(id: String) {
        if (mutable.value.importingHistory || mutable.value.sessions.none { it.id == id }) {
            return
        }
        touch(id)
        mutable.update { it.copy(activeId = id) }
        ensureSessionLoaded(id)
        trimSessionCache()
    }

    /**
     * 提交指定会话的最新草稿（`sendMessage`）：欢迎页先建会话，再把「提问 + 占位回复」挂到
     * 当前路径并开始生成。返回 false 表示未加载完/内容为空/附件没传完/会话正被删除或生成中；
     * 与 Web 一样**不排队**。
     */
    fun sendMessage(target: String?): Boolean {
        if (!mutable.value.ready || mutable.value.importingHistory) {
            return false
        }
        // 与界面按钮同一判据：有内容，且附件全部上传成功。
        val prepared = getDraft(target).prepare() ?: return false
        if (
            target != null &&
            (
                target in deleting ||
                    streams.containsKey(target) ||
                    !mutable.value.sessionCache.containsKey(target)
                )
        ) {
            return false
        }
        val now = clock()
        val sessionId = target ?: createSession(now)
        val current = mutable.value.sessionCache[sessionId] ?: return false
        val history = current.visibleMessages
        // 草稿在上传阶段就拿到了 serverId，原件这时还没落盘：先记在内存里，
        // 等这次请求真正用到附件时（[ensureServerId]）再写一份到本地。
        for (file in prepared.files) {
            pendingSources[file.id] = file.file.bytes
        }
        val question = Message.user(
            id = ids(),
            content = prepared.text,
            createdAt = now,
            // 草稿附件在上传阶段经过 ScalingFileUploader：图片超长边的已等比缩小、EXIF 方向
            // 已摆正，所以这里写 `isImage` 是事实（与 `store.ts` 的 `imageSizeChecked: isImage`
            // 对齐）。写 false 会让 Web 端以后把这张图当「没检查过」再补一次。
            files = prepared.files.map { file ->
                Attachment.of(
                    id = file.id,
                    serverId = file.serverId,
                    name = file.file.name,
                    size = file.file.size,
                    isImage = file.file.isImage,
                    mimeType = file.file.mimeType,
                    imageSizeChecked = file.file.isImage,
                )
            },
        )
        val reply = createReply(now)
        updateSession(sessionId) { session ->
            session.appendBranch(history.lastOrNull()?.id, listOf(question, reply)).withUpdatedAt(now)
        }
        persist(sessionId)
        // 原件与 serverId 已经交给会话，附件不能再被草稿当成「未发送」删掉。
        clearSentDraft(target)
        startStream(sessionId, reply, history, question)
        return true
    }

    /** 当前草稿；没有就是空草稿（`drafts.ts` 的 `getDraft`）。 */
    fun getDraft(target: String?): Draft = mutable.value.drafts[target] ?: Draft()

    /** 改文字。空草稿不占位子：清空后这个键就从表里消失。 */
    fun setDraftText(target: String?, text: String) {
        updateDraft(target) { it.copy(text = text) }
    }

    /**
     * 选中文件（`addDraftFiles`）：先整批校验，通过后加进草稿并**立刻**开始上传，
     * 用户还在打字时附件已经传完了。返回 null 表示已加入；否则是拒绝原因，草稿不动。
     */
    fun addDraftFiles(target: String?, files: List<OutgoingFile>): DraftError? {
        if (files.isEmpty()) {
            return null
        }
        val current = getDraft(target)
        validateDraftFiles(files, current.attachments.size)?.let { return it }
        // 附件 id 用调用方给的（就是服务端保存原件用的那个），不再另生成一个。
        val added = files.map { DraftAttachment(id = it.id, file = it) }
        updateDraft(target) { it.copy(attachments = it.attachments + added) }
        added.forEach { startDraftUpload(target, it) }
        return null
    }

    /** 上传失败后重试某张草稿附件（`retryDraftAttachment`）。 */
    fun retryDraftAttachment(target: String?, attachmentId: String) {
        val attachment = getDraft(target).attachments.firstOrNull { it.id == attachmentId } ?: return
        if (attachment.upload is DraftUpload.Uploading) {
            return
        }
        setDraftUpload(target, attachmentId, DraftUpload.Uploading)
        startDraftUpload(target, attachment)
    }

    /**
     * 移除一张草稿附件（`removeDraftAttachment`）：取消还没传完的上传；已经传成功的，
     * 连同服务端原件一起删掉——否则草稿删了、附件永远留在服务端。
     */
    fun removeDraftAttachment(target: String?, attachmentId: String) {
        val attachment = getDraft(target).attachments.firstOrNull { it.id == attachmentId } ?: return
        discardDraftUpload(attachment)
        updateDraft(target) { draft ->
            draft.copy(attachments = draft.attachments.filterNot { it.id == attachmentId })
        }
    }

    private fun startDraftUpload(target: String?, attachment: DraftAttachment) {
        draftUploads.remove(attachment.id)?.cancel()
        val job = scope.launch {
            val result = runCatching {
                uploadSlots.withPermit {
                    uploads.upload(
                        UploadRequest(
                            id = attachment.id,
                            name = attachment.file.name,
                            isImage = attachment.file.isImage,
                            mimeType = attachment.file.mimeType,
                            purpose = uploadPurpose(attachment.file.name, attachment.file.isImage),
                            bytes = attachment.file.bytes,
                        ),
                    )
                }
            }
            result.fold(
                onSuccess = { serverId ->
                    setDraftUpload(target, attachment.id, DraftUpload.Done(serverId))
                },
                onFailure = { error ->
                    // 取消是「用户把附件删了」，不是失败：状态已经跟着草稿一起没了。
                    if (error is CancellationException) {
                        throw error
                    }
                    setDraftUpload(
                        target,
                        attachment.id,
                        DraftUpload.Failed(
                            retryable = (error as? ApiException)
                                ?.let(::isRetryableUploadError)
                                ?: true,
                        ),
                    )
                },
            )
        }
        draftUploads[attachment.id] = job
        job.invokeOnCompletion { draftUploads.remove(attachment.id, job) }
    }

    /**
     * 取消上传；传成功过的顺手删掉服务端原件（`drafts.ts` 的 `discardUpload`）。
     * 删原件是尽力而为：失败也就留一个没人引用的附件，不该挡住用户的动作。
     */
    private fun discardDraftUpload(attachment: DraftAttachment) {
        draftUploads.remove(attachment.id)?.cancel()
        if (attachment.upload is DraftUpload.Done) {
            scope.launch { runCatching { backend.deleteFile(attachment.id) } }
        }
    }

    private fun setDraftUpload(target: String?, attachmentId: String, upload: DraftUpload) {
        updateDraft(target) { draft ->
            if (draft.attachments.none { it.id == attachmentId }) {
                draft
            } else {
                draft.copy(
                    attachments = draft.attachments.map { attachment ->
                        if (attachment.id == attachmentId) {
                            attachment.copy(upload = upload)
                        } else {
                            attachment
                        }
                    },
                )
            }
        }
    }

    /** 写一个键的草稿；结果为空就把这个键删掉，与 `drafts.ts` 的 `updateDraft` 一致。 */
    private fun updateDraft(target: String?, update: (Draft) -> Draft) {
        mutable.update { state ->
            val draft = update(state.drafts[target] ?: Draft())
            state.copy(
                drafts = if (draft.isEmpty) {
                    state.drafts - target
                } else {
                    state.drafts + (target to draft)
                },
            )
        }
    }

    /** 发送成功：文字与附件已交给会话，只清空键，**不**删服务端原件。 */
    private fun clearSentDraft(target: String?) {
        updateDraft(target) { Draft() }
    }

    /** 释放一个键上的草稿（删除会话、整库替换历史时用）。 */
    private fun clearDraft(target: String?) {
        getDraft(target).attachments.forEach(::discardDraftUpload)
        updateDraft(target) { Draft() }
    }

    private fun clearAllDrafts() {
        mutable.value.drafts.values.forEach { draft ->
            draft.attachments.forEach(::discardDraftUpload)
        }
        mutable.update { it.copy(drafts = emptyMap()) }
    }

    /**
     * 重新生成（`regenerateReply`）：在原问题下挂一条**兄弟**回复，旧回答与后续对话不动。
     * 与 Web 一致：新回复按**当前**开关生成，系统信息快照也重新取。
     */
    /** 这个会话现在能不能改：历史替换期间一律不行（写入会落到即将被替换掉的旧记录上）。 */
    private fun blocked(sessionId: String): Boolean =
        mutable.value.importingHistory || sessionId in deleting || streams.containsKey(sessionId)

    fun regenerateReply(sessionId: String, messageId: String? = null): Boolean {
        if (blocked(sessionId)) {
            return false
        }
        val session = mutable.value.sessionCache[sessionId] ?: return false
        val path = session.visibleMessages
        val index = if (messageId == null) path.lastIndex else path.indexOfFirst { it.id == messageId }
        if (index < 1) {
            return false
        }
        val question = path[index - 1]
        // 同上一条必须真是回答：否则会往提问下面挂第二条提问，树就断了。
        if (question !is Message.User || path[index] !is Message.Assistant) {
            return false
        }
        val now = clock()
        val reply = createReply(now)
        updateSession(sessionId) { current ->
            current.appendBranch(question.id, listOf(reply)).withUpdatedAt(now)
        }
        persist(sessionId)
        startStream(sessionId, reply, path.subList(0, index - 1), question)
        return true
    }

    /**
     * 编辑提问（`editMessage`）：在**原地**换一条新的提问，旧提问连同它下面的回答与后续对话
     * 全部保留。新提问挂在「旧提问的父节点」下并复制附件（附件属于服务端文件，不能因为改字丢掉）；
     * 只有文字、没有附件的提问不允许被清空。
     */
    fun editMessage(sessionId: String, messageId: String, content: String): Boolean {
        if (blocked(sessionId)) {
            return false
        }
        val session = mutable.value.sessionCache[sessionId] ?: return false
        val path = session.visibleMessages
        val index = path.indexOfFirst { it.id == messageId }
        if (index < 0) {
            return false
        }
        val previous = path[index] as? Message.User ?: return false
        val text = content.trim()
        if (text.isEmpty() && previous.files.isEmpty()) {
            return false
        }
        val now = clock()
        val question = Message.user(ids(), text, now, files = previous.files)
        val reply = createReply(now)
        updateSession(sessionId) { current ->
            current
                .appendBranch(path.getOrNull(index - 1)?.id, listOf(question, reply))
                .withUpdatedAt(now)
        }
        persist(sessionId)
        // 上下文取到被编辑的那条**之前**为止：既不重复带旧提问，也不带旧提问的回答。
        startStream(sessionId, reply, path.subList(0, index), question)
        return true
    }

    /**
     * 切换版本（`selectMessageVersion`）：只改「选中的下一条」，消息内容不动；只允许切当前路径上
     * 某条消息的兄弟（`branches.ts` 规则）。与 Web 一样不碰 `updatedAt`。
     */
    fun selectMessageVersion(sessionId: String, messageId: String): Boolean {
        if (blocked(sessionId)) {
            return false
        }
        val session = mutable.value.sessionCache[sessionId] ?: return false
        if (session.selectVersion(messageId) === session) {
            return false
        }
        updateSession(sessionId) { it.selectVersion(messageId) }
        persist(sessionId)
        return true
    }

    /**
     * 续写（`continueReply`）：把被停止/截断的最后一条回答接着写完。不新建消息，只把**同一条**
     * 回复重新置为 `pending`，原回答当 prefill 一起发，快照与开关沿用原回复。
     */
    fun continueReply(sessionId: String, messageId: String): Boolean {
        if (blocked(sessionId)) {
            return false
        }
        val session = mutable.value.sessionCache[sessionId] ?: return false
        val path = session.visibleMessages
        val previous = path.lastOrNull() as? Message.Assistant ?: return false
        // 只能续写路径上最后一条：中间那些后面已经有对话，接上去会串轮次。
        if (previous.id != messageId || !canContinueReply(previous)) {
            return false
        }
        val question = path.getOrNull(path.size - 2) as? Message.User ?: return false
        val config = settings.value
        val now = clock()
        val reply = previous
            .withModel(previous.model ?: MODEL)
            .withThinking(previous.thinking ?: config.thinking)
            .withSearch(previous.search ?: config.search)
            .withStatus(ReplyStatus.PENDING)
            .withStopReason(null)
            .withStopDetails(null)
            .withError(null)
        updateReply(sessionId, reply)
        updateSession(sessionId) { it.withUpdatedAt(now) }
        persist(sessionId)
        startStream(sessionId, reply, path.subList(0, path.size - 2), question, prefix = previous)
        return true
    }

    /** 停止生成（`stopReply`）：回复按 `stopped` 收尾。没有在生成时什么都不做。 */
    fun stopReply(sessionId: String) {
        val handle = streams[sessionId] ?: return
        // 先立旗再取消：取消与「作用域整体退出」走同一个 catch，靠旗标区分。
        handle.stopped = true
        // 还没真正开跑时不能 cancel：取消一个未启动的协程会让协程体一行都不执行，
        // 收尾与「从 streaming 集合里摘掉」就都丢了。交给协程体自己看旗标跳过。
        if (handle.started) {
            handle.job.cancel()
        }
    }

    /**
     * 打开会话的详情（`ensureSessionLoaded`）：已缓存直接返回；并发读取合并成一次。
     *
     * 返回可等待的 [Job]：界面可以不管它，测试与被删除后的恢复路径需要等它结束。
     */
    fun ensureSessionLoaded(id: String): Job {
        if (mutable.value.sessionCache.containsKey(id)) {
            return Job().apply { complete() }
        }
        loads[id]?.let { return it }
        val epoch = historyEpoch
        mutable.update { it.copy(sessionLoadErrors = it.sessionLoadErrors - id) }

        lateinit var job: Job
        // LAZY 是为了先登记到 loads 再开跑：否则作业可能抢在登记前检查自己是不是当前那一次。
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val stored = backend.get(id)
                if (epoch != historyEpoch || loads[id] !== job) {
                    return@launch
                }
                val summary = mutable.value.sessions.firstOrNull { it.id == id } ?: return@launch
                checkNotNull(stored) { "会话 $id 在服务端不见了" }
                // 与 Web 一致：打开时把线性消息规范成分支树，遗留的生成中回复按已停止收尾。
                val settled = settleInterrupted(ChatSession.from(stored).normalized())
                // 读取期间可能已在列表改名，保留最新元数据，不能让旧读取覆盖它。
                val session = withSummary(settled, summary)
                if (epoch != historyEpoch || id in deleting) {
                    return@launch
                }
                touch(id)
                mutable.update { it.copy(sessionCache = it.sessionCache + (id to session)) }
                if (session.json != stored.json) {
                    persist(id)
                }
                trimSessionCache()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (epoch == historyEpoch && loads[id] === job) {
                    mutable.update { it.copy(sessionLoadErrors = it.sessionLoadErrors + id) }
                }
            } finally {
                if (loads[id] === job) {
                    loads.remove(id)
                }
            }
        }
        loads[id] = job
        job.start()
        return job
    }

    /**
     * 改名：已打开的会话改本地快照再落盘（整包保存）；未打开的直接改服务端一条记录，
     * 不动消息。两条路径都作废本轮自动标题——用户起的名字不能被后来到的服务端标题覆盖。
     */
    fun renameSession(id: String, title: String) {
        if (mutable.value.importingHistory || id in deleting) {
            return
        }
        // Web 直接 abort 掉标题请求；这里只让后续到达的标题不再被采用，生成本身继续。
        streams[id]?.autoTitle = false
        if (mutable.value.sessionCache.containsKey(id)) {
            updateSession(id) { it.withTitle(title) }
            persist(id)
            return
        }
        mutable.update { state ->
            state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(title = title) else it })
        }
        launchWrite(id) {
            try {
                backend.rename(id, title, clock())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Web 只写控制台；这里让界面能提示「改名没保存上」，失败仍可重试。
                mutable.update { it.copy(sessionSaveErrors = it.sessionSaveErrors + id) }
            }
        }
    }

    /**
     * 永久删除会话：先停生成、等在途保存收尾，再删服务端记录，最后清掉列表/缓存/错误标记。
     * 删除失败时保留会话并重新保存（生成中的内容不能跟着丢）。
     */
    suspend fun removeSession(id: String): Boolean {
        if (mutable.value.importingHistory || id in deleting) {
            return false
        }
        deleting += id
        val epoch = historyEpoch
        // 先停生成再等一下：否则收尾保存会和删除赛跑，删掉之后又被写回来。
        stopReply(id)
        try {
            awaitIdle(id)
            // 期间历史被整库替换：这个会话已经不存在了，不能再按 id 删一次。
            if (epoch != historyEpoch) {
                return false
            }
            // 先记下这个会话用到的原件：删完服务端记录，本地那几份字节就没有归属了。
            // 详情不在内存里时补读一次——列表里删老会话是最常见的情形，跳过等于永远不清。
            val originals = runCatching {
                val cached = mutable.value.sessionCache[id]
                if (cached != null) {
                    attachmentIdsOf(cached)
                } else {
                    backend.get(id)?.let { attachmentIdsOf(ChatSession.from(it)) }.orEmpty()
                }
            }.getOrDefault(emptySet())
            backend.delete(id)
            if (epoch != historyEpoch) {
                return true
            }
            loads.remove(id)
            access.remove(id)
            unsaved.remove(id)
            // 会话没了，它那份没发出去的草稿也没地方可去；传成功的附件一并删掉。
            clearDraft(id)
            mutable.update { state ->
                state.copy(
                    sessions = state.sessions.filterNot { it.id == id },
                    sessionCache = state.sessionCache - id,
                    sessionLoadErrors = state.sessionLoadErrors - id,
                    sessionSaveErrors = state.sessionSaveErrors - id,
                    activeId = if (state.activeId == id) null else state.activeId,
                )
            }
            deleteLocalOriginals(originals)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return false
        } finally {
            deleting -= id
            // 删除失败时保留会话，并把停止生成后的最新状态存回去。
            // 整库替换期间不能写：旧会话很快会被删掉，写回去只会制造一次必然失败的 PUT。
            if (mutable.value.sessionCache.containsKey(id)) {
                if (mutable.value.importingHistory) {
                    unsaved += id
                } else {
                    persist(id)
                }
            }
        }
    }

    /** 保存失败的会话重新落盘（界面上的「重试保存」）。 */
    fun retrySaveSessions() {
        if (mutable.value.importingHistory) {
            return
        }
        unsaved.forEach(::persist)
    }

    /**
     * 等本会话（或全部会话）在途的生成与保存结束。测试、「离开页面」和删除前的收尾用；
     * 界面正常交互不需要等，保存失败会体现在 [ChatState.sessionSaveErrors] 里。
     */
    suspend fun awaitIdle(sessionId: String? = null) {
        while (true) {
            val pending = if (sessionId == null) {
                saveJobs.values.toList() + streams.values.map { it.job }
            } else {
                listOfNotNull(saveJobs[sessionId], streams[sessionId]?.job)
            }
            if (pending.isEmpty()) {
                return
            }
            pending.forEach { it.join() }
        }
    }

    /**
     * 整库替换历史（`replaceHistory`）：先让 `write` 把内容演进暂存，成功后原子替换；写入为空
     * 就是「清空全部」。期间停止生成并禁止修改；失败时清暂存、旧数据不动。在途读写靠
     * [historyEpoch] 作废。返回替换后的会话数。
     */
    suspend fun replaceHistory(write: suspend () -> Unit): Int {
        check(!mutable.value.importingHistory) { "历史替换已在进行" }
        mutable.update { it.copy(importingHistory = true) }
        try {
            for (id in streams.keys.toList()) {
                stopReply(id)
            }
            // 已开始的单条删除先收尾：否则替换失败后列表里会残留已被删除的记录。
            while (deleting.isNotEmpty()) {
                delay(DELETION_POLL_MILLIS)
            }
            historyEpoch += 1
            loads.clear()
            // 停流后的收尾保存也要等：它可能落在替换之后，把旧会话写回去。
            awaitIdle()
            staging.reset()
            val summaries = try {
                write()
                commitStaging()
            } catch (e: Throwable) {
                runCatching { staging.reset() }
                throw e
            }
            access.clear()
            unsaved.clear()
            pendingSources.clear()
            // 旧历史整库换成新的，挂在旧会话上的草稿（和刚传上去的附件）全都失去归属。
            clearAllDrafts()
            // 本地原件同理：旧会话一件不剩，这些字节再没有归属；导入进来的附件原件在暂存区，
            // 不在这里（下一次补传会退化成从服务端重下）。
            runCatching { localFiles.clear() }
            mutable.update { state ->
                state.copy(
                    ready = true,
                    initError = false,
                    sessions = sortSessions(summaries),
                    sessionCache = emptyMap(),
                    sessionLoadErrors = emptySet(),
                    sessionSaveErrors = emptySet(),
                    activeId = null,
                )
            }
            return summaries.size
        } finally {
            mutable.update { it.copy(importingHistory = false) }
            retrySaveSessions()
            val active = mutable.value.activeId
            // 替换失败时恢复被取消的详情读取，原记录继续可用。
            if (active != null) {
                ensureSessionLoaded(active)
            } else if (!mutable.value.ready) {
                init()
            }
        }
    }

    /**
     * 导入历史（`importHistory`）：先只读 manifest 校验格式与版本，不合格时**不打断**正在生成的
     * 回答；通过后才锁写、清暂存、流式解析并替换。返回导入的会话数。
     */
    suspend fun importHistory(source: ZipSource, onProgress: ImportProgress? = null): Int =
        historyQueue.withLock {
            checkArchiveFormat(source)
            replaceHistory { importArchive(source, staging, onProgress) }
        }

    /**
     * 导出全部会话为归档（`exportHistory`）。列表摘要取导出**开始时**的快照；会话逐个读、
     * 逐个写进 ZIP，不在这里攒一个 `List<ChatSession>`——几百 MiB 的历史会直接 OOM。
     * 读取期间会话被删（读不到）时整次失败——导出半份历史比报错更糟。
     */
    suspend fun exportHistory(
        resolve: ResolveText = FIXED_TEXT_RESOLVER,
    ): ExportedArchive = historyQueue.withLock {
        val snapshot = mutable.value
        val summaries = snapshot.sessions.toList()
        val byId = summaries.associateBy { it.id }
        val load: suspend (String) -> ChatSession = { id ->
            val summary = byId[id] ?: throw IllegalStateException("导出期间会话消失了：$id")
            val cached = snapshot.sessionCache[id]
            (cached ?: backend.get(id)?.let(ChatSession::from)
                ?: throw IllegalStateException("导出期间会话消失了：$id"))
                // 归档标题与开始时的列表保持一致（详情读取期间可能被改名）。
                .withTitle(summary.title)
                .withCreatedAt(summary.createdAt)
                .withUpdatedAt(summary.updatedAt)
        }
        val name = exportFileName()
        val sessionIds = summaries.map { it.id }
        val directory = exportDir
        if (directory == null) {
            val output = java.io.ByteArrayOutputStream()
            exportArchive(output, sessionIds, load, resolve, ::loadOriginal)
            return@withLock ExportedArchive(name, output.toByteArray())
        }
        directory.mkdirs()
        val file = File(directory, "export-${UUID.randomUUID()}.zip")
        try {
            java.io.FileOutputStream(file).use { output ->
                exportArchive(output, sessionIds, load, resolve, ::loadOriginal)
            }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        ExportedArchive(name, file)
    }

    /** 清空全部历史（`backup.ts` 的 `clearHistory`）：以空写入走同一条替换路径。 */
    suspend fun clearHistory() {
        historyQueue.withLock {
            replaceHistory { }
        }
    }

    /** 附件原件优先用本地那份（就是当初上传的字节），没有再问服务端要。 */
    private suspend fun loadOriginal(file: Attachment): ByteArray? =
        localFiles.load(file.id) ?: backend.downloadFile(file.id)

    /** 一份会话里所有用户消息引用的附件 id（含未选中的分支：整棵消息树都会被删掉）。 */
    private fun attachmentIdsOf(session: ChatSession): Set<String> {
        val ids = HashSet<String>()
        for (message in session.messages) {
            if (message is Message.User) {
                message.files.forEach { ids += it.id }
            }
        }
        return ids
    }

    /**
     * 删掉一批本地原件：只删「确定不再被引用」的。服务端会清独占附件，App 私有目录里的原件
     * 不会自己消失；判断依据是当前内存状态（其它已加载会话、草稿、未上传原件都保留）。
     * 没加载过的会话若引用同一 id 会退化成「从服务端重下」（[loadOriginal] 有兜底）。
     */
    private suspend fun deleteLocalOriginals(ids: Set<String>) {
        if (ids.isEmpty()) {
            return
        }
        val referenced = HashSet<String>()
        for (session in mutable.value.sessionCache.values) {
            referenced += attachmentIdsOf(session)
        }
        for (draft in mutable.value.drafts.values) {
            draft.attachments.forEach { referenced += it.id }
        }
        for (id in ids) {
            pendingSources.remove(id)
            if (id in referenced) {
                continue
            }
            runCatching { localFiles.delete(id) }
        }
    }

    /**
     * 暂存 → 正式数据（`db.ts` 的 `commitStaging`）：先给附件换新 ID 并上传，
     * 再让服务端在一个事务里替换全部会话。失败只清理刚上传的文件。
     *
     * 会话 JSON 始终在暂存目录里逐个躺着：这里只拿 remap 结果（附件清单 + MIME）与一个
     * 流式请求体，不把全部会话拼回内存。摘要也在 reset 之前取好，提交后直接当列表项。
     */
    private suspend fun commitStaging(): List<ChatSummary> {
        if (staging.isEmpty) {
            clearAllChats()
            return emptyList()
        }
        val remap = staging.remap()
        val uploaded = ArrayList<String>()
        try {
            for (file in remap.files) {
                // 原件读不到就跳过：上传空字节会在服务端留下一个坏图。
                val bytes = staging.loadFile(file.originalId) ?: continue
                uploaded += file.id
                uploads.upload(
                    UploadRequest(
                        id = file.id,
                        name = file.name,
                        isImage = file.isImage,
                        mimeType = remap.mimeTypes[file.id].orEmpty(),
                        purpose = uploadPurpose(file.name, file.isImage),
                        bytes = bytes,
                    ),
                )
            }
            backend.importAll(staging.importPayload())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            for (id in uploaded) {
                runCatching { backend.deleteFile(id) }
            }
            throw e
        }
        val summaries = staging.summaries
        runCatching { staging.reset() }
        return summaries
    }

    /** 清空全部会话与附件（`db.ts` 的 `clearAllChats`）：先逐条永久删除，再清掉附件。 */
    private suspend fun clearAllChats() {
        for (summary in backend.list()) {
            backend.delete(summary.id)
        }
        backend.deleteAllFiles()
    }

    /** 欢迎页发出的第一条消息：立刻进列表并成为当前会话（`store.ts` 同处新建会话的那段）。 */
    private fun createSession(now: Long): String {
        val session = ChatSession.empty(ids(), "", now)
        touch(session.id)
        mutable.update { state ->
            state.copy(
                sessions = sortSessions(state.sessions + summaryOf(session)),
                sessionCache = state.sessionCache + (session.id to session),
                activeId = session.id,
            )
        }
        return session.id
    }

    /** 按当前开关创建回复，对应 `store.ts` 的 `createReply`。 */
    private fun createReply(now: Long): Message.Assistant {
        val config = settings.value
        return Message.assistant(
            id = ids(),
            createdAt = now,
            model = MODEL,
            thinking = config.thinking,
            search = config.search,
            prefix = true,
            status = ReplyStatus.PENDING,
        )
    }

    /**
     * 消费一条流并把增量写回内存（`streamReply`）。落盘只在拿到快照时与收尾时两处；
     * 中间每个增量都整包 PUT 会把服务端打满，Web 靠动画帧合并，Android 干脆不写。
     */
    private fun startStream(
        sessionId: String,
        initial: Message.Assistant,
        history: List<Message>,
        question: Message.User,
        /** 续写时把原回答作为 prefill 一起发；发送/重新生成/编辑提问都传 null。 */
        prefix: Message.Assistant? = null,
    ) {
        val handle = StreamHandle()
        // 标题只在会话还没有标题时请求；用户一改名就作废（见 [renameSession]）。
        handle.autoTitle = mutable.value.sessionCache[sessionId]?.title.isNullOrEmpty()
        val request = StreamRequest(history, question, prefix)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            handle.started = true
            var reply = initial
            // 本轮是否真的收到了 usage 事件；收到过（即使数值与上一轮相同）就重算费用。
            var usageReceived = false
            try {
                // 在启动前就被点了停止：不发请求，直接按已停止收尾。
                if (handle.stopped) {
                    reply = settleReply(reply, ReplyStatus.STOPPED, clock())
                    return@launch
                }
                var attempt = 0
                while (true) {
                    // 附件补齐前失败算「上传失败」：请求还没发出去，与「回答失败」不是一回事。
                    var preparing = true
                    // 已经收到内容块后不再自动重发：重发会让用户看到两段拼接的回答。
                    var receivedContent = false
                    try {
                        val prepared = prepareFiles(sessionId, request)
                        preparing = false
                        val config = settings.value
                        // 续写沿用原回答的快照（同一轮对话）；其它路径每轮各取一次。
                        val reminder = if (prepared.prefix != null) {
                            prepared.prefix.latestReminder
                        } else {
                            LatestReminder.create(config.locale, Instant.ofEpochMilli(clock()))
                        }
                        reply = reply.withLatestReminder(reminder)
                        updateReply(sessionId, reply)
                        persist(sessionId)
                        val body = generationBody(
                            messages = toRequestMessages(
                                history = prepared.history,
                                question = prepared.question,
                                prefix = prepared.prefix,
                                thinking = initial.thinking ?: false,
                                latestReminder = reminder,
                            ),
                            thinking = initial.thinking ?: false,
                            search = initial.search ?: false,
                            title = handle.autoTitle,
                            model = initial.model ?: MODEL,
                        )
                        val blockIndexes = HashMap<Int, Int>()
                        replySource.stream(body).collect { event ->
                            if (event is StreamEvent.BlockStart) {
                                receivedContent = true
                            }
                            if (event is StreamEvent.MessageDelta) {
                                takeTitle(sessionId, handle, event)
                            }
                            if (
                                (event is StreamEvent.MessageStart && event.usage != null) ||
                                (event is StreamEvent.MessageDelta && event.usage != null)
                            ) {
                                usageReceived = true
                            }
                            reply = applyEvent(reply, event, clock(), blockIndexes)
                            updateReply(sessionId, reply)
                        }
                        reply = settleReply(reply, ReplyStatus.DONE, clock())
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ApiException) {
                        if (handle.stopped) {
                            reply = settleReply(reply, ReplyStatus.STOPPED, clock())
                            break
                        }
                        if (preparing) {
                            reply = settleReply(reply, ReplyStatus.ERROR, clock(), uploadErrorOf(e))
                            break
                        }
                        // 附件 file_id 失效（上游 400）：清掉 serverId，退避后重发，最多两次。
                        if (
                            attempt < FILE_RETRY_LIMIT &&
                            !receivedContent &&
                            reuploadInvalidatedFiles(sessionId, request, e)
                        ) {
                            delay(FILE_RETRY_BASE_DELAY * (1L shl attempt))
                            attempt += 1
                            continue
                        }
                        // 已经收到 message_delta 的结束原因、只差结尾的 message_stop：按正常结束处理。
                        reply = if (e.code == INTERRUPTED && reply.stopReason != null) {
                            settleReply(reply, ReplyStatus.DONE, clock())
                        } else {
                            settleReply(reply, ReplyStatus.ERROR, clock(), errorOf(e))
                        }
                        break
                    } catch (e: Throwable) {
                        reply = if (preparing) {
                            settleReply(reply, ReplyStatus.ERROR, clock(), uploadErrorOf(e))
                        } else {
                            settleReply(
                                reply,
                                ReplyStatus.ERROR,
                                clock(),
                                ReplyError.of("protocol", e.message ?: e.javaClass.simpleName),
                            )
                        }
                        break
                    }
                }
            } catch (e: CancellationException) {
                // 作用域整体退出（进程结束）时不要写成 stopped：下次打开由 settleInterrupted 收尾。
                if (!handle.stopped) {
                    throw e
                }
                reply = settleReply(reply, ReplyStatus.STOPPED, clock())
            } catch (e: Throwable) {
                reply = settleReply(
                    reply,
                    ReplyStatus.ERROR,
                    clock(),
                    ReplyError.of("protocol", e.message ?: e.javaClass.simpleName),
                )
            } finally {
                // 费用只在回合收尾按本轮新 usage 算一次；与 Web 的 withStoredCost 同口径。
                reply = withStoredCost(reply, usageReceived)
                updateReply(sessionId, reply)
                if (streams[sessionId] === handle) {
                    streams.remove(sessionId)
                }
                mutable.update { it.copy(streaming = it.streaming - sessionId) }
                persist(sessionId)
            }
        }
        handle.job = job
        streams[sessionId] = handle
        mutable.update { it.copy(streaming = it.streaming + sessionId) }
        job.start()
    }

    /** 一次生成请求的快照；附件重传前会用它从会话里重新取最新消息（见 [refreshRequest]）。 */
    private class StreamRequest(
        val history: List<Message>,
        val question: Message.User,
        val prefix: Message.Assistant?,
    )

    /**
     * 发送前补齐附件的 serverId（`prepareFiles`）。本轮提问的附件并行补，任一失败整体失败；
     * 历史轮次里没有 serverId 的附件逐张补、失败静默跳过（多半是导入的、本地没有原件）；
     * 最后从会话里重取一遍消息，保证请求带的是补齐后的 id。
     */
    private suspend fun prepareFiles(sessionId: String, request: StreamRequest): StreamRequest {
        val epoch = historyEpoch
        val current = refreshRequest(sessionId, request)
        val serverIds = LinkedHashMap<String, String>()
        val failures = ArrayList<Throwable>()
        val results = coroutineScope {
            current.question.files.map { file ->
                async { runCatching { ensureServerId(file) } }
            }.awaitAll()
        }
        results.forEachIndexed { index, result ->
            val file = current.question.files[index]
            result.onSuccess { serverId ->
                if (serverId != null && serverId != file.serverId) {
                    serverIds[file.id] = serverId
                }
            }
            result.onFailure { failures += it }
        }
        if (serverIds.isNotEmpty() && epoch == historyEpoch) {
            saveServerIds(sessionId, serverIds)
        }
        failures.firstOrNull()?.let { throw it }

        val pending = LinkedHashMap<String, Attachment>()
        for ((user, _) in contextRounds(current.history).asReversed()) {
            for (file in user.files) {
                if (file.serverId == null && !serverIds.containsKey(file.id)) {
                    pending.putIfAbsent(file.id, file)
                }
            }
        }
        for (file in pending.values) {
            runCatching { ensureServerId(file) }.onSuccess { serverId ->
                if (serverId != null) {
                    serverIds[file.id] = serverId
                    if (epoch == historyEpoch) {
                        saveServerIds(sessionId, mapOf(file.id to serverId))
                    }
                }
            }
        }
        return refreshRequest(sessionId, current)
    }

    /**
     * 用会话里的最新消息替换请求快照：重传前会清掉失效的 serverId，
     * 不刷新的话快照里还是旧 id，补传会直接复用它。
     */
    private fun refreshRequest(sessionId: String, request: StreamRequest): StreamRequest {
        val session = mutable.value.sessionCache[sessionId] ?: return request
        val byId = session.messages.associateBy { it.id }
        fun <T : Message> pick(message: T): T = (byId[message.id] as? T) ?: message
        return StreamRequest(
            history = request.history.map { pick(it) },
            question = pick(request.question),
            prefix = request.prefix,
        )
    }

    /**
     * 附件的服务端 id：已有直接用；内存里刚选中的原件先落一份再上传；
     * 本地也没有原件（导入的文档附件只有元数据）返回 null，该附件只展示、不进入请求。
     */
    private suspend fun ensureServerId(file: Attachment): String? {
        // 草稿在上传阶段就拿到了 serverId，原件到这时候才第一次被用到：先落一份再返回。
        // 少了这一步，之后上游判定 file_id 失效要重传时就没有原件可用了。
        val inMemory = pendingSources.remove(file.id)
        if (inMemory != null) {
            localFiles.save(file.id, inMemory)
        }
        file.serverId?.let { return it }
        // 本地没有原件时问服务端要：导入的图片只上传到了自建服务端（附件 id 就是服务端 id），
        // 第一次用它发请求时才需要换成 DeepSeek 的 file_id——与网页端 `db.loadFile` 的行为一致。
        val bytes = inMemory ?: localFiles.load(file.id) ?: backend.downloadFile(file.id) ?: return null
        return uploads.upload(
            UploadRequest(
                id = file.id,
                name = file.name,
                isImage = file.isImage,
                mimeType = file.mimeType,
                purpose = uploadPurpose(file.name, file.isImage),
                bytes = bytes,
            ),
        )
    }

    /**
     * 把 serverId 写回所有引用同一附件的消息；传 null 表示清除（失效重传用）。
     * `imageSizeChecked` 只在「图片且拿到了有效 serverId」时为真（本地保留的是原图，Web 刷新后可
     * 按「已检查」复用缩小后的上传副本）；与 `store.ts` 的 `file.isImage && serverId !== null` 一致。
     */
    private fun saveServerIds(sessionId: String, serverIds: Map<String, String?>) {
        if (serverIds.isEmpty()) {
            return
        }
        updateSession(sessionId) { session ->
            session.withMessages(
                session.messages.map { message ->
                    if (message !is Message.User || message.files.none { it.id in serverIds }) {
                        message
                    } else {
                        message.withFiles(
                            message.files.map { file ->
                                if (file.id !in serverIds) {
                                    file
                                } else {
                                    val serverId = serverIds.getValue(file.id)
                                    file
                                        .withServerId(serverId)
                                        .withImageSizeChecked(file.isImage && serverId != null)
                                }
                            },
                        )
                    }
                },
            )
        }
        persist(sessionId)
    }

    /** 本次请求实际会用到的服务端 file_id。 */
    private fun collectServerFileIds(request: StreamRequest): Set<String> {
        val ids = LinkedHashSet<String>()
        request.question.files.forEach { file -> file.serverId?.let(ids::add) }
        for ((user, _) in contextRounds(request.history)) {
            user.files.forEach { file -> file.serverId?.let(ids::add) }
        }
        return ids
    }

    /**
     * 服务端判定 file_id 失效时，清掉对应附件的 serverId，下一次补齐会重新上传。报错点名了就只
     * 重置这些；没点名（代理模式下点名的是上游 id）退化为重置本次请求用到的全部附件。
     */
    private fun reuploadInvalidatedFiles(
        sessionId: String,
        request: StreamRequest,
        error: Throwable,
    ): Boolean {
        val api = error as? ApiException ?: return false
        if (fileErrorCode(api) == null) {
            return false
        }
        val mentioned = extractFileIds(api.message.orEmpty())
        // 重试时原始快照里还是上一轮已被清掉的 serverId，先换成会话里的最新消息。
        val current = refreshRequest(sessionId, request)
        val requested = collectServerFileIds(current)
        val mentionedLocal = mentioned.filter { it in requested }.toSet()
        val targets = if (mentionedLocal.isNotEmpty()) mentionedLocal else requested
        val session = mutable.value.sessionCache[sessionId] ?: return false
        if (targets.isEmpty()) {
            return false
        }
        var changed = false
        val messages = session.messages.map { message ->
            if (message !is Message.User) {
                return@map message
            }
            var touched = false
            val files = message.files.map { file ->
                val serverId = file.serverId
                if (serverId == null || serverId !in targets) {
                    file
                } else {
                    touched = true
                    file.withServerId(null)
                }
            }
            if (touched) {
                changed = true
                message.withFiles(files)
            } else {
                message
            }
        }
        if (!changed) {
            return false
        }
        updateSession(sessionId) { it.withMessages(messages) }
        persist(sessionId)
        return true
    }

    /**
     * 上传失败后重试（`retryUpload`）：保留原回答的位置，重新补传附件并请求。
     * 只有 `kind == "upload"` 的失败才给这个入口，其它错误重试也是同样结果。
     */
    fun retryUpload(sessionId: String, messageId: String): Boolean {
        if (blocked(sessionId)) {
            return false
        }
        val session = mutable.value.sessionCache[sessionId] ?: return false
        val path = session.visibleMessages
        val index = path.indexOfFirst { it.id == messageId }
        if (index < 1) {
            return false
        }
        val question = path[index - 1] as? Message.User ?: return false
        val previous = path[index] as? Message.Assistant ?: return false
        if (previous.error?.kind != UPLOAD) {
            return false
        }
        val reply = previous.withStatus(ReplyStatus.PENDING).withError(null)
        updateReply(sessionId, reply)
        persist(sessionId)
        startStream(sessionId, reply, path.subList(0, index - 1), question)
        return true
    }

    /** 上传失败的归类：与 Web 一致，文案留空（界面显示「上传失败」），只记能否重试。 */
    private fun uploadErrorOf(error: Throwable): ReplyError = ReplyError.of(
        kind = UPLOAD,
        message = "",
        retryable = (error as? ApiException)?.let(::isRetryableUploadError) ?: true,
    )

    /**
     * 自动标题：只在会话还没有标题、用户没改名、服务端正常结束时采用第一个非空标题。
     * 服务端只在 `end_turn`/`max_tokens` 时下发标题，这里再判一次是防「被拒绝却带着标题」。
     */
    private fun takeTitle(
        sessionId: String,
        handle: StreamHandle,
        event: StreamEvent.MessageDelta,
    ) {
        val title = event.title?.trim().orEmpty()
        if (!handle.autoTitle || handle.stopped || title.isEmpty() || mutable.value.importingHistory) {
            return
        }
        if (event.stopReason != StopReason.END_TURN && event.stopReason != StopReason.MAX_TOKENS) {
            return
        }
        handle.autoTitle = false
        updateSession(sessionId) { session ->
            if (session.title.isEmpty()) session.withTitle(title) else session
        }
    }

    /**
     * 把流里的回复写回会话。分支字段以会话里那条为准：`applyEvent` 产出的对象只带消息内容，
     * 不带 `parentId`/`selectedChildId`，直接覆盖会把这轮消息从树上摘下来。
     */
    private fun updateReply(sessionId: String, reply: Message.Assistant) {
        updateSession(sessionId) { session ->
            session.withMessages(
                session.messages.map { message ->
                    if (message.id != reply.id) {
                        message
                    } else {
                        reply.withBranch(message.parent, message.selectedChildId) as Message.Assistant
                    }
                },
            )
        }
    }

    /** 错误归类与 Web 一致：没到服务端就记传输层的 kind，到了服务端一律记 `http` + 状态码。 */
    private fun errorOf(e: ApiException): ReplyError = ReplyError.of(
        kind = if (e.status == 0) e.code.ifEmpty { "protocol" } else "http",
        message = e.message.orEmpty(),
        status = e.status.takeIf { it > 0 },
    )

    /**
     * 回合收尾写入费用：收到过本轮 usage 事件才算一次；请求前失败或流没带回用量时保留旧值。
     * 续写收到新用量时用新费用覆盖旧值；价目没加载、模型解析不了或算不出时删除 cost 键。
     */
    private fun withStoredCost(
        reply: Message.Assistant,
        usageReceived: Boolean,
    ): Message.Assistant {
        if (!usageReceived) {
            return reply
        }
        val snapshot = pricing.value
        val cost = snapshot?.let { UsageCostCalculator.forMessage(it, reply) }
        return if (cost != null) reply.withCost(cost) else reply.withoutCost()
    }

    private fun persist(id: String) {
        val session = mutable.value.sessionCache[id] ?: return
        unsaved += id
        if (id in deleting) {
            return
        }
        val epoch = historyEpoch
        launchWrite(id) {
            try {
                backend.save(session.doc)
                // 历史被整库替换过：这次写的是旧历史，不能改任何状态。
                if (epoch != historyEpoch) {
                    return@launchWrite
                }
                // 期间会话可能已被删除或被更新的快照替换：只有自己仍是最新那份才算保存成功。
                if (mutable.value.sessionCache[id] === session) {
                    unsaved -= id
                    mutable.update { it.copy(sessionSaveErrors = it.sessionSaveErrors - id) }
                    trimSessionCache()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (epoch == historyEpoch && mutable.value.sessionCache[id] != null) {
                    mutable.update { it.copy(sessionSaveErrors = it.sessionSaveErrors + id) }
                }
            }
        }
    }

    /** 把一个写动作排到该会话的保存链末尾，保证「后改的最后落地」。 */
    private fun launchWrite(id: String, block: suspend () -> Unit): Job {
        val previous = saveJobs[id]
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            block()
        }
        saveJobs[id] = job
        job.invokeOnCompletion { if (saveJobs[id] === job) saveJobs.remove(id) }
        job.start()
        return job
    }

    private fun updateSession(id: String, update: (ChatSession) -> ChatSession) {
        // 整个读-改-写放进 update 里：读取和写入之间不能插进另一次修改，否则后写的会覆盖先写的。
        mutable.update { state ->
            val previous = state.sessionCache[id] ?: return@update state
            val session = update(previous)
            if (session === previous) {
                return@update state
            }
            val before = summaryOf(previous)
            val after = summaryOf(session)
            state.copy(
                sessionCache = state.sessionCache + (id to session),
                sessions = if (before == after) {
                    state.sessions
                } else {
                    sortSessions(state.sessions.map { if (it.id == id) after else it })
                },
            )
        }
    }

    private fun trimSessionCache() {
        val state = mutable.value
        if (state.sessionCache.size <= SESSION_CACHE_LIMIT) {
            return
        }
        val removable = state.sessionCache.keys
            .filter {
                it != state.activeId && it !in state.streaming && it !in unsaved && it !in deleting
            }
            .sortedBy { access[it] ?: 0L }
        val evicted = removable.take(state.sessionCache.size - SESSION_CACHE_LIMIT).toSet()
        if (evicted.isEmpty()) {
            return
        }
        evicted.forEach { access.remove(it) }
        mutable.update { it.copy(sessionCache = it.sessionCache - evicted) }
    }

    private fun touch(id: String) {
        access[id] = accessSequence.incrementAndGet()
    }

    private companion object {
        const val SESSION_CACHE_LIMIT = 5

        /** 流在 `message_stop` 之前断开的传输层错误码（`ApiClient` 的约定）。 */
        const val INTERRUPTED = "interrupted"

        /** 附件失效后自动重发的次数上限（`store.ts` 的 `FILE_RETRY_LIMIT`）。 */
        const val FILE_RETRY_LIMIT = 2

        /** 第一次重发前等 1s，之后翻倍（`FILE_RETRY_BASE_DELAY`）。 */
        const val FILE_RETRY_BASE_DELAY = 1000L

        /** 上传失败的错误类型。 */
        const val UPLOAD = "upload"

        /** 等正在进行的单条删除收尾时的轮询间隔（删除本身在几十毫秒内结束）。 */
        const val DELETION_POLL_MILLIS = 10L
    }

    /** 一条生成流的把手：`stopped` 由 [stopReply] 立旗，`autoTitle` 由手动改名作废。 */
    private class StreamHandle {
        @Volatile
        var stopped = false

        @Volatile
        var autoTitle = false

        /** 协程体是否已经开始执行；见 [stopReply] 里对「未启动就取消」的处理。 */
        @Volatile
        var started = false

        lateinit var job: Job
    }
}

/** 仍在生成中的回复（页面关闭或被杀时未结束）按「已停止」处理，与 `settleInterrupted` 一致。 */
internal fun settleInterrupted(session: ChatSession): ChatSession {
    val interrupted = session.messages.any {
        it is Message.Assistant && (it.isPending || it.isStreaming)
    }
    if (!interrupted) {
        return session
    }
    return session.withMessages(
        session.messages.map { message ->
            if (message is Message.Assistant && (message.isPending || message.isStreaming)) {
                // 未完成回复的费用不属于任何一轮完整请求；与 Web 一致移除，避免展示半截用量算出的值。
                settleReply(message, ReplyStatus.STOPPED, session.updatedAt).withoutCost()
            } else {
                message
            }
        },
    )
}

private fun sortSessions(sessions: List<ChatSummary>): List<ChatSummary> =
    sessions.sortedByDescending { it.updatedAt }

private fun summaryOf(session: ChatSession): ChatSummary = ChatSummary(
    id = session.id,
    title = session.title,
    createdAt = session.createdAt,
    updatedAt = session.updatedAt,
)

private fun withSummary(session: ChatSession, summary: ChatSummary): ChatSession =
    if (
        session.title == summary.title &&
        session.createdAt == summary.createdAt &&
        session.updatedAt == summary.updatedAt
    ) {
        session
    } else {
        session.withTitle(summary.title).withUpdatedAt(summary.updatedAt)
    }
