package com.elegantgx.deepseek.ui.screens

/**
 * 开源许可清单，纯 Kotlin：不依赖 Android 框架，也不依赖 Compose。
 *
 * 之所以把数据单独拆出来：许可信息是分发义务（要能查、能测），不是界面；单测跑在
 * JVM 上，不该为了核对条目去启动 Compose。界面只把这份数据原样摆出来。
 *
 * 版本号的唯一依据是 `android/gradle/libs.versions.toml`。改依赖时必须一起改，
 * 页面写着过期版本会由 [LicenseContentTest] 直接拦下。
 */
data class LicenseEntry(
    val name: String,
    val version: String?,
    val license: String,
    val note: String? = null,
)

/** 一个许可类型分组；[entries] 已在组内按名称排好，界面不重复排序。 */
data class LicenseSection(
    val title: String,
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
    LicenseSection(title = "本项目", entries = listOf(projectEntry())),
    LicenseSection(title = "宽松许可", entries = permissiveEntries().sortedBy { it.name }),
    LicenseSection(title = "copyleft 许可", entries = listOf(jlatexMathEntry())),
)

private fun projectEntry(): LicenseEntry = LicenseEntry(
    name = "chat-deepseek",
    version = APP_VERSION,
    license = "MIT",
    note = "Copyright (c) 2026 DeepSeek。许可全文见仓库根目录的 LICENSE；" +
        "本项目 fork 自 deepseek-ai/chat-demo，同样以 MIT 发布。",
)

/** 只放真正随 APK 分发的第三方组件；组内名称由调用方排序。 */
private fun permissiveEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        name = "AndroidX Jetpack Compose（含 Material3）",
        version = COMPOSE_BOM_VERSION,
        license = "Apache-2.0",
        note = "版本由 Compose BOM 2024.12.01 决定：UI / Foundation / Runtime 为 1.7.6，" +
            "Material3 为 1.3.1。",
    ),
    LicenseEntry(
        name = "commonmark-java",
        version = COMMONMARK_VERSION,
        license = "BSD-2-Clause",
        note = "Markdown 解析器；同一发行版的三个语法扩展也分别列一条。",
    ),
    LicenseEntry(
        name = "commonmark-java autolink 扩展",
        version = COMMONMARK_VERSION,
        license = "BSD-2-Clause",
        note = "把裸 URL 与邮箱地址自动识别成链接。",
    ),
    LicenseEntry(
        name = "commonmark-java gfm-tables 扩展",
        version = COMMONMARK_VERSION,
        license = "BSD-2-Clause",
        note = "GFM 表格语法。",
    ),
    LicenseEntry(
        name = "commonmark-java task-list-items 扩展",
        version = COMMONMARK_VERSION,
        license = "BSD-2-Clause",
        note = "GFM 任务列表的勾选项。",
    ),
    LicenseEntry(
        name = "Go 服务端依赖",
        version = null,
        license = "BSD-3-Clause",
        note = "APK 内嵌的 Go 本机服务端所依赖的模块：golang.org/x/crypto、golang.org/x/sys、" +
            "golang.org/x/term 与 modernc.org/sqlite，许可均为 BSD-3-Clause；完整清单见仓库 go.mod。",
    ),
    LicenseEntry(
        name = "HaliLib compose-richtext",
        version = HALILIB_VERSION,
        license = "Apache-2.0",
        note = "只用到 RichTextString、列表、表格这些排版原语，不启用它的整套渲染器。" +
            "alpha04 起改用 Kotlin 2.3 编译，与本项目的 Kotlin 2.0.21 不兼容，所以锁在 alpha03。",
    ),
    LicenseEntry(
        name = "Hilt（Dagger）",
        version = HILT_VERSION,
        license = "Apache-2.0",
        note = "含 hilt-android 与 hilt-android-compiler（KSP 注解处理）。",
    ),
    LicenseEntry(
        name = "Kotlin",
        version = KOTLIN_VERSION,
        license = "Apache-2.0",
        note = "语言、标准库与 Compose 编译器插件。",
    ),
    LicenseEntry(
        name = "Lucide icons",
        version = null,
        license = "ISC",
        note = "输入卡「添加附件」的 circle-plus 图标（24×24 描边矢量）转成 Android vector drawable；" +
            "只取 shape 路径，未引入图标包。",
    ),
    LicenseEntry(
        name = "kotlinx.coroutines",
        version = COROUTINES_VERSION,
        license = "Apache-2.0",
        note = "协程运行时；设置、连接与流式回复都靠它切线程。",
    ),
    LicenseEntry(
        name = "kotlinx.serialization",
        version = SERIALIZATION_VERSION,
        license = "Apache-2.0",
        note = "JSON 序列化与对应的编译器插件。",
    ),
    LicenseEntry(
        name = "mermaid",
        version = MERMAID_VERSION,
        license = "MIT",
        note = "assets/mermaid/mermaid.min.js，原样拷贝自 Web 端 mermaid@11.10.1。" +
            "bundle 内还含 dagre、d3 等上游依赖（MIT / Apache-2.0），许可见同目录 LICENSE.txt。",
    ),
    LicenseEntry(
        name = "OkHttp",
        version = OKHTTP_VERSION,
        license = "Apache-2.0",
        note = "数据面 /api/v1 与 SSE 流式请求的 HTTP 客户端。",
    ),
    LicenseEntry(
        name = "Prism4j",
        version = PRISM4J_VERSION,
        license = "Apache-2.0",
        note = "app.nekogram:prism4j 维护分支；语法定义移植自 Prism.js（MIT），用于代码块高亮。",
    ),
)

/**
 * copyleft 单独一条。note 里必须写「链接例外」：分发要求不是「提一句 GPL-2.0」，
 * 而是让人能看懂为什么 MIT 的包可以带 GPL 的库，以及字体另有许可。
 */
private fun jlatexMathEntry(): LicenseEntry = LicenseEntry(
    name = "JLaTeXMath（ru.noties:jlatexmath-android）",
    version = JLATEXMATH_VERSION,
    license = "GPL-2.0 + 链接例外",
    note = "copyleft：GPL-2.0 要求分发时随附可查的许可信息，本页正是为此存在。" +
        "链接例外允许把库与独立模块链接后按自选许可分发，本项目因此仍以 MIT 发布、未修改库本身；" +
        "AAR 内的 TeX 字体另有 OFL、Knuth、公有领域等许可。",
)
