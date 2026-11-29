package com.elegantgx.deepseek.data.state

import com.elegantgx.deepseek.data.chat.ChatSummary
import com.elegantgx.deepseek.data.model.ChatSession

/**
 * 状态层的可观察快照，对应 `src/services/chat/store.ts` 的 `ChatState`。
 *
 * 只放界面要读的东西：列表元数据、已打开的会话、错误标记与当前会话 id。
 * 竞态用的旗标（未保存集合、删除中集合、缓存访问顺序）是内部状态，故意不放进快照——
 * 界面不该根据它们做决定，放出去迟早被误用。
 */
data class ChatState(
    val ready: Boolean = false,
    val initError: Boolean = false,
    /** 仅列表元数据，按 `updatedAt` 降序。 */
    val sessions: List<ChatSummary> = emptyList(),
    val sessionCache: Map<String, ChatSession> = emptyMap(),
    val sessionLoadErrors: Set<String> = emptySet(),
    val sessionSaveErrors: Set<String> = emptySet(),
    /** null 表示新对话（欢迎页）。 */
    val activeId: String? = null,
    /** 正在生成回复的会话；界面据此显示「停止」，并挡掉重复提交。 */
    val streaming: Set<String> = emptySet(),
)
