package com.elegantgx.deepseek.ui.screens.chat

import android.content.Context
import com.elegantgx.deepseek.data.model.Message
import com.elegantgx.deepseek.data.model.ReplyStatus

/**
 * 顶栏「静音」按钮 = 全局自动朗诵开关：开着时新回复定稿后自动朗读；关着就是静音。
 *
 * 手动点某条回复的「朗读」是**一次性**的，不改这个开关：播报完、或用户提出下一个问题
 * （发送时本来就会停掉朗读），仍然回到原来的状态（产品文档 §12.3）。
 *
 * 为什么落 SharedPreferences 而不是服务端 `preferences`：这是「这台手机要不要出声」，
 * 换服务器/换账号不该重置；而且 Web 保存设置时只写它认识的键，会把只属于 Android 的键抹掉
 * （`fontSize`/`fontFollowSystem` 已有这个已知行为），音频开关不该被连累。
 * 读写都走同一个进程，`LocaleStore` 也是同一套做法。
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
 * 挑出「这一批消息里哪条回复该被自动朗诵」。
 *
 * 单独拿出来是为了能单测：界面只负责把候选交给朗读器，判定不写在 Composable 里。
 * 规则：
 * - 第一次看到消息（刚打开会话、旋转/重建）只登记已有回复，不重播历史；
 * - 之后只挑**本次新定稿**的回复：生成中、停止、失败、模板都不念；「定稿」按
 *   id + 正文长度认——同一句继续生成（续写）会变长，算新的一次定稿；
 * - 正文为空（没有文本块/只有模板）也不念。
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
