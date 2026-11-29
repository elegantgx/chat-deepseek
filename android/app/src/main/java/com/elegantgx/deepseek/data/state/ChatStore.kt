package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSessions
import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus
import com.elegantgx.deepseek.data.reply.settleReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 会话状态层的外壳，对应 `src/services/chat/store.ts` 里「会话列表 / 打开 / 改名 / 删除 / 落盘」
 * 这一圈。这一阶段**不含生成**（流式、重新生成、编辑都在下一步），所以：
 *
 * - 保存链按会话串行：后一次保存排在旧保存之后，快照顺序不会倒过来；
 * - 删除期间不会再写回（`deleting`），删除前先等本会话在途的保存收尾；
 * - 打开会话时把 `pending`/`streaming` 的遗留回复按 `stopped` 收尾并落盘（`settleInterrupted`）；
 * - 缓存最多 5 条，当前会话、未保存、删除中的不淘汰。
 *
 * 与 Web 的差异只有两处，都是为了不丢用户动作：改名失败会进 `sessionSaveErrors`（Web 只写控制台）；
 * 删除前等的是「保存」而不是「流」，因为流要等下一步才有。
 */
class ChatStore(
    private val backend: ChatSessions,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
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

    /** 同一会话合并并发读取。 */
    private val loads = ConcurrentHashMap<String, Job>()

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
            mutable.update { it.copy(initError = false) }
            try {
                val summaries = backend.list()
                mutable.update { it.copy(ready = true, sessions = sortSessions(summaries)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                mutable.update { it.copy(initError = true) }
            }
        }
    }

    /** 回到欢迎页；当前会话不淘汰。 */
    fun newChat() {
        mutable.update { it.copy(activeId = null) }
        trimSessionCache()
    }

    fun selectSession(id: String) {
        if (mutable.value.sessions.none { it.id == id }) {
            return
        }
        touch(id)
        mutable.update { it.copy(activeId = id) }
        ensureSessionLoaded(id)
        trimSessionCache()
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
        mutable.update { it.copy(sessionLoadErrors = it.sessionLoadErrors - id) }

        lateinit var job: Job
        // LAZY 是为了先登记到 loads 再开跑：否则作业可能抢在登记前检查自己是不是当前那一次。
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val stored = backend.get(id)
                if (loads[id] !== job) {
                    return@launch
                }
                val summary = mutable.value.sessions.firstOrNull { it.id == id } ?: return@launch
                checkNotNull(stored) { "会话 $id 在服务端不见了" }
                // 与 Web 一致：打开时把线性消息规范成分支树，遗留的生成中回复按已停止收尾。
                val settled = settleInterrupted(ChatSession.from(stored).normalized())
                // 读取期间可能已在列表改名，保留最新元数据，不能让旧读取覆盖它。
                val session = withSummary(settled, summary)
                if (id in deleting) {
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
                if (loads[id] === job) {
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
     * 不动消息。两者都先取消自动标题——自动标题要等生成那一步才有。
     */
    fun renameSession(id: String, title: String) {
        if (id in deleting) {
            return
        }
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
     * 永久删除会话：先等本会话在途的保存收尾，再删服务端记录，最后清掉列表/缓存/错误标记。
     * 删除失败时保留会话并重新保存（生成中的内容不能跟着丢）。
     */
    suspend fun removeSession(id: String): Boolean {
        if (id in deleting) {
            return false
        }
        deleting += id
        try {
            awaitIdle(id)
            backend.delete(id)
            loads.remove(id)
            access.remove(id)
            unsaved.remove(id)
            mutable.update { state ->
                state.copy(
                    sessions = state.sessions.filterNot { it.id == id },
                    sessionCache = state.sessionCache - id,
                    sessionLoadErrors = state.sessionLoadErrors - id,
                    sessionSaveErrors = state.sessionSaveErrors - id,
                    activeId = if (state.activeId == id) null else state.activeId,
                )
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return false
        } finally {
            deleting -= id
            // 删除失败时保留会话，并把停止生成后的最新状态存回去。
            if (mutable.value.sessionCache.containsKey(id)) {
                persist(id)
            }
        }
    }

    /** 保存失败的会话重新落盘（界面上的「重试保存」）。 */
    fun retrySaveSessions() {
        unsaved.forEach(::persist)
    }

    /**
     * 等本会话（或全部会话）在途的保存与改名结束。测试与「离开页面」用；
     * 界面正常交互不需要等，保存失败会体现在 [ChatState.sessionSaveErrors] 里。
     */
    suspend fun awaitIdle(sessionId: String? = null) {
        while (true) {
            val pending = if (sessionId == null) {
                saveJobs.values.toList()
            } else {
                listOfNotNull(saveJobs[sessionId])
            }
            if (pending.isEmpty()) {
                return
            }
            pending.forEach { it.join() }
        }
    }

    private fun persist(id: String) {
        val session = mutable.value.sessionCache[id] ?: return
        unsaved += id
        if (id in deleting) {
            return
        }
        launchWrite(id) {
            try {
                backend.save(session.doc)
                // 期间会话可能已被删除或被更新的快照替换：只有自己仍是最新那份才算保存成功。
                if (mutable.value.sessionCache[id] === session) {
                    unsaved -= id
                    mutable.update { it.copy(sessionSaveErrors = it.sessionSaveErrors - id) }
                    trimSessionCache()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (mutable.value.sessionCache[id] != null) {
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
            .filter { it != state.activeId && it !in unsaved && it !in deleting }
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
                settleReply(message, ReplyStatus.STOPPED, session.updatedAt)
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
