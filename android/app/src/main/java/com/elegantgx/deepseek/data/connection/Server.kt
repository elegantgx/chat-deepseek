package com.elegantgx.deepseek.data.connection

/**
 * 现在站在哪台服务器上：**本机**，或者一台**远程**（地址是它的组成部分）。
 *
 * 这里刻意没有「第三态 = 还没选」。以前那件事由 `origin: String?` 的 null 兼职，
 * 结果 null 同时表示「本机」和「还没选」，`Route.LocalLogin` 可以和一台远程地址同时存在，
 * 真机上就出现「46 上输本机密码、请求打到远程」。现在：
 *
 * - 本机是一个**具体值** [Local]，不是「没有值」；
 * - 「还没选」是 `Route.server == null`，只出现在 01/02/03 这三屏，跟本机没有关系。
 *
 * 这条区分的用处：任何拿 [Server] 做决策的地方（登录目标、探活、失败落到哪一屏）
 * 都必须把两种情况都写出来，编译器不给「null 顺手当本机」的机会。
 */
sealed interface Server {
    /** 本机：地址恒为回环，界面上没有可显示的服务器地址。 */
    data object Local : Server

    /** 远程自建服务端。[origin] 是规范化后的完整地址（含 scheme 与端口）。 */
    data class Remote(val origin: String) : Server
}

/**
 * 日志与临时脚手架用的短名。地址是用户自己填的、本来就写在屏幕上，不是秘密；
 * 密码不在此列——`describe(effect)` 只打用户名。
 */
fun Server.log(): String = when (this) {
    Server.Local -> "本机"
    is Server.Remote -> origin
}

/** 界面要显示的地址：本机与「还没选」都不显示，返回 null。 */
fun Server?.displayOrigin(): String? = (this as? Server.Remote)?.origin

/** 执行器与网络层要的形状：本机是 null，远程是地址。只在这里做一次转换。 */
fun Server.originOrNull(): String? = when (this) {
    Server.Local -> null
    is Server.Remote -> origin
}
