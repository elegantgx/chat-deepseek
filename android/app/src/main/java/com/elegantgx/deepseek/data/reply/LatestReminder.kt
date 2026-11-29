package com.elegantgx.deepseek.data.reply

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * 本轮请求的系统信息快照，对应 `src/services/chat/latestReminder.ts` 的 `createLatestReminder`。
 *
 * 五项用英文逗号连接、顺序固定，服务端按模板解析：日期、星期、位置、平台、语言。
 * 平台槽由服务端（其实是上游 Chat Engine）校验，**只接受 `App` 和 `Web`**；
 * 真机自检第一版写 `Android` 被上游以 400 拒绝（错误原文点名这两个值）。
 * Android 客户端属于 `App` 这一类，所以这里写 `App`，不是把 Android 特有信息塞进去。
 * 位置暂时为空——Android 还没有定位与地区选择，空串是协议允许的「不知道」。
 *
 * 日期与星期必须用**设备本地时区**：用 UTC 会在东八区凌晨把日期算成前一天。
 */
object LatestReminder {

    /** Web 端用 `formatDate` 拼的是本地日历日，不是 UTC 日期。 */
    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun create(
        locale: String,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        platform: String = "App",
        location: String = "",
    ): String {
        val time = now.atZone(zone)
        return listOf(
            time.format(DATE),
            // `Intl.DateTimeFormat(locale, {weekday:'long'})` 的本意就是「这一天在当地叫什么」。
            time.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.forLanguageTag(locale)),
            location,
            platform,
            language(locale),
        ).joinToString(",")
    }

    /** `latestReminderLanguage` 在 zh/en 两套词表里分别是「中文」和 `English`。 */
    private fun language(locale: String): String =
        if (locale.substringBefore('-').equals("zh", ignoreCase = true)) "中文" else "English"
}
