package com.elegantgx.deepseek.data.reply

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 生成请求体的逐键契约，对应 `src/services/chat/store.ts` 里 `streamReply` 拼 body 的那一段。
 *
 * 这些键服务端都读：`system` 定助手身份、`safety_check` 定审核等级、`tools` 决定能不能读链接与搜索、
 * `title` 决定会不会顺带生成标题。拼错了不会有编译错误，只会在真机上表现为「回答变怪」或「没有标题」。
 */
class GenerationRequestTest {

    @Test
    fun `默认请求体只有五个必需键`() {
        val body = generationBody(
            messages = listOf(MessageParam.User(JsonPrimitive("你好"))),
            thinking = false,
            search = false,
            title = false,
        )

        assertEquals(
            setOf("model", "system", "messages", "thinking", "safety_check", "tools"),
            body.keys,
            "不该悄悄多出字段：服务端对未知键没有承诺",
        )
        assertEquals("deepseek-flash", body.str("model"))
        assertEquals("该助手为DeepSeek，由深度求索公司创造。", body.str("system"))
        assertEquals("disabled", (body["thinking"] as JsonObject).str("type"))
        assertEquals("high", (body["safety_check"] as JsonObject).str("level"))
        assertEquals(
            """[{"role":"user","content":"你好"}]""",
            body["messages"].toString(),
            "messages 必须按传进来的顺序原样序列化",
        )
    }

    @Test
    fun `开启思考与搜索时相应字段变化`() {
        val body = generationBody(
            messages = emptyList(),
            thinking = true,
            search = true,
            title = true,
        )

        assertEquals("enabled", (body["thinking"] as JsonObject).str("type"))
        assertEquals(
            listOf("deepseek_read_url", "deepseek_web_search"),
            (body["tools"] as JsonArray).map { (it as JsonObject).str("name") },
        )
        assertEquals(JsonPrimitive(true), (body["title"] as JsonObject)["enabled"], "要标题才带 title.enabled")
    }

    @Test
    fun `关掉搜索时只声明读链接`() {
        assertEquals(
            listOf("deepseek_read_url"),
            serverTools(search = false).map { (it as JsonObject).str("name") },
        )
    }

    @Test
    fun `续写沿用旧回复记录的模型`() {
        val body = generationBody(
            messages = emptyList(),
            thinking = false,
            search = false,
            title = false,
            model = "deepseek-reasoner",
        )
        assertEquals("deepseek-reasoner", body.str("model"), "旧回复没有模型时才回落到默认值")
    }

    @Test
    fun `标题关掉时不出现 title 键`() {
        val body = generationBody(emptyList(), thinking = false, search = false, title = false)
        assertFalse(body.containsKey("title"))
        assertTrue(body.containsKey("safety_check"))
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}
