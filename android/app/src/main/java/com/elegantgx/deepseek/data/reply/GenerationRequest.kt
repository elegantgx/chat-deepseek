package com.elegantgx.deepseek.data.reply

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 生成回复的请求体，对应 `src/services/chat/store.ts` 的 `streamReply` 里那段字面量。
 *
 * 这几个值都是**跨端契约**，不是随手可调的参数：`system` 决定助手身份，`safety_check`
 * 固定开启高等级审核，`tools` 里读链接始终声明、联网搜索才额外声明搜索工具。
 * 改动它们等于让同一账号下 Android 与 Web 的回答行为不一致，所以集中在这里、逐键写测试。
 *
 * `stream` 字段不在这里补：那是传输开关，由 `ApiClient.streamMessage` 统一加。
 */
const val MODEL: String = "deepseek-flash"

/** 所有生成请求统一携带的助手身份说明。 */
const val SYSTEM_PROMPT: String = "该助手为DeepSeek，由深度求索公司创造。"

private const val SAFETY_LEVEL = "high"

private const val READ_URL = "deepseek_read_url"

private const val WEB_SEARCH = "deepseek_web_search"

/** 阅读链接始终开启，智能搜索开关控制是否另行声明搜索工具（含边想边搜）。 */
fun serverTools(search: Boolean): JsonArray = buildJsonArray {
    addJsonObject {
        put("type", READ_URL)
        put("name", READ_URL)
    }
    if (search) {
        addJsonObject {
            put("type", WEB_SEARCH)
            put("name", WEB_SEARCH)
        }
    }
}

/**
 * [title] 为 true 时请求服务端顺带生成标题；服务端只在正常结束（`end_turn`/`max_tokens`）
 * 时把它放进 `message_delta`，失败和被拒绝的轮次不会给。
 */
fun generationBody(
    messages: List<MessageParam>,
    thinking: Boolean,
    search: Boolean,
    title: Boolean,
    model: String = MODEL,
): JsonObject = buildJsonObject {
    put("model", model)
    put("system", SYSTEM_PROMPT)
    put("messages", JsonArray(messages.map { it.json() }))
    put("thinking", buildJsonObject { put("type", if (thinking) "enabled" else "disabled") })
    put("safety_check", buildJsonObject { put("level", SAFETY_LEVEL) })
    put("tools", serverTools(search))
    if (title) {
        put("title", buildJsonObject { put("enabled", true) })
    }
}
