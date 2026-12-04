package com.elegantgx.deepseek.ui.screens

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText

/**
 * 开源许可清单，纯 Kotlin：不依赖 Android 框架，也不依赖 Compose。
 *
 * 之所以把数据单独拆出来：许可信息是分发义务（要能查、能测），不是界面；单测跑在
 * JVM 上，不该为了核对条目去启动 Compose。界面只把这份数据摆出来。
 *
 * **按许可证分组**，组标题就是许可证名（"MIT License"、"Apache License 2.0"…）：
 * 用户找的是「这个 App 用了哪些开源东西、各自什么许可」，不是按「宽松/copyleft」
 * 这种法务分类去猜。每条只留名称、版本和**许可全文的 assets 路径**；
 * 点开是那个组件的许可原文，离线可读。这里不写「为什么选这个版本」「哪个文件引用了它」
 * ——那是开发者文档的事，放在 App 里对用户没有意义。
 *
 * 文案（组件名、许可证名）全是 [UiText]：数据层只说是哪句话，界面层按当前语言取
 * （见 `LicenseScreen`）。英文的组件名/许可证名用 [UiText.Raw]——它们是专有名词。
 *
 * 版本号的唯一依据是 `android/gradle/libs.versions.toml`。改依赖时必须一起改，
 * 页面写着过期版本会由 [LicenseContentTest] 直接拦下。
 */
data class LicenseEntry(
    val name: UiText,
    val version: String?,
    /** 该组件许可证全文在 assets 里的路径（`licenses` 目录下的 txt）；点这一行整页打开它。 */
    val asset: String,
)

/** 一个许可证分组；[entries] 在界面渲染时按当前语言的名称排序（见 [orderedLicenseSections]）。 */
data class LicenseSection(
    val title: UiText,
    val entries: List<LicenseEntry>,
)

// 刻意与 libs.versions.toml 重复一份：单测不该去读 Gradle 的文件布局，
// 版本漂移靠测试而不是「记得改」来兜。
private const val APP_VERSION = "0.1.5-official0.1.4"
private const val KOTLIN_VERSION = "2.0.21"
private const val COMPOSE_BOM_VERSION = "2024.12.01"
private const val HILT_VERSION = "2.52"
private const val OKHTTP_VERSION = "4.12.0"
private const val SERIALIZATION_VERSION = "1.7.3"
private const val COROUTINES_VERSION = "1.9.0"
private const val COMMONMARK_VERSION = "0.24.0"
private const val HALILIB_VERSION = "1.0.0-alpha03"
private const val PRISM4J_VERSION = "2.1.1"
private const val JLATEXMATH_VERSION = "0.2.0"
private const val MERMAID_VERSION = "11.10.1"

// 许可全文放在 `app/src/main/assets/licenses/`。同一许可的组件共用一份原文；
// 有独立版权行的（本项目自己的 MIT、mermaid 的 MIT、commonmark、Go、modernc）各存一份，
// 不把几家的版权声明硬拼进同一段文本里。
private const val MIT_PROJECT_ASSET = "licenses/chat-deepseek-mit.txt"
private const val MIT_MERMAID_ASSET = "licenses/mermaid-mit.txt"
private const val APACHE_ASSET = "licenses/apache-2.0.txt"
private const val COMMONMARK_ASSET = "licenses/commonmark-bsd-2-clause.txt"
private const val GOLANG_ASSET = "licenses/golang-bsd-3-clause.txt"
private const val MODERNC_ASSET = "licenses/modernc-bsd-3-clause.txt"
private const val LUCIDE_ASSET = "licenses/lucide-isc.txt"
private const val JLATEXMATH_ASSET = "licenses/jlatexmath-gpl.txt"

/**
 * 分组顺序就是页面顺序：MIT → Apache → BSD → ISC → GPL。
 *
 * GPL 组放最后，是因为那一组需要一句解释（见 `LicenseScreen` 里的
 * `android_license_gpl_note`）：用户会奇怪 MIT 的 App 里为什么有 GPL 的库。
 */
fun licenseSections(): List<LicenseSection> = listOf(
    LicenseSection(
        title = UiText.raw("MIT License"),
        entries = listOf(projectEntry(), mermaidEntry()),
    ),
    LicenseSection(
        title = UiText.raw("Apache License 2.0"),
        entries = apacheEntries(),
    ),
    LicenseSection(
        title = UiText.raw("BSD 2-Clause License"),
        entries = commonmarkEntries(),
    ),
    LicenseSection(
        title = UiText.raw("BSD 3-Clause License"),
        entries = goServerEntries(),
    ),
    LicenseSection(
        title = UiText.raw("ISC License"),
        entries = listOf(lucideEntry()),
    ),
    LicenseSection(
        title = UiText.res(R.string.android_license_gpl_linking_exception),
        entries = listOf(jlatexMathEntry()),
    ),
)

/**
 * 组内按**当前界面语言**的名称排序：许可清单是给人扫的，跟着语言排才对。
 *
 * [resolve] 由界面层传入（`UiText` 的取值能力只在界面层有）；这里保持纯函数，
 * 单测可以用假 resolver 钉住排序规则。
 */
fun orderedLicenseSections(resolve: (UiText) -> String): List<LicenseSection> =
    licenseSections().map { section ->
        section.copy(entries = section.entries.sortedBy { resolve(it.name) })
    }

private fun projectEntry(): LicenseEntry = LicenseEntry(
    name = UiText.raw("chat-deepseek"),
    version = APP_VERSION,
    asset = MIT_PROJECT_ASSET,
)

private fun mermaidEntry(): LicenseEntry = LicenseEntry(
    name = UiText.raw("mermaid"),
    version = MERMAID_VERSION,
    asset = MIT_MERMAID_ASSET,
)

/** 只放真正随 APK 分发的第三方组件；渲染时按名称排序，这里不排序。 */
private fun apacheEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_compose),
        version = COMPOSE_BOM_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("HaliLib compose-richtext"),
        version = HALILIB_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_hilt),
        version = HILT_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("Kotlin"),
        version = KOTLIN_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("kotlinx.coroutines"),
        version = COROUTINES_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("kotlinx.serialization"),
        version = SERIALIZATION_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("OkHttp"),
        version = OKHTTP_VERSION,
        asset = APACHE_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("Prism4j"),
        version = PRISM4J_VERSION,
        asset = APACHE_ASSET,
    ),
)

private fun commonmarkEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        name = UiText.raw("commonmark-java"),
        version = COMMONMARK_VERSION,
        asset = COMMONMARK_ASSET,
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_autolink),
        version = COMMONMARK_VERSION,
        asset = COMMONMARK_ASSET,
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_gfm_tables),
        version = COMMONMARK_VERSION,
        asset = COMMONMARK_ASSET,
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_task_list),
        version = COMMONMARK_VERSION,
        asset = COMMONMARK_ASSET,
    ),
)

/**
 * APK 内嵌的 Go 服务端依赖分两条：`golang.org/x` 下的包 与 `modernc.org/sqlite` 各有自己的
 * 版权行，合成一条就必然漏掉一家的声明，所以按上游分别列。
 */
private fun goServerEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        name = UiText.raw("golang.org/x（crypto、sys、term）"),
        version = null,
        asset = GOLANG_ASSET,
    ),
    LicenseEntry(
        name = UiText.raw("modernc.org/sqlite"),
        version = null,
        asset = MODERNC_ASSET,
    ),
)

private fun lucideEntry(): LicenseEntry = LicenseEntry(
    name = UiText.raw("Lucide icons"),
    version = null,
    asset = LUCIDE_ASSET,
)

/**
 * copyleft 只此一条。许可全文就是 JLaTeXMath 自己的 LICENSE：版权行、GPL-2.0 声明、
 * 链接例外和随包字体的许可说明都在里面，用户点开能读到完整那一段。
 */
private fun jlatexMathEntry(): LicenseEntry = LicenseEntry(
    name = UiText.res(R.string.android_license_name_jlatexmath),
    version = JLATEXMATH_VERSION,
    asset = JLATEXMATH_ASSET,
)
