package com.elegantgx.deepseek.data.runtime

import com.elegantgx.deepseek.data.net.ServerTarget
import com.elegantgx.deepseek.data.reply.GenerationSettings

/**
 * 连接层的快照（界面只读这个，读不到 [com.elegantgx.deepseek.data.state.ChatStore] 的内部竞态旗标）。
 *
 * 只有三个阶段：还在判断（[Phase.Starting]）、需要用户登录（[Phase.NeedsConnect]）、已就绪（[Phase.Ready]）。
 * 失败不单独成阶段——它总是「需要登录 + 一句原因」，所以界面只有一处错误展示位。
 */
data class RuntimeState(
    val phase: Phase = Phase.Starting,
    /** 正在连接/登录/恢复：界面据此禁用按钮，避免连点建出两条连接。 */
    val busy: Boolean = false,
    /** 显示用的服务器名："本机" 或远程主机名。 */
    val serverLabel: String = "",
    val username: String = "",
    val hasApiKey: Boolean = false,
    /** 最近一次失败的中文原因；成功后清空。 */
    val error: String? = null,
    /** 发送路径要同步读的开关（登录后从服务端设置填一次）。 */
    val settings: GenerationSettings = GenerationSettings(),
    /** 当前连接的目标；没连上为 null。 */
    val target: ServerTarget? = null,
    val profileId: String? = null,
    val accountId: String? = null,
) {
    enum class Phase { Starting, NeedsConnect, Ready }
}
