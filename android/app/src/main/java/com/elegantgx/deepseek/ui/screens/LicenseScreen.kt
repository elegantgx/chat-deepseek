package com.elegantgx.deepseek.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.connection.UiEvent
import com.elegantgx.deepseek.data.connection.UiState
import com.elegantgx.deepseek.data.text.UiText
import com.elegantgx.deepseek.ui.components.DsNote
import com.elegantgx.deepseek.ui.components.DsPlaceholder
import com.elegantgx.deepseek.ui.components.DsSettingsGroup
import com.elegantgx.deepseek.ui.components.DsSettingsRow
import com.elegantgx.deepseek.ui.components.DsText
import com.elegantgx.deepseek.ui.i18n.resolve
import com.elegantgx.deepseek.ui.i18n.text
import com.elegantgx.deepseek.ui.i18n.tr
import com.elegantgx.deepseek.ui.theme.DsType
import com.elegantgx.deepseek.ui.theme.dsColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开源许可（13 的「开源许可」出口）。
 *
 * 这一页是分发义务的一环：安装包里带着 GPL-2.0 + 链接例外的 JLaTeXMath、Apache-2.0 的
 * Compose/Kotlin、MIT 的 Mermaid 等第三方代码，许可要求「随产物提供可查的许可信息」。
 * 所以照成熟许可页的形态做：
 * - 顶部一句说明，然后**按许可证分组**列组件（组标题就是许可证名）；
 * - 每行「组件名 + 版本」，点开是这个组件的许可全文（assets 的 `licenses` 目录，离线可读）；
 * - 正文页用返回钮/系统返回都退回列表，不换路由（13 的返回仍然回设置）。
 *
 * 读这个页面的是**用户**：不写实现细节、不写仓库路径、不写「哪个文件引用了它」。
 * GPL 组需要一句人话解释「MIT 的 App 里为什么有 GPL 的库」，见 `android_license_gpl_note`。
 */
@Composable
fun LicenseScreen(ui: UiState, onEvent: (UiEvent) -> Unit) {
    val context = LocalContext.current
    // 组内排序要看「当前语言的名字」；取值能力只在界面层，所以在这里构造 resolver。
    val resolve: (UiText) -> String = remember(context) { { it.resolve(context) } }
    var opened by remember { mutableStateOf<OpenedLicense?>(null) }
    val current = opened

    if (current != null) {
        // 系统返回先关正文页：这一层是页面内的临时视图，不是路由。
        BackHandler { opened = null }
        LicenseTextScreen(
            entry = current.entry,
            licenseTitle = current.licenseTitle,
            ui = ui,
            onBack = { opened = null },
        )
        return
    }

    ScreenScaffold(title = tr(R.string.android_open_source_licenses), ui = ui, onEvent = onEvent) {
        // 不加导语：这一页就是清单，组标题 + 组件名 + 版本已经把话说清楚了；
        // 稿子也没有这一页，之前那句「以 MIT 许可发布、点开看全文」除了多几行字没有作用。
        orderedLicenseSections(resolve).forEach { section ->
            DsSettingsGroup(title = section.title.text()) {
                section.entries.forEach { entry ->
                    DsSettingsRow(
                        title = entry.name.text(),
                        // 版本放在名称下面一行：组件名（尤其 Compose）本来就长，
                        // 挤到同一行右侧会把名字截断。
                        subtitle = entry.version?.let { tr(R.string.android_license_version_line, "version" to it) },
                        doubleLine = entry.version != null,
                        onClick = { opened = OpenedLicense(entry, section.title) },
                    )
                }
            }
            // copyleft 组需要一句解释：为什么 MIT 的 App 可以带 GPL 的库、动了没有。
            if (section.title == UiText.res(R.string.android_license_gpl_linking_exception)) {
                DsNote(tr(R.string.android_license_gpl_note), topPadding = 8.dp)
            }
        }
    }
}

/** 已经点开的许可：正文页的标题用组件名，副标题说明这是哪个许可证。 */
private data class OpenedLicense(val entry: LicenseEntry, val licenseTitle: UiText)

/**
 * 许可全文页：组件名作标题、许可证名作副标题，正文原样显示 assets 里的文本。
 *
 * 许可原文是英文法条，按 14/21 排版（`DsType.legal`），换行保留；不做 Markdown 解析，
 * 因为原文就是纯文本，解析反而可能吃掉制表/缩进。
 */
@Composable
private fun LicenseTextScreen(
    entry: LicenseEntry,
    licenseTitle: UiText,
    ui: UiState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val text by produceState<String?>(initialValue = null, entry.asset) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(entry.asset).bufferedReader().use { it.readText() }
            }.getOrNull()
        }
    }
    ScreenScaffold(
        title = entry.name.text(),
        subtitle = licenseTitle.text(),
        ui = ui,
        // 正文页只有「返回」一个动作；底下的 13 不换路由，所以把返回接回列表。
        onEvent = { event -> if (event == UiEvent.Back) onBack() },
    ) {
        val body = text
        if (body == null) {
            DsPlaceholder(tr(R.string.android_loading_licenses))
        } else {
            DsText(
                text = body.trimEnd(),
                modifier = Modifier.padding(bottom = 8.dp),
                style = DsType.legal,
                color = dsColors.text,
            )
        }
    }
}
