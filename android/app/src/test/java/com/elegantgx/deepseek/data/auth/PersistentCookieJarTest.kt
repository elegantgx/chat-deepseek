package com.elegantgx.deepseek.data.auth

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PersistentCookieJarTest {

    private val local: HttpUrl = "http://127.0.0.1:8090/".toHttpUrl()
    private val remote: HttpUrl = "https://chat.example.com/".toHttpUrl()

    private var persisted: StoredCookies? = null
    private var clock = System.currentTimeMillis()

    private val jar = PersistentCookieJar({ persisted }, { persisted = it }, now = { clock })

    @Test
    fun `存入后能取回，并且已经落盘`() {
        jar.saveFromResponse(local, listOf(cookie("chat_deepseek_session=t1; Path=/; Max-Age=3600")))

        assertEquals(listOf("t1"), jar.loadForRequest(local).map { it.value })
        assertNotNull(persisted, "Set-Cookie 之后必须落盘，否则杀进程就丢登录态")
        assertTrue(persisted!!.setCookieFor("127.0.0.1").single().contains("t1"))
    }

    @Test
    fun `同名覆盖，登出后旧值不残留`() {
        jar.saveFromResponse(local, listOf(cookie("chat_deepseek_session=t1; Path=/")))
        jar.saveFromResponse(local, listOf(cookie("chat_deepseek_session=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")))

        assertTrue(jar.loadForRequest(local).isEmpty())
        assertEquals(1, persisted!!.setCookieFor("127.0.0.1").size, "同名 cookie 不能堆两条")
    }

    @Test
    fun `过期 cookie 不再发出去`() {
        jar.saveFromResponse(local, listOf(cookie("old=1; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")))

        assertTrue(jar.loadForRequest(local).isEmpty())
    }

    @Test
    fun `不同 host 不串味`() {
        jar.saveFromResponse(local, listOf(cookie("chat_deepseek_session=t1; Path=/")))
        jar.saveFromResponse(remote, listOf(cookie("chat_deepseek_session=t2; Path=/; Secure", remote)))

        assertEquals(listOf("t1"), jar.loadForRequest(local).map { it.value })
        assertEquals(listOf("t2"), jar.loadForRequest(remote).map { it.value })
    }

    @Test
    fun `clear 会把磁盘上的凭据一起清空`() {
        jar.saveFromResponse(local, listOf(cookie("chat_deepseek_session=t1; Path=/")))

        jar.clear()

        assertTrue(jar.loadForRequest(local).isEmpty())
        assertEquals(StoredCookies(), persisted)
    }

    private fun cookie(header: String, url: HttpUrl = local): Cookie =
        Cookie.parse(url, header) ?: error("测试用 cookie 无法解析：$header")
}
