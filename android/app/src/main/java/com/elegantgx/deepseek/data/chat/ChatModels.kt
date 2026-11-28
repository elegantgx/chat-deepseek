package com.elegantgx.deepseek.data.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** 会话列表项：服务端只给元数据，消息只在打开会话时加载（`chat.Summary`）。 */
@Serializable
data class ChatSummary(
    val id: String = "",
    val title: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** `GET /api/v1/chats` 的信封。 */
@Serializable
internal data class ChatListBody(val chats: List<ChatSummary> = emptyList())

/**
 * `GET/POST/PUT /api/v1/chats` 的信封。
 *
 * `session` 用 [JsonObject] 而不是强类型：它在服务端是不透明字节，客户端只负责原样搬运
 * （理由见 [SessionDoc]）。[version] 是服务端单调递增的保存版本，PUT 时必须回传上一次拿到的值。
 */
@Serializable
internal data class StoredChatBody(
    val session: JsonObject = JsonObject(emptyMap()),
    val version: Long = 0,
)
