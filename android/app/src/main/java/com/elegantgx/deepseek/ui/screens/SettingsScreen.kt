package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.runtime.ChatRuntime
import com.elegantgx.deepseek.data.runtime.RuntimeState
import kotlinx.coroutines.launch

/**
 * S1 的设置页：只读投影，证明「当前连的是谁」能从数据层读出来。
 *
 * Key 的增删与思考/搜索开关在 S3 接（都要调 `SettingsRepository` 的真接口）；
 * 这里先如实显示已读到的东西，不放假按钮——假按钮点下去没反应，比没有按钮更误导。
 */
@Composable
fun SettingsScreen(
    runtime: ChatRuntime,
    state: RuntimeState,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.headlineSmall)

        Text("服务器 ${state.serverLabel}", style = MaterialTheme.typography.bodyLarge)
        Text("档案 ${state.profileId ?: "-"}", style = MaterialTheme.typography.bodyMedium)
        Text("账号 ${state.accountId ?: "-"}（${state.username}）", style = MaterialTheme.typography.bodyMedium)
        state.target?.let {
            Text("地址 ${it.baseUrl}", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "API Key " + if (state.hasApiKey) "已配置" else "未配置",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "思考=${state.settings.thinking} 搜索=${state.settings.search} 语言=${state.settings.locale}",
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider()
        Text(
            "Key、思考/搜索开关、历史导入导出在 S3 接。",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("返回") }
        OutlinedButton(
            onClick = { scope.launch { runtime.logout() } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("退出登录") }
    }
}
