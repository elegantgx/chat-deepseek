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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.runtime.ConnectionInfo

/**
 * S1 的设置页：只读投影，证明「当前连的是谁」能从数据层读出来。
 *
 * Key 的增删与思考/搜索开关要调 `SettingsRepository` 的真接口，等照稿子做 13 时再接；
 * 这里先如实显示已读到的东西，不放假按钮——假按钮点下去没反应，比没有按钮更误导。
 */
@Composable
fun SettingsScreen(
    info: ConnectionInfo,
    onBack: () -> Unit,
    onServer: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.headlineSmall)

        Text("服务器 ${info.serverLabel}", style = MaterialTheme.typography.bodyLarge)
        Text("档案 ${info.profileId ?: "-"}", style = MaterialTheme.typography.bodyMedium)
        // accountId 现在是服务端 user.id（u_...），只用于档案/凭据键，不该出现在用户界面。
        Text("账号 ${info.username.ifBlank { "-" }}", style = MaterialTheme.typography.bodyMedium)
        info.target?.let {
            Text("地址 ${it.baseUrl}", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "API Key " + if (info.hasApiKey) "已配置" else "未配置",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "思考=${info.settings.thinking} 搜索=${info.settings.search} 语言=${info.settings.locale}",
            style = MaterialTheme.typography.bodyMedium,
        )

        HorizontalDivider()
        // 13 的服务器行：本机去 09/10、远程去 18/19/45，由当前连接决定（出口表里的一行）。
        // 没有它，「本机登录中切到远程」这条路在界面上就走不通——真机上会验不了。
        OutlinedButton(
            onClick = onServer,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("服务器：${info.serverLabel.ifBlank { "未连接" }}") }

        HorizontalDivider()
        Text(
            "Key、思考/搜索开关、历史导入导出在照稿子做这一屏时接。",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()
        TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("返回") }
        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("退出登录") }
    }
}
