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
    /**
     * 正在整库替换历史（导入或清空）。期间禁止一切会话修改：写入会落到即将被删掉的旧记录上，
     * 或者把导入的内容覆盖回去。界面据此禁用输入与侧栏操作。
     */
    val importingHistory: Boolean = false,
    /**
     * 输入框草稿：键是会话 id，`null` 是「新对话」的草稿（对应 `drafts.ts` 的 `useDrafts`）。
     * 只活在内存里——网页端刷新即丢，Android 进程重来也一样，不落盘、不进会话 JSON。
     */
    val drafts: Map<String?, Draft> = emptyMap(),
)
