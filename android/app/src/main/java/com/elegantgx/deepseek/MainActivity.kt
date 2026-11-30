package com.elegantgx.deepseek

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.connection.ConnectionController
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.ui.AppRoot
import com.elegantgx.deepseek.ui.DeepseekTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 产品入口：只做「装 Compose、把两个进程级对象递进去」两件事——
 * [ConnectionController] 说现在该画哪一屏，[ChatRuntime] 是那层的数据与执行器。
 *
 * 界面状态一律留在 Compose 里；Activity 被重建（旋转、小窗进出、深色切换）时，
 * runtime 还是同一个进程级对象，正在流的回复与在途上传不受影响。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var runtime: ChatRuntime

    @Inject
    lateinit var controller: ConnectionController

    @Inject
    lateinit var admin: LocalAdmin

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DeepseekTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot(controller, runtime, admin)
                }
            }
        }
    }
}
