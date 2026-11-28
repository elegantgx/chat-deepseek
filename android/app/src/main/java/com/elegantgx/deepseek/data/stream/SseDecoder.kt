package com.elegantgx.deepseek.data.stream

/**
 * SSE 的字段累积与事件派发，对应 `src/services/api/sse.ts` 里的 `ServerSentEventDecoder`。
 *
 * 与 web 版的差别只有**切行**交给 okio（`readUtf8Line`）而不是自己按 CRLF/LF/CR 扫描：
 * - 多字节字符跨分片的问题由 okio 的 UTF-8 读取处理；
 * - 裸 `\r` 换行不被支持——服务端是 Go 的 SSE 写入器，只发 `\n\n`，不为它引入一套扫描逻辑。
 *   这条差异是**有意**的，改服务端换行方式时必须回来改这里。
 *
 * 语义照抄规范：空行派发；`:` 开头是注释（服务端保活就是它）；多行 `data` 用 `\n` 连接；
 * `event` 缺省为 `message`；`id` 只记不派发；其余字段忽略。
 */
class SseDecoder {

    private val data = StringBuilder()
    private var hasData = false
    private var eventType = ""
    private var lastEventId = ""

    /** 喂一行（不含换行符），返回这一行凑齐的事件。 */
    fun push(line: String): List<RawSseEvent> {
        if (line.isEmpty()) {
            val event = dispatch()
            return if (event == null) emptyList() else listOf(event)
        }
        if (line.startsWith(":")) {
            return emptyList()
        }
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) {
            value = value.substring(1)
        }
        when (field) {
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }

            "event" -> eventType = value
            // id 里的 NUL 按规范忽略；lastEventId 目前没有消费者，照着记下来备用。
            "id" -> if (!value.contains('\u0000')) lastEventId = value
            else -> Unit
        }
        return emptyList()
    }

    private fun dispatch(): RawSseEvent? {
        // 没有 data 字段的空行不产生事件（规范如此，也是服务端注释保活能工作的原因）。
        val event = if (hasData) {
            RawSseEvent(eventType.ifEmpty { "message" }, data.toString(), lastEventId)
        } else {
            null
        }
        data.setLength(0)
        hasData = false
        eventType = ""
        return event
    }
}

/** 一个原始的 SSE 事件，`data` 还没解析成 JSON。 */
data class RawSseEvent(
    val event: String,
    val data: String,
    val lastEventId: String,
)
