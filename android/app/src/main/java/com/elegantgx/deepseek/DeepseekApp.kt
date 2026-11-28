package com.elegantgx.deepseek

import android.app.Application
import android.os.Process
import com.elegantgx.deepseek.ipc.LocalServer
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject

/**
 * 依赖图的根。
 *
 * 进程级对象（[LocalServer]、HTTP 客户端、数据目录）都由 Hilt 在 `di/AppModule.kt` 里提供，
 * 本类只负责在进程起来后给它们补上「诊断落盘」这类副作用，不再手工 new 任何单例。
 *
 * 为什么不自己 new：Activity 重建（小窗反复进出实测触发 5 次 `onCreate`）时，
 * 手工 new 的单例会跟着界面重建，而 ipc 必须整个进程只有一个。
 */
@HiltAndroidApp
class DeepseekApp : Application() {

    @Inject
    lateinit var local: LocalServer

    override fun onCreate() {
        super.onCreate()
        // 过渡期诊断：记录每次拉起 ipc。App 进程被杀后重启也会写这里，靠 pid 区分两种情况。
        val events = File(filesDir, DIAGNOSTICS)
        local.onSpawn = { runCatching { events.appendText("spawn ipc pid=${Process.myPid()}\n") } }
    }

    private companion object {
        const val DIAGNOSTICS = "diagnostics.txt"
    }
}
