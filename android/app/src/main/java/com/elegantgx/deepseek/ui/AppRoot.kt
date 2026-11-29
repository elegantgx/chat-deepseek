package com.elegantgx.deepseek.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.RuntimeState
import com.elegantgx.deepseek.ui.screens.ChatScreen
import com.elegantgx.deepseek.ui.screens.ConnectScreen
import com.elegantgx.deepseek.ui.screens.SettingsScreen
import kotlinx.coroutines.launch

/**
 * 三个阶段的唯一分叉点。界面只认 [RuntimeState.Phase]，不自己判断「有没有登录」。
 *
 * [ChatRuntime] 是进程级单例，所以 Activity 重建后这里会重新走一次 `boot()`：
 * 已就绪时它直接返回，界面不会闪回登录页、也不会重拉列表——这正好是 S1 要在真机上验的。
 */
@Composable
fun AppRoot(runtime: ChatRuntime) {
    val state by runtime.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(runtime) { runtime.boot() }

    when (state.phase) {
        RuntimeState.Phase.Starting -> Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator()
        }

        RuntimeState.Phase.NeedsConnect -> ConnectScreen(
            state = state,
            onLocal = { username, password ->
                scope.launch { runtime.connectLocal(username, password) }
            },
            onRemote = { origin, username, password ->
                scope.launch { runtime.connectRemote(origin, username, password) }
            },
        )

        RuntimeState.Phase.Ready -> ReadyNav(runtime, state)
    }
}

/**
 * 连上之后才有导航；导航只表达「流程位置」，**不表达「选中哪个会话」**——
 * 会话选中位只有 `ChatState.activeId` 一份真相（和网页端一致），否则两份状态迟早对不上。
 */
@Composable
private fun ReadyNav(runtime: ChatRuntime, state: RuntimeState) {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "chat") {
        composable("chat") {
            ChatScreen(runtime, state, onSettings = { nav.navigate("settings") })
        }
        composable("settings") {
            SettingsScreen(runtime, state, onBack = { nav.popBackStack() })
        }
    }
}
