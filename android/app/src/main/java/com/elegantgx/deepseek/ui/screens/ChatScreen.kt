package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.RuntimeState
import kotlinx.coroutines.launch

/**
 * S1 的「已连接」页：**故意只显示事实**，用来证明数据层真的接上了。
 *
 * 这里能看到的三件事就是验收点：服务器地址（ipc 回报的动态端口）、账号（数据面登录成功）、
 * 会话条数与标题（`ChatStore.init()` 真把服务端列表拉回来了）。消息、发送、流式是 S2。
 */
@Composable
fun ChatScreen(
    runtime: ChatRuntime,
    state: RuntimeState,
    onSettings: () -> Unit,
) {
    val chat by runtime.chatState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("已连接", style = MaterialTheme.typography.headlineSmall)
        Text("服务器 ${state.serverLabel}", style = MaterialTheme.typography.bodyMedium)
        state.target?.let {
            Text("地址 ${it.baseUrl}", style = MaterialTheme.typography.bodySmall)
        }
        Text("账号 ${state.username}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "API Key " + if (state.hasApiKey) "已配置" else "未配置",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "设置 思考=${state.settings.thinking} 搜索=${state.settings.search} 语言=${state.settings.locale}",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()
        Text(
            "会话 ${chat.sessions.size} 条（ready=${chat.ready}，读取失败=${chat.initError}）",
            style = MaterialTheme.typography.titleMedium,
        )
        // 只显示前 20 条：S1 要的是「列表真的来了」，不是列表界面。
        chat.sessions.take(20).forEach { session ->
            Text(
                "· " + session.title.ifBlank { "(无标题)" },
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        HorizontalDivider()
        Button(
            onClick = onSettings,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("设置") }
        OutlinedButton(
            onClick = { scope.launch { runtime.logout() } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("退出登录") }
    }
}
