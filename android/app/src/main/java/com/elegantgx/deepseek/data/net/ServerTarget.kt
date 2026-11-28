package com.elegantgx.deepseek.data.net

/**
 * 数据面要连哪儿。
 *
 * 两种档案的区别只有一件事：**本机的地址是运行时才知道的**（`serve` 监听 `127.0.0.1:0`，
 * 端口每次启动都变），所以 [Local] 的地址必须由 ipc 在启动后回报，不能来自配置文件；
 * [Remote] 的 origin 是用户填的、存档的，进程重启也不变。
 *
 * 注意 cookie 不区分端口：凭据按 host 存，本机换端口不影响登录态（见 PersistentCookieJar）。
 */
sealed interface ServerTarget {

    /** 拼 API 路径用，结尾不带 `/`。 */
    val baseUrl: String

    /** 内置服务，[listen] 形如 `127.0.0.1:33389`。 */
    data class Local(val listen: String) : ServerTarget {
        override val baseUrl: String = "http://$listen"
    }

    /** 远程自建服务端，[origin] 形如 `https://chat.example.com`。 */
    data class Remote(val origin: String) : ServerTarget {
        override val baseUrl: String = origin.trimEnd('/')
    }
}
