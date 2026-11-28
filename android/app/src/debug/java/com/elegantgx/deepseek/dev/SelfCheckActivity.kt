package com.elegantgx.deepseek.dev

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.util.Log
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.elegantgx.deepseek.DeepseekApp
import java.io.File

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
 */
class SelfCheckActivity : Activity() {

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
        (application as DeepseekApp).local.close()
        // 部分定制系统（实测荣耀）把 logcat 整段加密成 (HKS)…(HKE)，日志取不出来，
        // 结果同时写进私有目录：`adb shell run-as <pkg> cat files/selfcheck.txt`。
        val report = File(filesDir, REPORT).apply { writeText("") }
        val dataDir = File(filesDir, "data").apply { mkdirs() }
        val binary = File(applicationInfo.nativeLibraryDir, BINARY)
        Thread {
            SelfCheck.run(dataDir, binary, keepAlive) { line ->
                runCatching { report.appendText(line + "\n") }
                Log.i("DSCHECK", line)
                runOnUiThread { logView.append(line + "\n") }
            }
        }.start()
    }

    private companion object {
        const val BINARY = "libchatd.so"
        const val REPORT = "selfcheck.txt"
    }
}
