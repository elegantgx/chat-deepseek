package com.elegantgx.deepseek

import android.app.Application
import android.os.Process
import com.elegantgx.deepseek.ipc.LocalServer
import java.io.File

/**
 * 进程级依赖的归属地。
 *
 * 现在只有 [local] 一项：它必须跟着 App 进程活，不能跟着 Activity。等数据层落地后，
 * HTTP 客户端、服务器选择等同样挂在这里（届时换成 Hilt 的组件，本类语义不变）。
 */
class DeepseekApp : Application() {

    lateinit var local: LocalServer
        private set

    override fun onCreate() {
        super.onCreate()
        // 数据目录必须在 app 私有可写区：二进制所在的 nativeLibraryDir 是只读的。
        val dataDir = File(filesDir, DATA_DIR).apply { mkdirs() }
        val binary = File(applicationInfo.nativeLibraryDir, BINARY)
        local = LocalServer(dataDir, binary)
        // 过渡期诊断：记录每次拉起 ipc。App 进程被杀后重启也会写这里，靠 pid 区分两种情况。
        val events = File(filesDir, DIAGNOSTICS)
        local.onSpawn = { runCatching { events.appendText("spawn ipc pid=${Process.myPid()}\n") } }
    }

    private companion object {
        const val BINARY = "libchatd.so"
        const val DATA_DIR = "data"
        const val DIAGNOSTICS = "diagnostics.txt"
    }
}
