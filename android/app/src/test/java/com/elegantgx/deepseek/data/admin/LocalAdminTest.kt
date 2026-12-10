package com.elegantgx.deepseek.data.admin

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ipc.IpcError
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LocalAdminTest {

    private class FakeAdminApi(
        private val handler: (String, Map<String, Any?>) -> String,
    ) : AdminApi {
        val calls = mutableListOf<Pair<String, Map<String, Any?>>>()

        override suspend fun call(method: String, params: Map<String, Any?>): String {
            calls += method to params.toMap()
            return handler(method, params)
        }
    }

    private fun apiWith(handler: (String, Map<String, Any?>) -> String): Pair<LocalAdmin, FakeAdminApi> {
        val api = FakeAdminApi(handler)
        return LocalAdmin(api) to api
    }

    @Test
    fun `创建成员时省略 groups`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        val result = admin.addAccount(" bob ", "12345678", admin = false)

        assertIs<AdminResult.Ok<Unit>>(result)
        assertEquals("account.add", api.calls.single().first)
        val params = api.calls.single().second
        assertEquals("bob", params["username"])
        assertFalse(params.containsKey("groups"))
    }

    @Test
    fun `创建管理员时带 groups Admin`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        admin.addAccount("bob", "12345678", admin = true)

        assertEquals(listOf("Admin"), api.calls.single().second["groups"])
    }

    @Test
    fun `密码不足 8 位在本地拒绝且不发请求`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        val result = admin.addAccount("bob", "1234567", admin = false)

        assertIs<AdminResult.Failed>(result)
        assertEquals(UiText.res(R.string.android_password_min), result.message)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun `权限错误保留服务端的 detail`() = runBlocking {
        val (admin, _) = apiWith { _, _ ->
            throw IpcError("permission_denied", "只有 Owner 可以指定组")
        }

        val result = admin.accounts()

        assertIs<AdminResult.Failed>(result)
        assertEquals(UiText.raw("只有 Owner 可以指定组"), result.message)
    }

    @Test
    fun `管理面未登录或过期时不冒充权限不足`() = runBlocking {
        for (detail in listOf("需要先登录", "密码错误")) {
            val (admin, _) = apiWith { _, _ -> throw IpcError("unauthenticated", detail) }
            val result = admin.accounts()
            assertIs<AdminResult.Failed>(result)
            assertEquals(UiText.res(R.string.android_admin_not_logged_in), result.message)
        }
    }

    @Test
    fun `服务端明确没有 CLI 权限时才说权限不足`() = runBlocking {
        val (admin, _) = apiWith { _, _ ->
            throw IpcError("unauthenticated", "该账户没有 CLI 管理权限")
        }

        val result = admin.accounts()

        assertIs<AdminResult.Failed>(result)
        assertEquals(UiText.res(R.string.android_admin_manage_restricted), result.message)
    }

    @Test
    fun `主机参数用 system_status 的真实监听地址`() = runBlocking {
        val (admin, _) = apiWith { method, _ ->
            when (method) {
                "config.get" -> """
                    {"dataDir":"/data/user/0/app/files/data",
                     "listen":"127.0.0.1:0",
                     "apiOrigin":"https://api.deepseek.com",
                     "backupDir":"/data/user/0/app/files/data/backups",
                     "version":"0.1.5-official0.1.4"}
                """.trimIndent()
                "system.status" -> """{"service":{"listen":"127.0.0.1:35417"}}"""
                else -> error("unexpected $method")
            }
        }

        val result = admin.host()

        assertIs<AdminResult.Ok<HostView>>(result)
        assertEquals("127.0.0.1:35417", result.value.listen)
        assertEquals("https://api.deepseek.com", result.value.apiOrigin)
        assertEquals("0.1.5-official0.1.4", result.value.version)
    }

    @Test
    fun `保存主机参数时把空备份目录原样发出去`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        val result = admin.setHost(" https://api.deepseek.com ", " ")

        assertIs<AdminResult.Ok<Unit>>(result)
        assertEquals("config.set", api.calls.single().first)
        assertEquals("https://api.deepseek.com", api.calls.single().second["apiOrigin"])
        assertEquals("", api.calls.single().second["backupDir"])
    }

    @Test
    fun `备份目录不是绝对路径时本地拒绝`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        val result = admin.setHost("https://api.deepseek.com", "backups")

        assertIs<AdminResult.Failed>(result)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun `恢复与删除只带一个 file 参数`() = runBlocking {
        val (admin, api) = apiWith { _, _ -> """{"ok":true}""" }

        admin.restoreBackup("chat-deepseek-20261126-021400.zip")
        admin.deleteBackup("chat-deepseek-20261126-021400.zip")

        assertEquals(listOf("backup.restore", "backup.delete"), api.calls.map { it.first })
        for ((_, params) in api.calls) {
            assertEquals("chat-deepseek-20261126-021400.zip", params["file"])
            assertEquals(1, params.size)
        }
    }
}
