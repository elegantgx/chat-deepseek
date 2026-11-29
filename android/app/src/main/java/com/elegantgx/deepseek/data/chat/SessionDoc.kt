package com.elegantgx.deepseek.data.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 一份会话文档：**整份 JSON 原样持有**，只把四个头字段做成类型化视图。
 *
 * 为什么不把 `messages` 建成强类型：`PUT /api/v1/chats/{id}` 是整包替换，服务端只做浅校验
 * 就把这份 JSON 存回去（`internal/chat/chat.go` 的 `parseSession`）。Kotlin 这边漏建模一个
 * 字段，读一次 Web 写的会话再存回去，那个字段就**静默消失**了——数据是双向共用的，
 * 这比读不出来的报错难查得多。消息的强类型留给状态层：那时候要按 `reply.ts` 的语义逐块建模，
 * 并且必须仍能保留不认识的字段。
 *
 * 所以这里只有「读头字段」和「改头字段」两个动作，其余键一律不动、顺序也不动。
 */
class SessionDoc private constructor(val json: JsonObject) {

    val id: String get() = string("id")

    val title: String get() = string("title")

    val createdAt: Long get() = number("createdAt")

    val updatedAt: Long get() = number("updatedAt")

    /** 只改标题，其余键原样保留（`Map.plus` 保持原顺序，同名键就地替换）。 */
    fun withTitle(title: String): SessionDoc = replace("title", JsonPrimitive(title))

    fun withUpdatedAt(at: Long): SessionDoc = replace("updatedAt", JsonPrimitive(at))

    fun withCreatedAt(at: Long): SessionDoc = replace("createdAt", JsonPrimitive(at))

    override fun toString(): String = json.toString()

    override fun equals(other: Any?): Boolean = other is SessionDoc && other.json == json

    override fun hashCode(): Int = json.hashCode()

    private fun replace(key: String, value: JsonElement): SessionDoc =
        SessionDoc(JsonObject(json + (key to value)))

    private fun string(key: String): String =
        (json[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun number(key: String): Long =
        (json[key] as? JsonPrimitive)?.longOrNull ?: 0

    companion object {

        fun from(json: JsonObject): SessionDoc {
            val doc = SessionDoc(json)
            // 没有 id 的会话既存不进去也算不出 URL，早点炸掉，别让它混进列表的键里。
            require(doc.id.isNotEmpty()) { "会话文档缺少 id" }
            return doc
        }

        /**
         * 空会话，字段与 `src/` 新建出来的一致：`messages` 为空数组、`rootMessageId` 为 null。
         * 标题的默认文案由界面给，数据层不猜。
         */
        fun empty(id: String, title: String, now: Long): SessionDoc = from(
            buildJsonObject {
                put("id", id)
                put("title", title)
                put("createdAt", now)
                put("updatedAt", now)
                put("messages", JsonArray(emptyList()))
                put("rootMessageId", JsonNull)
            },
        )
    }
}
