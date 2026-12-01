package com.elegantgx.deepseek.ui.screens.chat

import com.elegantgx.deepseek.data.model.ChatSession
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.state.linearDoc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 自动朗诵的判定：顶栏开关只决定「要不要播」，播哪一条由 [AutoReadTracker] 说了算。
 *
 * 判据来自产品文档 §12.3：只念本次新定稿的回答；打开旧会话不重播历史；停止/失败/模板不念。
 */
class AutoReadTrackerTest {

    private fun messages(vararg messages: JsonElement): List<Message> =
        ChatSession.from(linearDoc("s1", messages.toList())).visibleMessages

    private fun assistant(id: String, status: String, vararg texts: String): JsonElement = buildJsonObject {
        put("id", id)
        put("role", "assistant")
        put("status", status)
        put("createdAt", 1)
        put(
            "blocks",
            JsonArray(texts.map { text -> buildJsonObject { put("type", "text"); put("text", text) } }),
        )
    }

    private fun template(id: String): JsonElement = buildJsonObject {
        put("id", id)
        put("role", "assistant")
        put("status", "done")
        put("createdAt", 1)
        put(
            "blocks",
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("type", "text")
                        put("text", "抱歉，这个我无法回答。")
                        put("isTemplate", true)
                    },
                ),
            ),
        )
    }

    private fun user(id: String): JsonElement = buildJsonObject {
        put("id", id)
        put("role", "user")
        put("content", "你好")
        put("createdAt", 1)
    }

    @Test
    fun `刚打开会话时只登记历史，不重播旧回答`() {
        val tracker = AutoReadTracker()
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "done", "旧回答"))))
    }

    @Test
    fun `新定稿的回复会被选中`() {
        val tracker = AutoReadTracker()
        tracker.next(messages(user("q1"), assistant("a1", "done", "旧回答")))

        val candidate = tracker.next(
            messages(
                user("q1"),
                assistant("a1", "done", "旧回答"),
                user("q2"),
                assistant("a2", "done", "新回答"),
            ),
        )
        assertEquals("a2", candidate?.id)
    }

    @Test
    fun `同一条回复只会被念一次`() {
        val tracker = AutoReadTracker()
        tracker.next(messages(user("q1")))
        val all = messages(user("q1"), assistant("a1", "done", "回答"))

        assertEquals("a1", tracker.next(all)?.id)
        assertNull(tracker.next(all), "已在念/已念过的那条不能因为重组再念一遍")
    }

    @Test
    fun `停止 失败 空正文与模板都不念`() {
        val tracker = AutoReadTracker()
        tracker.next(messages(user("q1")))

        val settled = tracker.next(
            messages(
                user("q1"),
                assistant("stopped", "stopped", "半句"),
                assistant("failed", "error", "出错了"),
                assistant("empty", "done"),
                template("refused"),
                assistant("streaming", "streaming", "正在写"),
            ),
        )
        assertNull(settled)
    }

    @Test
    fun `流式中的回复等到定稿那一次才念`() {
        // 刚发出提问时组合里已经有一个占位回复；不能把它当「见过」，否则定稿时就不念了。
        val tracker = AutoReadTracker()
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "pending"))))
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "streaming", "半句"))))

        val candidate = tracker.next(messages(user("q1"), assistant("a1", "done", "写完了")))
        assertEquals("a1", candidate?.id)
    }

    @Test
    fun `停止后继续生成的定稿照样念`() {
        val tracker = AutoReadTracker()
        // 打开会话时它已经是 stopped：不登记成「念过」，等用户续写。
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "stopped", "半句"))))
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "streaming", "半句更多"))))

        val candidate = tracker.next(messages(user("q1"), assistant("a1", "done", "半句更多")))
        assertEquals("a1", candidate?.id)
    }

    @Test
    fun `续写变长后算新的一次定稿`() {
        val tracker = AutoReadTracker()
        tracker.next(messages(user("q1")))
        assertEquals("a1", tracker.next(messages(user("q1"), assistant("a1", "done", "前半句")))?.id)
        assertEquals(
            "a1",
            tracker.next(messages(user("q1"), assistant("a1", "done", "前半句后半句")))?.id,
            "max_tokens 结束后继续生成，新的定稿也要念",
        )
        assertNull(tracker.next(messages(user("q1"), assistant("a1", "done", "前半句后半句"))))
    }

    @Test
    fun `一次出现多条新定稿时挑最前面一条`() {
        val tracker = AutoReadTracker()
        tracker.next(messages(user("q1")))

        val candidate = tracker.next(
            messages(
                user("q1"),
                assistant("a1", "done", "第一个"),
                assistant("a2", "done", "第二个"),
            ),
        )
        assertEquals("a1", candidate?.id)
    }
}
