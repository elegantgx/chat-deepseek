package com.elegantgx.deepseek.dev

import android.graphics.Typeface
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.util.Log
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.elegantgx.deepseek.data.crypto.SecretBox
import com.elegantgx.deepseek.data.profile.ProfileStore
import com.elegantgx.deepseek.di.DataDir
import com.elegantgx.deepseek.di.NativeBinary
import com.elegantgx.deepseek.ipc.LocalServer
import dagger.hilt.android.AndroidEntryPoint
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject

/**
 * 自检入口，**只存在于 debug 变体**（`app/src/debug/`）。
 *
 * release 构建根本不编译这个文件，也不会带上 `VERIFY_API_KEY`，所以正式包不包含任何
 * 自检代码与测试凭据。触发方式：
 *
 * ```sh
 * adb shell am start -n com.elegantgx.deepseek/.dev.SelfCheckActivity
 * adb shell am start -n com.elegantgx.deepseek/.dev.SelfCheckActivity --ez resident true
 * ```
 *
 * 它注入的和正式界面是**同一套**单例（同一个 [LocalServer]、同一个 [OkHttpClient]），
 * 所以这里跑通同时说明依赖图在真机上是对的。
 *
 * **前提是数据目录为空**：自检自己 `auth.setup` 一个 `owner` / `verify-pass-2026` 的账户，
 * 数据面那一段还要用同一个密码走 HTTP 登录。目录里已有别的账户时它必然在 L2 登录失败，
 * 那不是链路坏了。跑之前先清：
 *
 * ```sh
 * adb shell pm clear com.elegantgx.deepseek
 * ```
 */
@AndroidEntryPoint
class SelfCheckActivity : ComponentActivity() {

    @Inject
    lateinit var local: LocalServer

    @Inject
    lateinit var http: OkHttpClient

    // 不能叫 dataDir：Context 自己有个 getDataDir()，属性会同 JVM 签名撞车。
    @Inject
    @DataDir
    lateinit var backendData: File

    @Inject
    @NativeBinary
    lateinit var binary: File

    @Inject
    lateinit var profiles: ProfileStore

    @Inject
    lateinit var secretBox: SecretBox

    private lateinit var logView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        runCheck(intent?.getBooleanExtra(SelfCheck.EXTRA_RESIDENT, false) == true)
    }

    private fun buildLayout(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad(16), pad(16), pad(16), pad(16))
        }
        logView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            movementMethod = ScrollingMovementMethod()
        }
        root.addView(
            ScrollView(this).apply { addView(logView) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return root
    }

    private fun pad(dp: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp.toFloat(),
        resources.displayMetrics,
    ).toInt()

    private fun runCheck(keepAlive: Boolean) {
        // 自检要按「杀掉 ipc 再拉一个新的」验会话复用，所以先把 App 自己那个进程级 ipc 关掉，
        // 否则数据目录里会同时有两个 ipc 进程，结论和真实启动路径不一致。
        local.close()
        // 部分定制系统（实测荣耀）把 logcat 整段加密成 (HKS)…(HKE)，日志取不出来，
        // 结果同时写进私有目录：`adb shell run-as <pkg> cat files/selfcheck.txt`。
        val report = File(filesDir, REPORT).apply { writeText("") }
        fun reportLine(line: String) {
            runCatching { report.appendText(line + "\n") }
            Log.i("DSCHECK", line)
            runOnUiThread { logView.append(line + "\n") }
        }

        Thread {
            SelfCheck.run(backendData, binary, http, keepAlive, ::reportLine)
            // Keystore / GCM 只能在真机上跑，这一段不属于链路自检，但同样只能在设备上验。
            CredentialCheck.run(profiles, secretBox, ::reportLine)
            // 登录态跨进程存活：第一次跑写 D1，force-stop 后再跑应看到 D2。
            // 这一段自己经 ipc 起服务、自己解析端口：链路自检收尾时已经把它的 serve 停掉了。
            PersistentSessionCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 流式走产品自己的 ApiClient.streamMessage：真服务端 + 真 CSRF + 真分帧。
            StreamCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 会话 CRUD 走产品自己的 ChatRepository：证明 Go 的 parseSession 认这份 JSON，
            // 且整包往返不丢 Kotlin 还没建模的字段（Web 与 Android 共用同一份数据）。
            ChatCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 状态层：列表/打开/收尾落盘/改名/删除在真版本锁下走一遍（会话建完就删）。
            ChatStoreCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 消息模型：类型化视图改过的会话整包往返一字不差，Android 没建模的键（四层）都还在。
            // 会留一条会话给 Web 端核对，下次自检先清旧的。
            ModelCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 设置与 Key：偏好往返（含未知键）、服务端 verify 真的去请求一次 DeepSeek、清除后 hasApiKey=false。
            SettingsCheck.run(filesDir, local, http, secretBox, ::reportLine)
            // 远程 HTTPS：不需要账号，也不需要 ipc——只验名字解析、证书信任与本机之外的明文拦截。
            RemoteCheck.run(http, ::reportLine)
            // 所有要用 Key 的检查都跑完了，才把它从这台手机上删掉；
            // 删完再停服务，否则第二次跑会看到上一轮留下的 serve。
            DataPlaneCheck.clearApiKey(http, local, ::reportLine)
            SelfCheck.shutdown(local, ::reportLine)
        }.start()
    }

    private companion object {
        const val REPORT = "selfcheck.txt"
    }
}
