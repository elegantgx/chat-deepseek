package com.elegantgx.deepseek.data.net

/**
 * `/api/v1` 的失败分类。上层只需要区分三件事：需要重新登录、这个操作被拒、网络不通。
 *
 * [status] 为 0 表示请求没走到服务端（连接失败、超时）。
 */
class ApiException(
    val status: Int,
    /** 服务端信封里的 `error.code`，例如 `invalid_csrf`、`version_conflict`；没拿到就是空串。 */
    val code: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    val isUnauthorized: Boolean get() = status == 401
    val isNetwork: Boolean get() = status == 0

    companion object {
        fun network(cause: Throwable) = ApiException(
            status = 0,
            code = "network",
            message = "连不上服务器：${cause.message ?: cause.javaClass.simpleName}",
            cause = cause,
        )
    }
}
