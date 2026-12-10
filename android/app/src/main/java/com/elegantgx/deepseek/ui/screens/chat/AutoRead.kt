package com.elegantgx.deepseek.ui.screens.chat

import android.content.Context
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus

/**
 * 顶栏「静音」= 全局自动朗诵开关；手动朗读某条回复是一次性的，不改开关。
 * 落 SharedPreferences 而不是服务端 preferences：这是「这台手机要不要出声」，换账号/服务器
 * 不该重置，也不会被 Web 保存设置时抹掉未知键。
 */
internal class AutoReadPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 默认关（静音）：以前只有手动朗读，不能让升级后的用户一打开就被念。 */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    private companion object {
        const val PREFS_NAME = "android_auto_read"
        const val KEY_ENABLED = "enabled"
    }
}

/**
 * 挑出这一批消息里该自动朗诵的回复（纯函数，便于单测）：第一次看到只登记不重播；
 * 之后只挑本次新定稿的（生成中/停止/失败/模板不念，「定稿」按 id + 正文长度认）。
 */
internal class AutoReadTracker {

    /** 已经念过的「定稿」：回复 id + 正文长度。同一 id 续写变长后算新的一次。 */
    private val read = HashSet<String>()
    private var primed = false

    fun next(messages: List<Message>): Message.Assistant? {
        val firstLook = !primed
        primed = true
        var candidate: Message.Assistant? = null
        for (reply in messages.filterIsInstance<Message.Assistant>()) {
            if (reply.status != ReplyStatus.DONE) {
                continue
            }
            val text = replyPlainText(reply)
            if (text.isEmpty()) {
                continue
            }
            if (!read.add("${reply.id}:${text.length}")) {
                continue
            }
            if (candidate == null) {
                candidate = reply
            }
        }
        // 第一次看到的那批是历史（打开旧会话/重建），不能补念。
        return if (firstLook) null else candidate
    }
}
