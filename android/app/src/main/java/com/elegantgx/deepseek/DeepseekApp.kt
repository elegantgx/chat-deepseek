package com.elegantgx.deepseek

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * 依赖图的根。
 *
 * 进程级对象（[com.elegantgx.deepseek.ipc.LocalServer]、HTTP 客户端、数据目录）都由 Hilt
 * 在 `di/AppModule.kt` 里提供，本类不手工 new 任何单例：Activity 重建（小窗反复进出实测
 * 触发 5 次 `onCreate`）时，手工 new 的单例会跟着界面重建，而 ipc 必须整个进程只有一个。
 */
@HiltAndroidApp
class DeepseekApp : Application()
