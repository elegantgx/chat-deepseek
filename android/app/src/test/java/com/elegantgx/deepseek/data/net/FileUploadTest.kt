package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.data.files.UploadRequest
import com.elegantgx.deepseek.support.MockServerRule
import com.elegantgx.deepseek.support.apiClient
import com.elegantgx.deepseek.support.meResponse
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileUploadTest {

    @get:org.junit.Rule
    val http = MockServerRule()
    private val server get() = http.server

    @Test(timeout = 15_000)
    fun `图片上传只发 id isImage 与文件本身`() {
        server.enqueue(meResponse("csrf-7"))
        server.enqueue(
            MockResponse().setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"id":"f1","name":"图.png","size":3,"isImage":true,"mimeType":"image/png","createdAt":1}""",
                ),
        )

        val id = runBlocking {
            server.apiClient().uploadFile(UploadRequest("f1", "图.png", true, "image/png", null, byteArrayOf(1, 2, 3)))
        }
        assertEquals("f1", id)

        assertEquals("/api/v1/auth/me", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        val upload = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", upload.method)
        assertEquals("/api/v1/files", upload.path)
        assertEquals("csrf-7", upload.getHeader("X-CSRF-Token"), "写请求必须带 CSRF")
        val contentType = upload.getHeader("Content-Type").orEmpty()
        assertTrue(contentType.startsWith("multipart/form-data"), "id 由服务端保存原件，必须走 multipart")
        val body = upload.body.readUtf8()
        assertTrue(body.contains("name=\"id\""))
        assertTrue(body.contains("f1"))
        assertTrue(body.contains("name=\"isImage\""))
        assertTrue(body.contains("true"))
        assertTrue(body.contains("filename=\"图.png\""), "文件名要原样带上，服务端用它展示")
        assertTrue(!body.contains("name=\"purpose\""), "图片不需要 purpose，服务端按 MIME 判断")
    }

    @Test(timeout = 15_000)
    fun `文档上传带 purpose`() {
        server.enqueue(meResponse("csrf-1"))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json").setBody("""{"id":"d1"}"""))

        val id = runBlocking {
            server.apiClient().uploadFile(
                UploadRequest("d1", "报告.pdf", false, "application/pdf", "rich_layout_recognition", byteArrayOf(9)),
            )
        }
        assertEquals("d1", id)
        server.takeRequest(2, TimeUnit.SECONDS)
        val body = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)).body.readUtf8()
        assertTrue(body.contains("name=\"purpose\""))
        assertTrue(body.contains("rich_layout_recognition"))
    }

    @Test(timeout = 15_000)
    fun `响应里没有 id 时沿用手上的附件 id，上传失败归一成 ApiException`() {
        server.enqueue(meResponse("csrf-1"))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json").setBody("{}"))

        val id = runBlocking {
            server.apiClient().uploadFile(UploadRequest("local-1", "a.txt", false, "text/plain", "user_data", byteArrayOf(1)))
        }
        assertEquals("local-1", id, "附件 id 不能留空，否则消息与原件对不上")

        server.enqueue(meResponse("csrf-2"))
        server.enqueue(
            MockResponse().setResponseCode(413)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"file_too_large","message":"文件超过大小限制"}}"""),
        )
        val error = runCatching {
            runBlocking { server.apiClient().uploadFile(UploadRequest("f1", "big.bin", false, "application/octet-stream", "user_data", byteArrayOf(1))) }
        }.exceptionOrNull()
        assertTrue(error is ApiException, "上传错误要归一，调用方才好分类")
        assertEquals(413, (error as ApiException).status)
        assertEquals("file_too_large", error.code)
        assertNull(fileErrorCode(error), "这不是 file_id 失效，不该触发自动重传")
    }

    @Test(timeout = 15_000)
    fun `下载原件按字节返回且不发 CSRF 预备请求`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody(okio.Buffer().write(png)),
        )

        val bytes = runBlocking { server.apiClient().downloadFile("f1") }
        assertContentEquals(png, bytes)
        val request = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/api/v1/files/f1", request.path)
        assertEquals(1, server.requestCount, "GET 不需要先取 CSRF")
    }

    @Test(timeout = 15_000)
    fun `下载失败仍是 JSON 信封`() {
        server.enqueue(
            MockResponse().setResponseCode(404)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"file_not_found","message":"附件不存在"}}"""),
        )

        val error = runCatching { runBlocking { server.apiClient().downloadFile("gone") } }.exceptionOrNull()
        assertTrue(error is ApiException)
        assertEquals(404, (error as ApiException).status)
        assertEquals("file_not_found", error.code)
        assertEquals("附件不存在", error.message)
    }

}
