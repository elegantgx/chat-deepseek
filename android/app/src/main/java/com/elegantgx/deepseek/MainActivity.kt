package com.elegantgx.deepseek

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import com.elegantgx.deepseek.data.admin.LocalAdmin
import com.elegantgx.deepseek.data.connection.ConnectionController
import com.elegantgx.deepseek.data.connection.Route
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.settings.Preferences
import com.elegantgx.deepseek.ui.AppRoot
import com.elegantgx.deepseek.ui.DeepseekTheme
import com.elegantgx.deepseek.ui.i18n.LocalePolicy
import com.elegantgx.deepseek.ui.i18n.LocaleStore
import com.elegantgx.deepseek.ui.i18n.currentLocaleTag
import com.elegantgx.deepseek.ui.i18n.systemLocaleTag
import com.elegantgx.deepseek.ui.i18n.wrapLocaleContext
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 产品入口：只做「装 Compose、把两个进程级对象递进去」两件事——
 * [ConnectionController] 说现在该画哪一屏，[ChatRuntime] 是那层的数据与执行器。
 *
 * 界面状态一律留在 Compose 里；Activity 被重建（旋转、小窗进出、深色切换、语言切换）时，
 * runtime 还是同一个进程级对象，正在流的回复与在途上传不受影响。
 *
 * **语言是服务端偏好**（`preferences.locale`：`zh-CN` / `en-US` / null=跟随系统）：
 * 冷启动先用本地缓存套 Configuration（[attachBaseContext]），避免连上之前先闪一帧系统语言；
 * 连上服务端后如果与服务端值不一致，才落缓存并 `recreate()`（[syncLocale]）。
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var runtime: ChatRuntime

    @Inject
    lateinit var controller: ConnectionController

    @Inject
    lateinit var admin: LocalAdmin

    /** 防止一次不一致在重建真正发生前被多个重组重复触发 `recreate()`。 */
    private var localeRecreatePending = false

    /**
     * 冷启动沿用上次生效的语言（SharedPreferences），不先渲染系统语言再跳；
     * 连上服务端后的校正由 [syncLocale] 负责。缓存为空就是跟随系统，原样返回。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(wrapLocaleContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        localeRecreatePending = false
        setContent {
            // 外观与字号是**服务端偏好**：没连上时是空偏好，回落到跟随系统。
            // 放在最外层，34/35 保存成功后整棵树立刻按新值重组。
            val info by runtime.info.collectAsStateWithLifecycle()
            DeepseekTheme(
                theme = info.preferences.themePreference,
                fontScale = Preferences.fontScale(info.preferences),
            ) {
                val ui by controller.state.collectAsStateWithLifecycle()
                val route = ui.route
                val serverKnown = info.target != null
                // 语言跟着服务端偏好走，但**只在连上之后校正**：冷启动先用本地缓存。
                // 36 的语言弹窗还开着时不动——用户可能刚点了选项还没确认；等
                // UiEvent.ConfirmDialog 把路由弹回 13 再重建，否则确认框会跟着 Activity 一起消失。
                LaunchedEffect(info.preferences.locale, serverKnown, route) {
                    if (!serverKnown) return@LaunchedEffect
                    if (route is Route.LanguageDialog) return@LaunchedEffect
                    syncLocale(info.preferences.locale)
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot(controller, runtime, admin)
                }
            }
        }
    }

    /**
     * 把服务端语言落到本地缓存，必要时重建。
     *
     * 顺序是「先存缓存、再判断要不要重建」：`attachBaseContext` 只认缓存，存完再重建，
     * 新实例一上来就是目标语言；下一次判定目标与当前 Configuration 相等，不再重建（闭环）。
     */
    private fun syncLocale(serverLocale: String?) {
        val store = LocaleStore(this)
        val target = LocalePolicy.normalize(serverLocale)
        if (store.read() != target) {
            store.save(target)
        }
        if (localeRecreatePending) {
            return
        }
        if (LocalePolicy.shouldRecreate(currentLocaleTag(this), target, systemLocaleTag())) {
            localeRecreatePending = true
            recreate()
        }
    }
}
