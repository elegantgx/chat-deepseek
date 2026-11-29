package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.runtime.RuntimeState

/**
 * S1 的连接页：本机与远程两条路，各三个字段就够。
 *
 * 这里的样式是临时堆砌（3a-2 起按设计稿重做），但每一步走的都是真链路：
 * 本机 = ipc 建 Owner/起服务 + `/api/v1` 登录；远程 = 直接登录用户填的 origin。
 * 密码不写 `rememberSaveable`：它不该跟着 Activity 状态被系统保存。
 */
@Composable
fun ConnectScreen(
    state: RuntimeState,
    onLocal: (username: String, password: String) -> Unit,
    onRemote: (origin: String, username: String, password: String) -> Unit,
) {
    var remote by rememberSaveable { mutableStateOf(false) }
    var origin by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("owner") }
    var password by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("连接服务器", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (remote) "远程自建服务端：只登录与聊天，App 不代管它的服务。" else
                "本机内置服务：首次使用会在这里创建 Owner 账户。",
            style = MaterialTheme.typography.bodyMedium,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !remote, onClick = { remote = false }, label = { Text("本机") })
            FilterChip(selected = remote, onClick = { remote = true }, label = { Text("远程") })
        }

        if (remote) {
            OutlinedTextField(
                value = origin,
                onValueChange = { origin = it },
                label = { Text("服务器地址") },
                placeholder = { Text("https://chat.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        if (state.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        state.error?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                if (remote) onRemote(origin, username, password) else onLocal(username, password)
            },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (remote) "登录远程服务器" else "连接本机")
        }
    }
}
