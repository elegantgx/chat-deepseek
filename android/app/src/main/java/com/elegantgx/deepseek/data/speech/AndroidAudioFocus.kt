package com.elegantgx.deepseek.data.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * AudioManager 实现。
 *
 * minSdk 26，所以只用 26 起可用的 [AudioFocusRequest]（旧版 `requestAudioFocus(listener, streamType)`
 * 是 deprecated 的重载），不需要为低版本留分支。
 *
 * 焦点请求的 AudioAttributes 与 [AudioTrackSink] 必须一致（媒体 / 语音）：AudioManager
 * 是拿这份属性判断「这是哪类播放」的，两边不一致会让系统按两条不同的播放来协调，
 * 该让的焦点让不出来。
 */
class AndroidAudioFocus(context: Context) : AudioFocus {

    // 用 applicationContext：AudioManager 是系统服务，持有 Activity 只会拖住页面，
    // 而且焦点回调可能在页面销毁后才到。
    private val manager: AudioManager =
        context.applicationContext.getSystemService(AudioManager::class.java)

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** 当前持有的焦点请求；null 表示没有持有，[abandon] 靠它保证幂等。 */
    private var request: AudioFocusRequest? = null

    override fun request(onChange: (FocusChange) -> Unit): Boolean {
        // 同一个 AudioFocusRequest 不能重复申请，先放掉可能残留的请求。
        abandon()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                // 只在需要时回调：GAIN_TRANSIENT 等事件不是本请求的语义（申请的是永久 GAIN），
                // 猜一个动作比忽略更危险。
                focusChangeOf(change)?.let(onChange)
            }
            .build()
        val granted = try {
            manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: Exception) {
            // 音频服务异常按「没拿到焦点」处理：宁可这次不播，也不要让异常冒到界面线程。
            false
        }
        if (!granted) {
            // 没拿到就什么都不留：调用方据此不建轨道，也不会再调 abandon。
            return false
        }
        request = focus
        return true
    }

    override fun abandon() {
        val focus = request ?: return
        request = null
        try {
            manager.abandonAudioFocusRequest(focus)
        } catch (_: Exception) {
            // 停止/页面销毁的收尾不能被一次 binder 异常打断；焦点已经没了补救动作。
        }
    }

    private fun focusChangeOf(change: Int): FocusChange? = when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> FocusChange.GAIN
        AudioManager.AUDIOFOCUS_LOSS -> FocusChange.LOSS
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusChange.LOSS_TRANSIENT
        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusChange.DUCK
        else -> null
    }
}
