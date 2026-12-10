package com.elegantgx.deepseek.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowseUrlTest {

    @Test
    fun `http 与 https 的绝对地址放行`() {
        assertEquals("https://a.example/x?y=1", browseUrlOrNull("https://a.example/x?y=1"))
        assertEquals("http://127.0.0.1:8080/a", browseUrlOrNull("http://127.0.0.1:8080/a"))
        assertEquals("https://a.example:8443/x", browseUrlOrNull("https://a.example:8443/x"))
    }

    @Test
    fun `非网页 scheme、空串与相对地址一律拒绝`() {
        assertNull(browseUrlOrNull(" javascript:alert(1)"))
        assertNull(browseUrlOrNull("file:///etc/passwd"))
        assertNull(browseUrlOrNull("content://x"))
        assertNull(browseUrlOrNull("data:text/html,x"))
        assertNull(browseUrlOrNull("intent://x"))
        assertNull(browseUrlOrNull(""))
        assertNull(browseUrlOrNull("   "))
        assertNull(browseUrlOrNull("example.com"))
        assertNull(browseUrlOrNull("/relative"))
        assertNull(browseUrlOrNull("https://"))
    }

    @Test
    fun `首尾空白先 trim 再判定`() {
        assertEquals("https://a.example/x", browseUrlOrNull("  https://a.example/x  "))
        assertEquals("http://127.0.0.1:8080/a", browseUrlOrNull("\thttp://127.0.0.1:8080/a\n"))
        assertNull(browseUrlOrNull("  javascript:alert(1)  "))
    }
}
