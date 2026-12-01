package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 43 站内浏览的地址判据：WebView 首载与「用浏览器打开」都吃同一个结果，
 * 所以这里只钉纯函数，不碰 Compose，也不需要设备（与 `ChatTextTest` 同一类）。
 */
class BrowseUrlTest {

    @Test
    fun `http 与 https 的绝对地址放行`() {
        assertEquals("https://a.example/x?y=1", browseUrlOrNull("https://a.example/x?y=1"))
        // 本机 serve 与局域网调试地址都走明文 http + 端口，必须放行。
        assertEquals("http://127.0.0.1:8080/a", browseUrlOrNull("http://127.0.0.1:8080/a"))
        assertEquals("https://a.example:8443/x", browseUrlOrNull("https://a.example:8443/x"))
    }

    @Test
    fun `非网页 scheme 一律拒绝`() {
        // 这些地址能让 WebView 执行脚本、读本地文件或跳出 App，站内浏览一只都不放。
        assertNull(browseUrlOrNull(" javascript:alert(1)"))
        assertNull(browseUrlOrNull("file:///etc/passwd"))
        assertNull(browseUrlOrNull("content://x"))
        assertNull(browseUrlOrNull("data:text/html,x"))
        assertNull(browseUrlOrNull("intent://x"))
    }

    @Test
    fun `空串、相对路径与没有 scheme 的地址都拒绝`() {
        assertNull(browseUrlOrNull(""))
        assertNull(browseUrlOrNull("   "))
        // 没有 scheme 的「主机名」在 URI 里只是相对路径，WebView 也无从加载。
        assertNull(browseUrlOrNull("example.com"))
        assertNull(browseUrlOrNull("/relative"))
        // 只有 scheme、没有 host：解析直接抛异常，当非法。
        assertNull(browseUrlOrNull("https://"))
    }

    @Test
    fun `首尾空白先 trim 再判定`() {
        assertEquals("https://a.example/x", browseUrlOrNull("  https://a.example/x  "))
        assertEquals("http://127.0.0.1:8080/a", browseUrlOrNull("\thttp://127.0.0.1:8080/a\n"))
        // trim 掉空白后仍是非网页 scheme，不能因为「先 trim 了」就放行。
        assertNull(browseUrlOrNull("  javascript:alert(1)  "))
    }
}
