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

/**
 * 管理面动作层的契约：参数怎么拼、错误怎么归一。
 *
 * 真实现要拉起 ipc 子进程，JVM 上跑不了；这里用 fake [AdminApi] 把「请求形状」钉住。
 * 重点是两条容易回归的规则：
 * 1. 成员必须**省略** groups（传 `["User"]` 反而要 Owner）；
 * 2. 本地校验失败要返回 [AdminResult.Failed]，不能把异常抛给界面协程（会闪退）。
 */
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
    fun `账户列表解析角色与当前账户`() = runBlocking {
        val (admin, _) = apiWith { _, _ ->
            """
            {"accounts":[
              {"id":"u1","username":"gx","groups":["User","Owner"],"self":true,
               "createdAt":"2026-11-02T09:14:00+08:00"},
              {"id":"u2","username":"alice","groups":["User"]}
            ]}
            """.trimIndent()
        }

        val result = admin.accounts()

        assertIs<AdminResult.Ok<List<LocalAccount>>>(result)
        assertEquals(2, result.value.size)
        assertEquals(AccountRole.OWNER, result.value[0].role)
        assertTrue(result.value[0].isCurrent)
        assertEquals(AccountRole.USER, result.value[1].role)
        assertFalse(result.value[1].isCurrent)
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

    // 「需要先登录」不是权限结论：管理面登录态过期/ipc 重启也是这句。
    // 以前把它翻成「没有管理权限」，真机上让 Owner 以为自己被降权。
    @Test
    fun `管理面未登录时不冒充权限不足`() = runBlocking {
        val (admin, _) = apiWith { _, _ ->
            throw IpcError("unauthenticated", "需要先登录")
        }

        val result = admin.accounts()

        assertIs<AdminResult.Failed>(result)
        assertEquals(UiText.res(R.string.android_admin_not_logged_in), result.message)
    }

    @Test
    fun `管理面过期不贴登录场景的密码错误`() = runBlocking {
        val (admin, _) = apiWith { _, _ ->
            throw IpcError("unauthenticated", "密码错误")
        }

        val result = admin.accounts()

        assertIs<AdminResult.Failed>(result)
        assertEquals(UiText.res(R.string.android_admin_not_logged_in), result.message)
    }

    // 只有服务端明确说「没有 CLI 管理权限」才翻成权限不足。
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
