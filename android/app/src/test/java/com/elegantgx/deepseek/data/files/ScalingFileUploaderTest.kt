package com.elegantgx.deepseek.data.files

import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 上传前缩放的装饰器语义（`ScalingFileUploader`）。
 *
 * 用 fake scaler 断言「图片走缩放、非图片原样、失败不退回原图」；真机上的解码/EXIF/编码
 * 由 AndroidUploadImageScaler 负责，JVM 上只有 stub，不在这里测。
 */
class ScalingFileUploaderTest {

    private fun imageRequest() =
        UploadRequest("f1", "图.png", true, "image/png", null, byteArrayOf(1, 2, 3))

    private fun textRequest() =
        UploadRequest("f2", "说明.txt", false, "text/plain", "user_data", byteArrayOf(4, 5))

    /** 只记录收到的请求；可以指定返回值或抛错。 */
    private class RecordingUploader : FileUploader {
        val requests = mutableListOf<UploadRequest>()
        var result = "server-id"
        var failure: Throwable? = null

        override suspend fun upload(request: UploadRequest): String {
            requests += request
            failure?.let { throw it }
            return result
        }
    }

    private class FakeScaler(private val transform: (UploadRequest) -> UploadRequest) :
        UploadImageScaler {
        val calls = mutableListOf<UploadRequest>()

        override suspend fun scale(request: UploadRequest): UploadRequest {
            calls += request
            return transform(request)
        }
    }

    @Test
    fun `非图片原样上传，不付解码成本`() = runBlocking {
        val delegate = RecordingUploader()
        val scaler = FakeScaler { error("非图片不该进缩放") }
        val uploader = ScalingFileUploader(delegate, scaler)

        assertEquals("server-id", uploader.upload(textRequest()))
        assertTrue(scaler.calls.isEmpty(), "文本/PDF 不该被解码")
        val sent = delegate.requests.single()
        assertEquals("说明.txt", sent.name)
        assertEquals("text/plain", sent.mimeType)
        assertTrue(sent.bytes.contentEquals(byteArrayOf(4, 5)))
    }

    @Test
    fun `图片先缩放再上传，下游拿到缩放后的请求`() = runBlocking {
        val delegate = RecordingUploader()
        val scaled = UploadRequest("f1", "图.jpg", true, "image/jpeg", null, byteArrayOf(9, 9))
        val uploader = ScalingFileUploader(delegate, FakeScaler { scaled })

        assertEquals("server-id", uploader.upload(imageRequest()))
        assertSame(scaled, delegate.requests.single(), "上传的必须是缩放后的字节与文件名")
    }

    @Test
    fun `缩放失败时这次上传失败，不退回上传原图`() = runBlocking {
        val delegate = RecordingUploader()
        val uploader = ScalingFileUploader(
            delegate,
            FakeScaler { throw IOException("无法解码图片") },
        )

        val error = assertFailsWith<IOException> { uploader.upload(imageRequest()) }
        assertEquals("无法解码图片", error.message)
        assertTrue(
            delegate.requests.isEmpty(),
            "缩放失败必须让上传失败；退回原图会让超限图片混过去，imageSizeChecked 就成了谎话",
        )
    }

    @Test
    fun `下游上传失败原样抛给状态层`() = runBlocking {
        val delegate = RecordingUploader().apply { failure = IOException("网络断了") }
        val uploader = ScalingFileUploader(delegate, FakeScaler { it })

        val error = assertFailsWith<IOException> { uploader.upload(imageRequest()) }
        assertEquals("网络断了", error.message)
        assertEquals(1, delegate.requests.size)
    }

    @Test
    fun `服务端返回的 id 原样带回`() = runBlocking {
        val delegate = RecordingUploader().apply { result = "f1-remote" }
        val uploader = ScalingFileUploader(delegate, FakeScaler { it })
        assertEquals("f1-remote", uploader.upload(imageRequest()))
    }

    @Test
    fun `多张图片的像素处理串行化，网络上传仍各自完成`() = runBlocking {
        // ChatStore 的 uploadSlots 允许 3 个附件并发；一张 4096 级图片在解码/缩放时会同时
        // 持有源图与目标图。这里钉住「解码/缩放最多同时一份」，避免三张大图把堆顶爆。
        val seen = Collections.synchronizedList(mutableListOf<UploadRequest>())
        val delegate = FileUploader { request ->
            seen += request
            request.id
        }
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val scaler = object : UploadImageScaler {
            override suspend fun scale(request: UploadRequest): UploadRequest {
                // 先自增再 CAS 取最大：不要把 incrementAndGet 放进 updateAndGet 的 lambda，
                // 那是可能被重试的，会重复计数。
                val now = active.incrementAndGet()
                maxActive.updateAndGet { maxOf(it, now) }
                try {
                    delay(80)
                    return request
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        val uploader = ScalingFileUploader(delegate, scaler)

        coroutineScope {
            repeat(3) { index ->
                launch(Dispatchers.Default) {
                    uploader.upload(
                        UploadRequest(
                            id = "f$index",
                            name = "图$index.png",
                            isImage = true,
                            mimeType = "image/png",
                            purpose = null,
                            bytes = byteArrayOf(index.toByte()),
                        ),
                    )
                }
            }
        }

        assertEquals(1, maxActive.get(), "像素处理必须串行，否则并发解码会叠加峰值内存")
        assertEquals(3, seen.size, "串行只影响缩放，不该丢掉任何一次上传")
    }
}
