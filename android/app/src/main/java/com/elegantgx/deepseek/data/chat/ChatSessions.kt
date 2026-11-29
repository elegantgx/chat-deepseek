package com.elegantgx.deepseek.data.chat

/**
 * 状态层需要的会话存储动作；[ChatRepository] 是唯一的生产实现。
 *
 * 单独抽接口只为让状态层能对着假实现测竞态（保存挂起、删除失败、读取期间改名这些时序），
 * 业务规则不要写进实现里：版本锁与「409 不静默覆盖」仍归 [ChatRepository]，
 * 缓存、未保存标记、删除期间的写回拦截属于状态层。
 */
interface ChatSessions {

    suspend fun list(): List<ChatSummary>

    suspend fun get(id: String): SessionDoc?

    suspend fun save(doc: SessionDoc): Long

    suspend fun rename(id: String, title: String, now: Long): Boolean

    suspend fun delete(id: String)
}
