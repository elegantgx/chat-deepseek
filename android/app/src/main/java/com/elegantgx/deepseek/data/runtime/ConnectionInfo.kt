package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.reply.GenerationSettings
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.data.text.UiText

/**
 * 「现在连着谁」的记账。**不是界面状态**：它随 [ChatRuntime] 里的 store 同生共死，
 * 没连上时全是默认值。
 *
 * 为什么它不该并进 `UiState`：这些字段的寿命由连接决定，而屏的寿命由导航决定。
 * 混在一起时，「退出登录后还显示着上一个用户名」这类 bug 会反复出现——
 * 因为清屏和清连接是两件事，谁也不该顺手把对方清了。
 *
 * 界面读它是为了显示，发送路径读 [settings] 是为了同步拿到思考/搜索开关（不能等一次网络往返）。
 */
data class ConnectionInfo(
    /** 显示用：本机（资源文案）或远程主机名（[UiText.Raw]）；没连上为 null。 */
    val serverLabel: UiText? = null,
    val username: String = "",
    /**
     * 服务端保存的头像（`data:image/...;base64,...` 的 data URL；空串表示没设）。
     * 27 直接显示它；改头像成功后 [ChatRuntime.updateAvatar] 会把新值回填到这里。
     */
    val avatar: String = "",
    /** HTTP 数据面账户的组；本机管理面只允许 Admin/Owner。 */
    val groups: List<String> = emptyList(),
    val hasApiKey: Boolean = false,
    val settings: GenerationSettings = GenerationSettings(),
    /**
     * 服务端保存的完整偏好。界面（13/34/35/36）要显示语言、外观与字号，
     * 所以不能只留 [settings] 里那三个生成开关——那是发送路径要的视图，不是全部。
     * 没连上时是空偏好，主题与字号回落到跟随系统。
     */
    val preferences: Preferences = Preferences.empty(),
    /** 当前连接的目标；没连上为 null。 */
    val target: ServerTarget? = null,
    val profileId: String? = null,
    val accountId: String? = null,
) {
    /** 账户管理（20/21）要求 ipc 管理面登录，而只有 Admin/Owner 能登录管理面。 */
    val canManageAccounts: Boolean
        get() = groups.any { it.equals("Owner", ignoreCase = true) || it.equals("Admin", ignoreCase = true) }
}
