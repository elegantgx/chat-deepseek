package com.elegantgx.deepseek.data.reply

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class LatestReminderTest {

    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun `中文按顺序拼五项且位置为空，英文的星期与语言跟着 locale 走`() {
        assertEquals(
            "2026-11-29,星期日,,App,中文",
            LatestReminder.create(locale = "zh-CN", now = Instant.parse("2026-11-29T02:30:00Z"), zone = shanghai),
        )
        assertEquals(
            "2026-11-29,Sunday,,App,English",
            LatestReminder.create(locale = "en-US", now = Instant.parse("2026-11-29T02:30:00Z"), zone = shanghai),
        )
    }

    @Test
    fun `日期按本地时区而不是 UTC`() {
        val instant = Instant.parse("2026-11-28T17:00:00Z")
        val local = LatestReminder.create("zh-CN", instant, shanghai)
        val utc = LatestReminder.create("zh-CN", instant, ZoneId.of("UTC"))

        assertTrue(local.startsWith("2026-11-29,"), "本地日历日：$local")
        assertTrue(utc.startsWith("2026-11-28,"), "UTC 日历日：$utc")
        assertNotEquals(local, utc)
    }

    @Test
    fun `位置与平台槽可替换`() {
        val reminder = LatestReminder.create(
            locale = "zh-CN",
            now = Instant.parse("2026-11-29T02:30:00Z"),
            zone = shanghai,
            platform = "Web",
            location = "浙江",
        )

        assertEquals("2026-11-29,星期日,浙江,Web,中文", reminder)
    }
}
