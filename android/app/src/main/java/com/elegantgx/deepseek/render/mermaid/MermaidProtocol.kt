package com.elegantgx.deepseek.render.mermaid

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/**
 * JS → 原生的桥消息。页面只有三种回传：
 * - `prepared`：SVG 已渲染出来，带内容尺寸，原生据此算 canvas 像素；
 * - `encoded`：PNG 的 base64 载荷；
 * - `error`：失败分类 + 诊断信息。
 */
internal sealed interface MermaidBridgeEvent {
    class Prepared(val svgWidth: Float, val svgHeight: Float) : MermaidBridgeEvent

    class Encoded(val base64: String) : MermaidBridgeEvent

    class Error(val failure: MermaidFailure, val message: String) : MermaidBridgeEvent
}

/**
 * 桥协议解析。字段与 `assets/mermaid/index.html` 的 `emit()` 一一对应：
 *
 * ```json
 * {"type":"prepared","width":108,"height":358}
 * {"type":"encoded","base64":"iVBORw0KGgo..."}
 * {"type":"error","kind":"parse","message":"Parse error on line 2 ..."}
 * ```
 *
 * 解析失败返回 null：调用方把「无法解析的回传」也归到失败，绝不能让协程一直等超时。
 */
internal object MermaidBridgeProtocol {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseEvent(rawPayload: String): MermaidBridgeEvent? = runCatching {
        val payload = json.parseToJsonElement(rawPayload).jsonObject
        when (payload["type"]?.jsonPrimitive?.contentOrNull) {
            "prepared" -> {
                val width = payload["width"]?.jsonPrimitive?.floatOrNull
                val height = payload["height"]?.jsonPrimitive?.floatOrNull
                if (width == null || height == null) null else MermaidBridgeEvent.Prepared(width, height)
            }

            "encoded" -> payload["base64"]?.jsonPrimitive?.contentOrNull
                ?.let { MermaidBridgeEvent.Encoded(it) }

            "error" -> {
                val kind = payload["kind"]?.jsonPrimitive?.contentOrNull
                val message = payload["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
                MermaidBridgeEvent.Error(MermaidFailure.fromKind(kind), message)
            }

            else -> null
        }
    }.getOrNull()
}

/**
 * 调页面 JS 的脚本字符串。
 *
 * 源码可能包含引号、反斜杠、换行、emoji——直接拼进 `evaluateJavascript` 会把脚本截断，
 * 所以统一按 JSON 字符串字面量转义（JSON 字符串是 JS 字符串字面量的子集）。
 */
internal object MermaidJavaScript {
    fun prepareCall(requestId: Int, code: String, dark: Boolean): String {
        val theme = if (dark) "dark" else "default"
        return "window.dshMermaid.prepare($requestId, ${quote(code)}, ${quote(theme)})"
    }

    fun rasterizeCall(requestId: Int, widthPx: Int, heightPx: Int): String =
        "window.dshMermaid.rasterize($requestId, $widthPx, $heightPx)"

    /** 生成合法的 JS/JSON 字符串字面量（含首尾引号）。 */
    fun quote(value: String): String = buildString(value.length + 16) {
        append('"')
        value.forEach { ch ->
            when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch == '\b' -> append("\\b")
                ch == '\u000C' -> append("\\f")
                // U+2028/U+2029 在较老的 JS 引擎里算行终止符，会把语句截断；JSON 转义最稳。
                ch == '\u2028' -> append("\\u2028")
                ch == '\u2029' -> append("\\u2029")
                ch < ' ' -> appendUnicodeEscape(ch.code)
                else -> append(ch)
            }
        }
        append('"')
    }

    private fun StringBuilder.appendUnicodeEscape(code: Int) {
        append("\\u")
        append(HEX_DIGITS[code ushr 12 and 0x0F])
        append(HEX_DIGITS[code ushr 8 and 0x0F])
        append(HEX_DIGITS[code ushr 4 and 0x0F])
        append(HEX_DIGITS[code and 0x0F])
    }

    private const val HEX_DIGITS = "0123456789abcdef"
}

/**
 * canvas `toDataURL('image/png')` 的 base64 载荷 → PNG 字节。
 *
 * 解码后再校验 PNG 签名：JS 侧理论上不会给别的格式，但拿到 0 字节/坏数据时
 * 提前判失败比交给 `BitmapFactory` 更清楚，也不会把坏缓存写进磁盘。
 */
internal object MermaidPng {
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    fun decodeBase64(base64Payload: String): ByteArray? {
        if (base64Payload.isEmpty()) return null
        val bytes = runCatching { Base64.getDecoder().decode(base64Payload) }.getOrNull() ?: return null
        return bytes.takeIf { hasPngSignature(it) }
    }

    fun hasPngSignature(bytes: ByteArray): Boolean {
        if (bytes.size < PNG_SIGNATURE.size) return false
        return PNG_SIGNATURE.indices.all { index -> bytes[index] == PNG_SIGNATURE[index] }
    }
}
