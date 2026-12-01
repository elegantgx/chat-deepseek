package com.elegantgx.deepseek.ui.screens

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText

/**
 * 开源许可清单，纯 Kotlin：不依赖 Android 框架，也不依赖 Compose。
 *
 * 之所以把数据单独拆出来：许可信息是分发义务（要能查、能测），不是界面；单测跑在
 * JVM 上，不该为了核对条目去启动 Compose。界面只把这份数据摆出来。
 *
 * 文案（分组标题、组件名、说明、含中文的许可名）全部是 [UiText]：数据层只说是哪句话，
 * 界面层按当前语言取（见 `LicenseScreen`）。英文的组件名/许可名用 [UiText.Raw]——它们是
 * 专有名词，不需要翻译。
 *
 * 版本号的唯一依据是 `android/gradle/libs.versions.toml`。改依赖时必须一起改，
 * 页面写着过期版本会由 [LicenseContentTest] 直接拦下。
 */
data class LicenseEntry(
    val name: UiText,
    val version: String?,
    val license: UiText,
    val note: UiText? = null,
)

/** 一个许可类型分组；[entries] 在界面渲染时按当前语言的名称排序（见 [orderedLicenseSections]）。 */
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

/**
 * 分组顺序就是页面顺序：本项目 → 宽松许可 → copyleft。
 *
 * copyleft 单独成组，是因为 JLaTeXMath 的 GPL-2.0 是分发时必须交代清楚的那一个；
 * 混进宽松许可里会让人以为整包都只有一个许可。
 */
fun licenseSections(): List<LicenseSection> = listOf(
    LicenseSection(
        title = UiText.res(R.string.android_license_section_project),
        entries = listOf(projectEntry()),
    ),
    LicenseSection(
        title = UiText.res(R.string.android_license_section_permissive),
        entries = permissiveEntries(),
    ),
    LicenseSection(
        title = UiText.res(R.string.android_license_section_copyleft),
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
    license = UiText.raw("MIT"),
    note = UiText.res(R.string.android_license_note_project),
)

/** 只放真正随 APK 分发的第三方组件；渲染时按名称排序，这里不排序。 */
private fun permissiveEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_compose),
        version = COMPOSE_BOM_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_compose),
    ),
    LicenseEntry(
        name = UiText.raw("commonmark-java"),
        version = COMMONMARK_VERSION,
        license = UiText.raw("BSD-2-Clause"),
        note = UiText.res(R.string.android_license_note_commonmark),
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_autolink),
        version = COMMONMARK_VERSION,
        license = UiText.raw("BSD-2-Clause"),
        note = UiText.res(R.string.android_license_note_autolink),
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_gfm_tables),
        version = COMMONMARK_VERSION,
        license = UiText.raw("BSD-2-Clause"),
        note = UiText.res(R.string.android_license_note_gfm_tables),
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_commonmark_task_list),
        version = COMMONMARK_VERSION,
        license = UiText.raw("BSD-2-Clause"),
        note = UiText.res(R.string.android_license_note_task_list),
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_go_deps),
        version = null,
        license = UiText.raw("BSD-3-Clause"),
        note = UiText.res(R.string.android_license_note_go_deps),
    ),
    LicenseEntry(
        name = UiText.raw("HaliLib compose-richtext"),
        version = HALILIB_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_halilib),
    ),
    LicenseEntry(
        name = UiText.res(R.string.android_license_name_hilt),
        version = HILT_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_hilt),
    ),
    LicenseEntry(
        name = UiText.raw("Kotlin"),
        version = KOTLIN_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_kotlin),
    ),
    LicenseEntry(
        name = UiText.raw("Lucide icons"),
        version = null,
        license = UiText.raw("ISC"),
        note = UiText.res(R.string.android_license_note_lucide),
    ),
    LicenseEntry(
        name = UiText.raw("kotlinx.coroutines"),
        version = COROUTINES_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_coroutines),
    ),
    LicenseEntry(
        name = UiText.raw("kotlinx.serialization"),
        version = SERIALIZATION_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_serialization),
    ),
    LicenseEntry(
        name = UiText.raw("mermaid"),
        version = MERMAID_VERSION,
        license = UiText.raw("MIT"),
        note = UiText.res(R.string.android_license_note_mermaid),
    ),
    LicenseEntry(
        name = UiText.raw("OkHttp"),
        version = OKHTTP_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_okhttp),
    ),
    LicenseEntry(
        name = UiText.raw("Prism4j"),
        version = PRISM4J_VERSION,
        license = UiText.raw("Apache-2.0"),
        note = UiText.res(R.string.android_license_note_prism4j),
    ),
)

/**
 * copyleft 单独一条。note 里必须写「链接例外」：分发要求不是「提一句 GPL-2.0」，
 * 而是让人能看懂为什么 MIT 的包可以带 GPL 的库，以及字体另有许可。
 */
private fun jlatexMathEntry(): LicenseEntry = LicenseEntry(
    name = UiText.res(R.string.android_license_name_jlatexmath),
    version = JLATEXMATH_VERSION,
    license = UiText.res(R.string.android_license_gpl_linking_exception),
    note = UiText.res(R.string.android_license_note_jlatexmath),
)
