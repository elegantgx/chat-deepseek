package com.elegantgx.deepseek.render.mermaid

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MermaidProtocolTest {

    @Test
    fun `prepared 带内容尺寸，encoded 带 base64 载荷`() {
        val event = MermaidBridgeProtocol.parseEvent("""{"type":"prepared","width":108.5,"height":358}""")
        val prepared = event as MermaidBridgeEvent.Prepared
        assertEquals(108.5f, prepared.svgWidth, 0.001f)
        assertEquals(358f, prepared.svgHeight, 0.001f)

        val encoded = MermaidBridgeProtocol.parseEvent("""{"type":"encoded","base64":"iVBORw0KGgo="}""")
        assertEquals("iVBORw0KGgo=", (encoded as MermaidBridgeEvent.Encoded).base64)
    }

    @Test
    fun `error 的 kind 映射到失败分类，未知 kind 归到 Unknown`() {
        val error = MermaidBridgeProtocol.parseEvent(
            """{"type":"error","kind":"parse","message":"Parse error on line 2"}""",
        ) as MermaidBridgeEvent.Error
        assertEquals(MermaidFailure.ParseError, error.failure)
        assertEquals("Parse error on line 2", error.message)

        val unknown = MermaidBridgeProtocol.parseEvent("""{"type":"error","kind":"future-kind"}""")
            as MermaidBridgeEvent.Error
        assertEquals(MermaidFailure.Unknown, unknown.failure)
        assertEquals("", unknown.message)
    }

    @Test
    fun `JS 侧的 kind 与原生失败分类一一对应`() {
        assertEquals(MermaidFailure.EmptyCode, MermaidFailure.fromKind("empty"))
        assertEquals(MermaidFailure.ParseError, MermaidFailure.fromKind("parse"))
        assertEquals(MermaidFailure.MeasureFailed, MermaidFailure.fromKind("measure"))
        assertEquals(MermaidFailure.EncodeFailed, MermaidFailure.fromKind("encode"))
        assertEquals(MermaidFailure.EmptyResult, MermaidFailure.fromKind("empty_result"))
        assertEquals(MermaidFailure.JsError, MermaidFailure.fromKind("js_error"))
        assertEquals(MermaidFailure.Unknown, MermaidFailure.fromKind(null))
        assertEquals(MermaidFailure.Unknown, MermaidFailure.fromKind("not-a-kind"))
    }

    @Test
    fun `坏 JSON 与缺字段都返回 null`() {
        assertNull(MermaidBridgeProtocol.parseEvent(""))
        assertNull(MermaidBridgeProtocol.parseEvent("not json"))
        assertNull(MermaidBridgeProtocol.parseEvent("""{"type":"prepared","width":100}"""))
        assertNull(MermaidBridgeProtocol.parseEvent("""{"type":"prepared","width":"wide","height":1}"""))
        assertNull(MermaidBridgeProtocol.parseEvent("""{"type":"encoded"}"""))
        assertNull(MermaidBridgeProtocol.parseEvent("""{"type":"unknown-type"}"""))
        assertNull(MermaidBridgeProtocol.parseEvent("[]"))
    }

    @Test
    fun `prepare 调用带 requestId 与转义后的源码，rasterize 带像素尺寸`() {
        val call = MermaidJavaScript.prepareCall(7, "flowchart TD\n  A[\"引号\"] --> B", dark = true)
        assertTrue(call.startsWith("window.dshMermaid.prepare(7, \""))
        assertTrue("深色主题必须传给页面", call.endsWith(", \"dark\")"))
        assertTrue("换行必须被转义成 \\n", call.contains("\\n"))
        assertEquals(
            "window.dshMermaid.rasterize(9, 945, 473)",
            MermaidJavaScript.rasterizeCall(9, 945, 473),
        )
    }

    @Test
    fun `quote 转义引号反斜杠控制字符，结果是合法 JSON 且任意 unicode 能还原`() {
        assertEquals("\"plain\"", MermaidJavaScript.quote("plain"))
        assertEquals("\"a\\\"b\"", MermaidJavaScript.quote("a\"b"))
        assertEquals("\"a\\\\b\"", MermaidJavaScript.quote("a\\b"))
        assertEquals("\"a\\nb\\rc\\td\\be\\ff\"", MermaidJavaScript.quote("a\nb\rc\td\be\u000Cf"))
        assertEquals("\"\\u0001\"", MermaidJavaScript.quote("\u0001"))
        assertEquals("\"\\u2028\\u2029\"", MermaidJavaScript.quote("\u2028\u2029"))

        val values = listOf("中文图", "emoji 🎉\n第二行", "引号 \" 与反斜杠 \\", "tab\tend", "")
        values.forEach { value ->
            val quoted = MermaidJavaScript.quote(value)
            val parsed = Json.parseToJsonElement(quoted).jsonPrimitive.content
            assertEquals("转义后应能无损还原：$value", value, parsed)
        }
    }

    @Test
    fun `合法 PNG base64 能解出原字节，签名校验只看到签名层`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        assertArrayEqualsBytes(png, MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(png)))
        val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertTrue(MermaidPng.hasPngSignature(signature))
        assertNotNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(signature)))
    }

    @Test
    fun `非法 base64 与错误签名都判失败`() {
        assertNull(MermaidPng.decodeBase64(""))
        assertNull(MermaidPng.decodeBase64("!!!!not-base64!!!!"))
        assertNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))))
        assertNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 0x50))))
    }

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray?) {
        assertNotNull("应能解出 PNG 字节", actual)
        assertEquals(expected.toList(), actual!!.toList())
    }
}
