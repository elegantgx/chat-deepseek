package com.elegantgx.deepseek.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsSettingsDivider
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors

/**
 * 开源许可（13 的「开源许可」出口，无稿纯文本页）。
 *
 * 为什么这一页必须存在：安装包内分发 GPL-2.0 + 链接例外的 JLaTeXMath，
 * 许可义务要求随产物提供可查的许可信息。排版照设置组：分组卡片 + 每组分节标题，
 * 条目里名称/版本同一行、许可以下一行、说明再下一行；字号与颜色统一走 token。
 */
@Composable
fun LicenseScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    val context = LocalContext.current
    // 组内排序要看「当前语言的名字」；取值能力只在界面层，所以在这里构造 resolver。
    val resolve: (UiText) -> String = remember(context) { { it.resolve(context) } }
    ScreenScaffold(title = tr(R.string.android_open_source_licenses), ui = ui, onEvent = onEvent) {
        DsText(
            text = stringResource(R.string.android_license_intro),
            style = DsType.caption,
            color = dsColors.text2,
        )

        orderedLicenseSections(resolve).forEach { section ->
            DsSettingsGroup(title = section.title.text()) {
                section.entries.forEachIndexed { index, entry ->
                    // 最后一条下面不留分隔线，避免卡片底部多出一条悬空的线。
                    if (index > 0) DsSettingsDivider()
                    LicenseEntryView(entry)
                }
            }
        }

        DsText(
            text = stringResource(R.string.android_license_footer),
            style = DsType.small,
            color = dsColors.text3,
        )
    }
}

/** 一条组件：名称 + 版本在同一行，许可与说明各占一行；version 为 null 时不画版本。 */
@Composable
private fun LicenseEntryView(entry: LicenseEntry) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 与设置行同一左内缩（17），上下给多行条目留呼吸。
            .padding(horizontal = 17.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DsText(
                text = entry.name.text(),
                modifier = Modifier.weight(1f, fill = false),
                style = DsType.rowMedium,
                color = dsColors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.version != null) {
                DsText(
                    text = entry.version,
                    style = DsType.monoSmall,
                    color = dsColors.text3,
                    maxLines = 1,
                )
            }
        }
        DsText(
            text = tr(R.string.android_license_prefix, "license" to entry.license.text()),
            style = DsType.caption,
            color = dsColors.text2,
        )
        if (entry.note != null) {
            DsText(
                text = entry.note.text(),
                style = DsType.caption,
                color = dsColors.text3,
            )
        }
    }
}
