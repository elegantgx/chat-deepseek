package com.elegantgx.deepseek.ui.screens

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 守住许可清单的三件事：
 * - 条目不能漏（漏了就是分发义务没履行）、版本不能漂（页面写着旧版本比不写更误导）；
 * - 每个条目点的**许可全文真的在 APK 的 assets 里**，且是那个许可证的原文；
 * - 页面文案是给用户看的：只留一句说明和 GPL 的链接例外解释，不再出现仓库路径 / go.mod /
 *   THIRD_PARTY 这类「写给开发者看」的东西。
 *
 * 这里的版本常量与 `android/gradle/libs.versions.toml` 对齐。单测不读 Gradle 的构建文件，
 * 但会读**我们自己的** `strings_android.xml`：文案迁到资源以后，只在 Kotlin 里断言资源 id
 * 不够，GPL「链接例外」这种义务必须真的出现在页面上。
 *
 * `UiText` 的取值在界面层，JVM 测试用假 resolver（表里列出每个名称资源的展示文本）来驱动
 * `orderedLicenseSections`，既钉排序规则又不依赖 Android 框架。
 */
class LicenseContentTest {

    private companion object {
        const val APP_VERSION = "0.1.5-official0.1.4"
        const val KOTLIN_VERSION = "2.0.21"
        const val COMPOSE_BOM_VERSION = "2024.12.01"
        const val HILT_VERSION = "2.52"
        const val OKHTTP_VERSION = "4.12.0"
        const val SERIALIZATION_VERSION = "1.7.3"
        const val COROUTINES_VERSION = "1.9.0"
        const val COMMONMARK_VERSION = "0.24.0"
        const val HALILIB_VERSION = "1.0.0-alpha03"
        const val PRISM4J_VERSION = "2.1.1"
        const val JLATEXMATH_VERSION = "0.2.0"
        const val MERMAID_VERSION = "11.10.1"
    }

    /** 假 resolver 的取名表：资源名 → 测试里可读的展示文本（按 Android 资源排序规则排）。 */
    private val displayNames = mapOf(
        R.string.android_license_name_compose to "AndroidX Jetpack Compose",
        R.string.android_license_name_commonmark_autolink to "commonmark-java autolink",
        R.string.android_license_name_commonmark_gfm_tables to "commonmark-java gfm-tables",
        R.string.android_license_name_commonmark_task_list to "commonmark-java task-list-items",
        R.string.android_license_name_hilt to "Hilt",
        R.string.android_license_name_jlatexmath to "JLaTeXMath",
        R.string.android_license_gpl_linking_exception to "GPL-2.0 + linking exception",
    )

    private fun fakeResolve(text: UiText): String = when (text) {
        is UiText.Raw -> text.text
        is UiText.Res -> displayNames[text.id] ?: "res:${text.id}"
    }

    private val sections = orderedLicenseSections(::fakeResolve)
    private val entries = sections.flatMap { it.entries }

    /** 按名称片段找条目；找不到时先给出可读的失败信息，避免 `first()` 抛空指针。 */
    private fun entry(namePart: String): LicenseEntry {
        val matches = entries.filter { fakeResolve(it.name).contains(namePart) }
        assertTrue("缺少条目：$namePart", matches.isNotEmpty())
        return matches.first()
    }

    /** 单测工作目录是模块目录（`android/app`），按候选路径找 assets 文件。 */
    private fun assetFile(asset: String): File {
        val candidates = listOf(
            File("src/main/assets/$asset"),
            File("android/app/src/main/assets/$asset"),
            File("../app/src/main/assets/$asset"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("找不到许可全文 assets/$asset（尝试过 $candidates）", file)
        return file!!
    }

    @Test
    fun `分组与条目都非空`() {
        assertTrue("许可清单不能为空", sections.isNotEmpty())
        sections.forEach { section ->
            assertTrue("分组标题不能为空", fakeResolve(section.title).isNotBlank())
            assertTrue("分组「${fakeResolve(section.title)}」没有条目", section.entries.isNotEmpty())
        }
    }

    @Test
    fun `按许可证分组且组标题就是许可证名`() {
        assertEquals(
            listOf(
                "MIT License",
                "Apache License 2.0",
                "BSD 2-Clause License",
                "BSD 3-Clause License",
                "ISC License",
                "GPL-2.0 + linking exception",
            ),
            sections.map { fakeResolve(it.title) },
        )
    }

    @Test
    fun `组内按当前语言的名称为排序`() {
        sections.forEach { section ->
            val names = section.entries.map { fakeResolve(it.name) }
            assertEquals(
                "分组「${fakeResolve(section.title)}」的条目没有按名称排序",
                names.sorted(),
                names,
            )
            assertEquals("同一组内名称不应重复", names.size, names.toSet().size)
        }
    }

    @Test
    fun `关键组件都在`() {
        val required = listOf(
            "Kotlin",
            "Compose",
            "Hilt",
            "OkHttp",
            "kotlinx.serialization",
            "kotlinx.coroutines",
            "commonmark",
            "HaliLib",
            "Prism4j",
            "JLaTeXMath",
            "Lucide",
            "mermaid",
            "golang.org/x",
            "modernc.org/sqlite",
        )
        required.forEach { part ->
            assertTrue("缺少组件：$part", entries.any { fakeResolve(it.name).contains(part) })
        }
        listOf("autolink", "gfm-tables", "task-list-items").forEach { extension ->
            assertTrue(
                "缺少 commonmark 扩展：$extension",
                entries.any { fakeResolve(it.name).contains(extension) },
            )
        }
    }

    @Test
    fun `条目版本与 version catalog 一致`() {
        assertEquals(APP_VERSION, entry("chat-deepseek").version)
        assertEquals(KOTLIN_VERSION, entry("Kotlin").version)
        assertEquals(COMPOSE_BOM_VERSION, entry("Compose").version)
        assertEquals(HILT_VERSION, entry("Hilt").version)
        assertEquals(OKHTTP_VERSION, entry("OkHttp").version)
        assertEquals(SERIALIZATION_VERSION, entry("kotlinx.serialization").version)
        assertEquals(COROUTINES_VERSION, entry("kotlinx.coroutines").version)
        entries.filter { fakeResolve(it.name).contains("commonmark") }.forEach { item ->
            assertEquals(
                "${fakeResolve(item.name)} 版本与 version catalog 不一致",
                COMMONMARK_VERSION,
                item.version,
            )
        }
        assertEquals(HALILIB_VERSION, entry("HaliLib").version)
        assertEquals(PRISM4J_VERSION, entry("Prism4j").version)
        assertEquals(JLATEXMATH_VERSION, entry("JLaTeXMath").version)
        assertEquals(MERMAID_VERSION, entry("mermaid").version)
    }

    @Test
    fun `JLaTeXMath 在 GPL 分组且全文里写明链接例外`() {
        val latex = entry("JLaTeXMath")
        assertEquals("licenses/jlatexmath-gpl.txt", latex.asset)
        val group = sections.single {
            it.title == UiText.res(R.string.android_license_gpl_linking_exception)
        }
        assertTrue(
            "JLaTeXMath 必须落在 GPL 分组",
            group.entries.any { fakeResolve(it.name).contains("JLaTeXMath") },
        )
        val text = assetFile(latex.asset).readText()
        assertTrue("GPL 全文必须是 GPL-2.0", text.contains("GNU General Public License"))
        assertTrue("JLaTeXMath 的许可全文必须带链接例外", text.contains("special exception"))
    }

    @Test
    fun `每个条目的许可全文都在 assets 里且是那个许可证`() {
        // asset → 该许可原文里必须出现的一小段：防止把 MIT 的文本挂到 Apache 条目上。
        val markers = mapOf(
            "licenses/chat-deepseek-mit.txt" to listOf("MIT License", "Copyright (c) 2026 chat-deepseek"),
            "licenses/mermaid-mit.txt" to listOf("MIT License", "Knut Sveidqvist"),
            "licenses/apache-2.0.txt" to listOf("Apache License", "Version 2.0"),
            "licenses/commonmark-bsd-2-clause.txt" to listOf("Redistributions", "Atlassian"),
            "licenses/golang-bsd-3-clause.txt" to listOf("Redistributions", "The Go Authors"),
            "licenses/modernc-bsd-3-clause.txt" to listOf("Redistributions", "Sqlite Authors"),
            "licenses/lucide-isc.txt" to listOf("ISC License", "Lucide"),
            "licenses/jlatexmath-gpl.txt" to listOf("GNU General Public License", "JLaTeXMath"),
        )
        entries.forEach { item ->
            assertTrue("条目名称不能为空", fakeResolve(item.name).isNotBlank())
            item.version?.let { version ->
                assertTrue("「${fakeResolve(item.name)}」的版本不能是空白", version.isNotBlank())
            }
            val file = assetFile(item.asset)
            assertTrue("「${fakeResolve(item.name)}」的许可全文是空文件", file.length() > 0L)
            val text = file.readText()
            val expected = markers[item.asset]
            assertNotNull("测试没有登记 ${item.asset} 的校验片段", expected)
            expected!!.forEach { fragment ->
                assertTrue(
                    "「${item.asset}」里找不到「$fragment」",
                    text.contains(fragment),
                )
            }
        }
    }

    @Test
    fun `许可页文案只讲用户关心的事`() {
        val zh = licenseResource("values-zh")
        val en = licenseResource("values")

        // GPL 义务必须真的写在页面上，而不是只剩一个资源 id。
        assertTrue(
            "中文必须写明链接例外：${zh.getValue("android_license_gpl_note")}",
            zh.getValue("android_license_gpl_note").contains("链接例外"),
        )
        assertTrue(
            "英文必须写明链接例外：${en.getValue("android_license_gpl_note")}",
            en.getValue("android_license_gpl_note").lowercase().contains("linking exception"),
        )
        // 页面文案不得再出现仓库路径 / 开发期文件名：这是给用户看的许可页。
        val forbidden = listOf("仓库", "THIRD_PARTY", "go.mod", "gradle", "assets/")
        listOf(zh, en).forEach { strings ->
            val value = strings.getValue("android_license_gpl_note")
            forbidden.forEach { word ->
                assertFalse(
                    "android_license_gpl_note 里不该出现「$word」：$value",
                    value.contains(word, ignoreCase = true),
                )
            }
        }
        // 导语整段删掉：这一页只有清单和一句 GPL 说明。
        assertFalse(zh.containsKey("android_license_intro"))
        assertFalse(en.containsKey("android_license_intro"))
    }

    /**
     * 读手写的 strings_android.xml 并解析 `<string>`。
     *
     * 单测的工作目录是模块目录（`android/app`），但不同跑法可能不同，所以按候选路径找；
     * 找不到时给出明确失败信息，而不是跳过——跳过就等于放弃内容检查。
     */
    private fun licenseResource(qualifier: String): Map<String, String> {
        val relative = "$qualifier/strings_android.xml"
        val candidates = listOf(
            File("src/main/res/$relative"),
            File("android/app/src/main/res/$relative"),
            File("../app/src/main/res/$relative"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("找不到 $relative（尝试过 $candidates）", file)
        val text = file!!.readText()
        val values = LinkedHashMap<String, String>()
        for (match in Regex("""<string name="([A-Za-z0-9_]+)"[^>]*>(.*?)</string>""").findAll(text)) {
            values[match.groupValues[1]] = decodeAndroidString(match.groupValues[2])
        }
        assertTrue("$relative 里没有解析出任何 string", values.isNotEmpty())
        return values
    }

    /** 解析量很小：去 XML 实体、去包裹双引号、还原 `\n` 与 `\"`/`\'`/`\\` 即可。 */
    private fun decodeAndroidString(raw: String): String {
        var value = raw.trim()
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            value = value.substring(1, value.length - 1)
        }
        value = value
            .replace("\\\\", "\u0000")
            .replace("\\n", "\n")
            .replace("\\t", "\t")
            .replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\u0000", "\\")
        return value
    }
}
