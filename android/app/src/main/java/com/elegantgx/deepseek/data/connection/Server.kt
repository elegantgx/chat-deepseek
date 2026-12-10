package com.elegantgx.deepseek.data.connection

/**
 * 现在站在哪台服务器上：**本机** [Local]，或者一台**远程** [Remote]。
 *
 * 刻意没有「第三态 = 还没选」：本机是具体值，不是 null；「还没选」由 `Route.server == null`
 * 表示。这样「本机屏 + 远程地址」在类型上写不出来，编译器不给「null 顺手当本机」的机会。
 */
sealed interface Server {
    /** 本机：地址恒为回环，界面上没有可显示的服务器地址。 */
    data object Local : Server

    /** 远程自建服务端。[origin] 是规范化后的完整地址（含 scheme 与端口）。 */
    data class Remote(val origin: String) : Server
}

/** 界面要显示的地址：本机与「还没选」都不显示，返回 null。 */
fun Server?.displayOrigin(): String? = (this as? Server.Remote)?.origin
