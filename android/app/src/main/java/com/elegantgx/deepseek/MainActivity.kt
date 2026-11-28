package com.elegantgx.deepseek

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.method.ScrollingMovementMethod
import android.os.Process
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elegantgx.deepseek.ipc.LocalServer
import com.elegantgx.deepseek.ipc.rpcResult
import org.json.JSONObject
import java.io.File

/**
 * 过渡期的诊断界面：显示内置后端、账户、服务三件事的状态，并提供最小操作。
 *
 * 它不是产品界面（聊天主界面见 `docs/android-product.md`），但必须能覆盖**首次使用**：
 * 全新安装的数据目录是空的，没有 `auth.setup` 就永远没有账户，管理面任何需要身份的操作都做不了。
 * 这里用一个最小表单承担这件事；正式版本会被登录/首次使用页面取代。
 *
 * 界面上的每一步都同时写进 `files/client.log`：部分定制系统的 logcat 是加密的，排错只能靠文件。
 */
class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var accountButton: Button
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private val local: LocalServer get() = (application as DeepseekApp).local

    private var initialized = false
    private var authenticated = false
    private var username = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 日志只在过大时清空：Activity 重建会重新走 onCreate，若每次都清空，
        // 观察重建的手段恰好会被重建本身抹掉。
        val log = File(filesDir, LOG)
        runCatching { if (log.length() > LOG_LIMIT) log.writeText("") }
        // 记重建次数并带上 App 进程 pid：pid 不变=同进程重建，pid 变了=进程被杀后重启。
        runCatching { File(filesDir, DIAGNOSTICS).appendText("onCreate pid=${Process.myPid()}\n") }
        setContentView(buildLayout())
        local.onNotice = { line -> appendLog(line) }
        prepare()
    }

    private fun buildLayout(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad(16), pad(16), pad(16), pad(16))
        }
        statusView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            text = "正在连接内置后端…"
        }
        accountButton = button("创建 Owner") { openAccountDialog() }
        startButton = button("启动服务") { controlService("service.start") }
        stopButton = button("停止服务") { controlService("service.stop") }
        logView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            movementMethod = ScrollingMovementMethod()
            setPadding(0, pad(8), 0, 0)
        }
        root.addView(statusView)
        root.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(accountButton)
                addView(button("刷新") { refresh() })
            },
        )
        root.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(startButton)
                addView(stopButton)
            },
        )
        root.addView(
            ScrollView(this).apply { addView(logView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return root
    }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    private fun pad(dp: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp.toFloat(),
        resources.displayMetrics,
    ).toInt()

    /**
     * 启动时先把监听地址钉成 `127.0.0.1:0`。
     *
     * Android 上不向用户暴露监听地址，也没有理由占用固定端口：固定端口会和「同时跑着上一版」
     * 或别的程序抢，只有内核分配才安全。落盘的是 `:0` 这个策略，真实端口每次运行时从
     * `service.start` 读、不落盘（见 `docs/android-product.md` §6）。
     */
    private fun prepare() = background {
        rpcResult(local.client().call("config.set", JSONObject().put("listen", EPHEMERAL_LISTEN)))
        appendLog("listen 钉为 $EPHEMERAL_LISTEN（端口由内核分配）")
        refreshNow()
    }

    private fun refresh() = background { refreshNow() }

    /** 三件事分开取：能力表证明能对话，whoami 决定有没有账户，status 看服务。 */
    private fun refreshNow() {
        val client = local.client()
        val caps = rpcResult(client.call("system.capabilities"))
        val who = rpcResult(client.call("auth.whoami"))
        initialized = who.optBoolean("initialized")
        authenticated = who.optBoolean("authenticated")
        username = who.optString("username")
        val status = rpcResult(client.call("system.status"))
        val service = status.getJSONObject("service")
        render(
            buildString {
                appendLine("ipc   ${caps.optInt("ipcVersion")} · ${caps.optString("platform")} · ${caps.optJSONArray("methods")?.length() ?: 0} 个方法")
                append("账户  ").appendLine(accountState())
                appendLine("服务  ${service.optString("state")} · ${service.optString("mode")}")
                appendLine("监听  ${service.optString("listen")}")
                appendLine("数据  ${status.optString("dataDir")}")
            },
        )
    }

    private fun accountState(): String = when {
        !initialized -> "未初始化（先创建 Owner）"
        !authenticated -> "未登录（会话已过期或不存在）"
        else -> "已登录 · $username"
    }

    private fun render(text: String) = runOnUiThread {
        statusView.text = text
        // 已登录时不需要入口；未初始化建 Owner，已初始化但没登录就登录。
        accountButton.visibility = if (authenticated) View.GONE else View.VISIBLE
        accountButton.text = if (initialized) "登录" else "创建 Owner"
    }

    /** 用户名密码由使用者填，代码里不留任何测试凭据。 */
    private fun openAccountDialog() {
        val method = if (initialized) "auth.login" else "auth.setup"
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad(16), 0, pad(16), 0)
        }
        val nameField = EditText(this).apply {
            hint = "用户名"
            setText(if (initialized) username else "owner")
        }
        val passwordField = EditText(this).apply {
            hint = "密码"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        form.addView(nameField)
        form.addView(passwordField)
        AlertDialog.Builder(this)
            .setTitle(if (initialized) "登录" else "创建 Owner 账户")
            .setView(form)
            .setPositiveButton("确定") { _, _ ->
                val params = JSONObject()
                    .put("username", nameField.text.toString().trim())
                    .put("password", passwordField.text.toString())
                background {
                    rpcResult(local.client().call(method, params))
                    appendLog("$method 成功")
                    refresh()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 启停只转发给 ipc：本地进程的拉起、探测、回收都在 Go 侧，Kotlin 不重复实现。 */
    private fun controlService(method: String) = background {
        val result: JSONObject = rpcResult(local.client().call(method))
        appendLog("$method → $result")
        refresh()
    }

    private fun background(block: () -> Unit) {
        Thread {
            runCatching(block).onFailure { error ->
                appendLog("失败：${error.javaClass.simpleName}: ${error.message}")
            }
        }.start()
    }

    private fun appendLog(line: String) {
        Log.i(TAG, line)
        runCatching { File(filesDir, LOG).appendText(line + "\n") }
        runOnUiThread { logView.append(line + "\n") }
    }

    private companion object {
        const val TAG = "DSCLIENT"
        const val EPHEMERAL_LISTEN = "127.0.0.1:0"
        const val LOG = "client.log"
        const val DIAGNOSTICS = "diagnostics.txt"
        const val LOG_LIMIT = 32 * 1024L
    }
}
