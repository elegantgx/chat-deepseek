package com.elegantgx.deepseek.data.net

import com.elegantgx.deepseek.data.text.UiText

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
    /**
     * 本地已经知道该跟用户说什么时带上它（例如「登录成功但会话立刻失效」），
     * 界面优先用它，`message` 只留给日志。服务端给的 message 仍是 `Raw` 透出。
     */
    val uiText: UiText? = null,
) : Exception(message, cause) {

    val isUnauthorized: Boolean get() = status == 401
    val isNetwork: Boolean get() = status == 0

    /** 会话不存在：删除后打开旧链接、会话在别的窗口被删，都属于常态而不是故障。 */
    val isNotFound: Boolean get() = status == 404

    /** 版本冲突（`version_conflict`）：**不能**静默覆盖，上层必须重读后重试或提示用户。 */
    val isConflict: Boolean get() = status == 409

    companion object {
        fun network(cause: Throwable) = ApiException(
            status = 0,
            code = "network",
            message = "连不上服务器：${cause.message ?: cause.javaClass.simpleName}",
            cause = cause,
        )

        /** 响应读不懂（服务端没给出合法信封）：`status = -1`。 */
        fun invalidResponse(message: String) = ApiException(
            status = -1,
            code = "invalid_response",
            message = message,
        )

        /** 未登录/会话失效；[uiText] 给界面一句准确的本地文案。 */
        fun unauthorized(message: String = "未登录", uiText: UiText? = null) = ApiException(
            status = 401,
            code = "unauthorized",
            message = message,
            uiText = uiText,
        )
    }
}
