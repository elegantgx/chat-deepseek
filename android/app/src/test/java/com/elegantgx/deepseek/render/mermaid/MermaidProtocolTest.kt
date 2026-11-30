package com.elegantgx.deepseek.render.mermaid

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * JS 桥协议：页面回的三种 JSON（prepared/encoded/error）都要能被原生稳定解析；
 * 解析不了必须返回 null（调用方立刻判失败），不能靠超时兜底。
 * 另外钉住 evaluateJavascript 字符串转义与 PNG 载荷校验——这两处错了会静默渲染失败。
 */
class MermaidProtocolTest {

    // ---------- 事件解析 ----------

    @Test
    fun `prepared 带内容尺寸`() {
        val event = MermaidBridgeProtocol.parseEvent("""{"type":"prepared","width":108.5,"height":358}""")
        assertTrue(event is MermaidBridgeEvent.Prepared)
        val prepared = event as MermaidBridgeEvent.Prepared
        assertEquals(108.5f, prepared.svgWidth, 0.001f)
        assertEquals(358f, prepared.svgHeight, 0.001f)
    }

    @Test
    fun `encoded 带 base64 载荷`() {
        val event = MermaidBridgeProtocol.parseEvent("""{"type":"encoded","base64":"iVBORw0KGgo="}""")
        assertTrue(event is MermaidBridgeEvent.Encoded)
        assertEquals("iVBORw0KGgo=", (event as MermaidBridgeEvent.Encoded).base64)
    }

    @Test
    fun `error 的 kind 映射到失败分类`() {
        val event = MermaidBridgeProtocol.parseEvent(
            """{"type":"error","kind":"parse","message":"Parse error on line 2"}""",
        )
        assertTrue(event is MermaidBridgeEvent.Error)
        val error = event as MermaidBridgeEvent.Error
        assertEquals(MermaidFailure.ParseError, error.failure)
        assertEquals("Parse error on line 2", error.message)
    }

    @Test
    fun `未知 kind 归到 Unknown 而不是崩掉`() {
        val parsed = MermaidBridgeProtocol.parseEvent("""{"type":"error","kind":"future-kind"}""")
        assertEquals(MermaidFailure.Unknown, (parsed as MermaidBridgeEvent.Error).failure)
        assertEquals("", parsed.message)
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

    // ---------- JS 调用脚本 ----------

    @Test
    fun `prepare 调用带 requestId 与转义后的源码`() {
        val call = MermaidJavaScript.prepareCall(7, "flowchart TD\n  A[\"引号\"] --> B", dark = true)
        assertTrue(call.startsWith("window.dshMermaid.prepare(7, \""))
        assertTrue("深色主题必须传给页面", call.endsWith(", \"dark\")"))
        assertTrue("换行必须被转义成 \\n", call.contains("\\n"))
    }

    @Test
    fun `rasterize 调用带像素尺寸`() {
        assertEquals(
            "window.dshMermaid.rasterize(9, 945, 473)",
            MermaidJavaScript.rasterizeCall(9, 945, 473),
        )
    }

    @Test
    fun `quote 转义引号反斜杠与控制字符`() {
        assertEquals("\"plain\"", MermaidJavaScript.quote("plain"))
        assertEquals("\"a\\\"b\"", MermaidJavaScript.quote("a\"b"))
        assertEquals("\"a\\\\b\"", MermaidJavaScript.quote("a\\b"))
        assertEquals("\"a\\nb\\rc\\td\\be\\ff\"", MermaidJavaScript.quote("a\nb\rc\td\be\u000Cf"))
        assertEquals("\"\\u0001\"", MermaidJavaScript.quote("\u0001"))
        assertEquals("\"\\u2028\\u2029\"", MermaidJavaScript.quote("\u2028\u2029"))
    }

    @Test
    fun `quote 结果是合法的 JSON 字符串，任意 unicode 都能还原`() {
        val values = listOf("中文图", "emoji 🎉\n第二行", "引号 \" 与反斜杠 \\", "tab\tend", "")
        values.forEach { value ->
            val quoted = MermaidJavaScript.quote(value)
            val parsed = Json.parseToJsonElement(quoted).jsonPrimitive.content
            assertEquals("转义后应能无损还原：$value", value, parsed)
        }
    }

    // ---------- PNG 载荷 ----------

    @Test
    fun `合法 PNG base64 能解出原字节`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val encoded = Base64.getEncoder().encodeToString(png)
        assertArrayEqualsBytes(png, MermaidPng.decodeBase64(encoded))
    }

    @Test
    fun `非法 base64 与错误签名都判失败`() {
        assertNull(MermaidPng.decodeBase64(""))
        assertNull(MermaidPng.decodeBase64("!!!!not-base64!!!!"))
        // base64 合法但不是 PNG：签名校验必须拦住，否则坏数据会被当图写进磁盘缓存。
        assertNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))))
        assertNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 0x50))))
    }

    @Test
    fun `PNG 签名校验`() {
        val valid = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertTrue(MermaidPng.hasPngSignature(valid))
        // 只有签名也是合法 PNG 前缀（真实文件还要有 IHDR，但校验职责只到签名这一层）。
        assertNotNull(MermaidPng.decodeBase64(Base64.getEncoder().encodeToString(valid)))
    }

    private fun assertArrayEqualsBytes(expected: ByteArray, actual: ByteArray?) {
        assertNotNull("应能解出 PNG 字节", actual)
        assertEquals(expected.toList(), actual!!.toList())
    }
}
