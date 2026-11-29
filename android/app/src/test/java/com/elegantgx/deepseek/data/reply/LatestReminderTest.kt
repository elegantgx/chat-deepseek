package com.elegantgx.deepseek.data.reply

import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 系统信息快照的格式，对应 `src/services/chat/latestReminder.ts`。
 *
 * 五项顺序、分隔符、平台槽都是服务端模板的契约，差一个字模型看到的环境信息就不对；
 * 日期必须按本地时区算，否则东八区凌晨会写成前一天。
 */
class LatestReminderTest {

    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun `中文环境按顺序拼五项且位置为空`() {
        val reminder = LatestReminder.create(
            locale = "zh-CN",
            now = Instant.parse("2026-11-29T02:30:00Z"),
            zone = shanghai,
        )

        assertEquals("2026-11-29,星期日,,App,中文", reminder)
    }

    @Test
    fun `英文环境的星期与语言跟着 locale 走`() {
        val reminder = LatestReminder.create(
            locale = "en-US",
            now = Instant.parse("2026-11-29T02:30:00Z"),
            zone = shanghai,
        )

        assertEquals("2026-11-29,Sunday,,App,English", reminder)
    }

    @Test
    fun `日期按本地时区而不是 UTC`() {
        // UTC 还是 28 日，东八区已经是 29 日凌晨一点。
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
