package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr

/**
 * 开源许可（13 的「开源许可」出口，纯文本页，不做视觉）。
 *
 * 为什么这一页必须存在：安装包内分发 GPL-2.0 + 链接例外的 JLaTeXMath，
 * 许可义务要求随产物提供可查的许可信息。3a-1 只用 Material3 默认组件把它列清楚，
 * 3a-2 再谈排版。
 */
@Composable
fun LicenseScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    val context = LocalContext.current
    // 组内排序要看「当前语言的名字」；取值能力只在界面层，所以在这里构造 resolver。
    val resolve: (UiText) -> String = remember(context) { { it.resolve(context) } }
    ScreenScaffold(title = tr(R.string.android_open_source_licenses), ui = ui, onEvent = onEvent) {
        Text(
            text = stringResource(R.string.android_license_intro),
            style = MaterialTheme.typography.bodyMedium,
        )

        orderedLicenseSections(resolve).forEach { section ->
            SectionCard(title = section.title.text()) {
                section.entries.forEachIndexed { index, entry ->
                    // 最后一条下面不留分隔线，避免卡片底部多出一条悬空的线。
                    if (index > 0) HorizontalDivider()
                    LicenseEntryView(entry)
                }
            }
        }

        Text(
            stringResource(R.string.android_license_footer),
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
            Text(entry.name.text(), style = MaterialTheme.typography.titleSmall)
            if (entry.version != null) {
                Text(
                    entry.version,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            tr(R.string.android_license_prefix, "license" to entry.license.text()),
            style = MaterialTheme.typography.bodySmall,
        )
        if (entry.note != null) {
            Text(
                entry.note.text(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
