package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState

/**
 * 开源许可（13 的「开源许可」出口，纯文本页，不做视觉）。
 *
 * 为什么这一页必须存在：安装包内分发 GPL-2.0 + 链接例外的 JLaTeXMath，
 * 许可义务要求随产物提供可查的许可信息。3a-1 只用 Material3 默认组件把它列清楚，
 * 3a-2 再谈排版。
 */
@Composable
fun LicenseScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    ScreenScaffold(title = "开源许可", ui = ui, onEvent = onEvent) {
        Text(
            text = "本 App 分发了以 GPL-2.0 + 链接例外发布的 JLaTeXMath（Android 移植），" +
                "也在 WebView 内运行 Mermaid 等第三方组件。GPL-2.0 要求把许可信息随产物提供，" +
                "所以这里按许可类型分组列出实际用到的组件；同一组内按名称排列。",
            style = MaterialTheme.typography.bodyMedium,
        )

        licenseSections().forEach { section ->
            SectionCard(title = section.title) {
                section.entries.forEachIndexed { index, entry ->
                    // 最后一条下面不留分隔线，避免卡片底部多出一条悬空的线。
                    if (index > 0) HorizontalDivider()
                    LicenseEntryView(entry)
                }
            }
        }

        Text(
            "完整的第三方说明见仓库根目录的 THIRD_PARTY_NOTICES.md（含字体、桌面端与 Web 端依赖）；" +
                "本项目自身的许可全文见仓库根目录的 LICENSE。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 一条组件：名称 + 版本在同一行，许可与说明各占一行；version 为 null 时不画版本。 */
@Composable
private fun LicenseEntryView(entry: LicenseEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall)
            if (entry.version != null) {
                Text(
                    entry.version,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text("许可：${entry.license}", style = MaterialTheme.typography.bodySmall)
        if (entry.note != null) {
            Text(
                entry.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
