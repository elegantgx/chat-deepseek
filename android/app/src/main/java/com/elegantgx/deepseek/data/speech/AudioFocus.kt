package com.elegantgx.deepseek.data.speech

/**
 * 播放器需要区分的音频焦点变化。
 *
 * 不直接把 `AudioManager.AUDIOFOCUS_*` 常量带进播放器：那些是 android.media 的东西，
 * JVM 单测里只有 stub，暂停/降音量这些分支就没法测。数据层做一次翻译，
 * 播放器只认这四种语义。
 */
enum class FocusChange {
    /** 重新拿到焦点（例如短暂失焦结束、其它应用播完）。 */
    GAIN,

    /** 永久失焦：让出音频，停止播放并释放轨道。 */
    LOSS,

    /** 短暂失焦：暂停，焦点回来再继续。 */
    LOSS_TRANSIENT,

    /** 只要求降低音量（导航播报、提示音之类），不暂停。 */
    DUCK,
}

/**
 * 音频焦点申请。真机上由 [AndroidAudioFocus] 用 AudioManager 实现，单测里换 fake。
 *
 * 契约：
 * - [request] 返回 false 表示没拿到焦点，**调用方不能建 AudioTrack**；
 * - 拿到之后焦点变化要通过 `onChange` 回调过来（真机是主线程），直到 [abandon]；
 * - [abandon] 必须幂等：停止、正常读完、异常、页面释放四条收尾路径都会调，
 *   旧实现里还有「先停旧再申请新」的连续拒绝场景。
 */
interface AudioFocus {

    fun request(onChange: (FocusChange) -> Unit): Boolean

    fun abandon()
}
