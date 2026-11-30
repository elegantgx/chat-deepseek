package com.elegantgx.deepseek.data.auth

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 会落盘的 CookieJar，**每个账号一个实例**（见 `docs/android-product.md` §3：cookie 不区分端口，
 * 共用一套必然串味）。
 *
 * 内存里只缓存当前账号的一份；真正的持久化交给 [persist]（由 [CredentialStore] 加密写盘）。
 * 读盘用 [load] 而不是构造时注入，是为了「进程里第一个请求之前才解密」——解密要碰 Keystore，
 * 不该在 Application 启动时阻塞。
 */
class PersistentCookieJar(
    private val load: () -> StoredCookies?,
    private val persist: (StoredCookies) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : CookieJar {

    private var state: StoredCookies? = null

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) {
            return
        }
        // 同名覆盖而不是追加：登出会下发一个过期了的同名 cookie，必须让新的顶掉旧的，
        // 否则旧 cookie 会永远留在磁盘上，登出等于没登出。
        val merged = LinkedHashMap<String, String>()
        current().setCookieFor(url.host).forEach { header ->
            Cookie.parse(url, header)?.let { merged[it.name] = header }
        }
        cookies.forEach { merged[it.name] = it.toString() }

        val next = current().replacing(url.host, merged.values.toList())
        state = next
        persist(next)
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        current()
            .setCookieFor(url.host)
            .mapNotNull { Cookie.parse(url, it) }
            // Cookie.matches 只判 Domain/Path/Secure，过期要自己判：过期的不能发出去。
            .filter { it.expiresAt > now() }

    /** 当前内容的快照，供上层连同「服务端会话过期时间」一起加密落盘。 */
    @Synchronized
    fun snapshot(): StoredCookies = current()

    /**
     * 用另一份 cookie 整体替换，并立即落盘。
     *
     * 登录时先用临时 jar 发请求，拿到服务端 `user.id` 之后才把 cookie 搬到以真实 ID
     * 命名的 jar 里——否则「登录前还不知道账号 ID」就只能往一个固定槽里写，
     * 多个本机账号会互相覆盖。
     */
    @Synchronized
    fun replace(cookies: StoredCookies) {
        state = cookies
        persist(cookies)
    }

    /** 退出登录、401、切换账号：清空并让磁盘上的凭据一并消失。 */
    @Synchronized
    fun clear() {
        val empty = StoredCookies()
        state = empty
        persist(empty)
    }

    private fun current(): StoredCookies =
        state ?: (load() ?: StoredCookies()).also { state = it }
}
