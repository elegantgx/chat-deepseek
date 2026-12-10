package com.elegantgx.deepseek.data.reply

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun `关掉搜索只声明读链接，续写沿用旧模型，标题关掉时没有 title 键`() {
        assertEquals(
            listOf("deepseek_read_url"),
            serverTools(search = false).map { (it as JsonObject).str("name") },
        )
        assertEquals(
            "deepseek-reasoner",
            generationBody(emptyList(), thinking = false, search = false, title = false, model = "deepseek-reasoner")
                .str("model"),
            "旧回复没有模型时才回落到默认值",
        )
        val noTitle = generationBody(emptyList(), thinking = false, search = false, title = false)
        assertFalse(noTitle.containsKey("title"))
        assertTrue(noTitle.containsKey("safety_check"))
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull
}
