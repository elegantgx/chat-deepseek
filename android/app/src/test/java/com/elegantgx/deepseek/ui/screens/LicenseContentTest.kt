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
 * 守住许可清单的两件事：条目不能漏（漏了就是分发义务没履行），版本不能漂
 * （页面写着旧版本比不写更误导），以及页面上的文案确实在资源里、en/zh 都有。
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
        R.string.android_license_name_go_deps to "Go server dependencies",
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

    @Test
    fun `分组与条目都非空`() {
        assertTrue("许可清单不能为空", sections.isNotEmpty())
        sections.forEach { section ->
            assertTrue("分组标题不能为空", fakeResolve(section.title).isNotBlank())
            assertTrue("分组「${fakeResolve(section.title)}」没有条目", section.entries.isNotEmpty())
        }
    }

    @Test
    fun `按本项目 宽松许可 copyleft 分组`() {
        assertEquals(
            listOf(
                UiText.res(R.string.android_license_section_project),
                UiText.res(R.string.android_license_section_permissive),
                UiText.res(R.string.android_license_section_copyleft),
            ),
            sections.map { it.title },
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
        assertEquals(
            "Go 服务端依赖只汇总一条",
            1,
            entries.count { fakeResolve(it.name).contains("Go server") },
        )
    }

    @Test
    fun `条目版本与 version catalog 一致`() {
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
    fun `JLaTeXMath 是 copyleft 且写明链接例外`() {
        val latex = entry("JLaTeXMath")
        // 许可名与说明都必须是专门的 copyleft 资源，不能拿来路不明的兜底文案。
        assertEquals(UiText.res(R.string.android_license_gpl_linking_exception), latex.license)
        assertEquals(UiText.res(R.string.android_license_note_jlatexmath), latex.note)

        val copyleft = sections.single {
            it.title == UiText.res(R.string.android_license_section_copyleft)
        }
        assertTrue(
            "JLaTeXMath 必须落在 copyleft 分组",
            copyleft.entries.any { fakeResolve(it.name).contains("JLaTeXMath") },
        )
        val permissive = sections.single {
            it.title == UiText.res(R.string.android_license_section_permissive)
        }
        assertFalse(
            "copyleft 组件不能混进宽松许可分组",
            permissive.entries.any { fakeResolve(it.name).contains("JLaTeXMath") },
        )
    }

    @Test
    fun `每个条目都有名称和许可`() {
        entries.forEach { item ->
            assertTrue("条目名称不能为空", fakeResolve(item.name).isNotBlank())
            assertTrue(
                "「${fakeResolve(item.name)}」的许可不能为空",
                fakeResolve(item.license).isNotBlank(),
            )
            item.version?.let { version ->
                assertTrue("「${fakeResolve(item.name)}」的版本不能是空白", version.isNotBlank())
            }
        }
    }

    @Test
    fun `本项目以 MIT 发布且照抄作者年份`() {
        val project = sections
            .single { it.title == UiText.res(R.string.android_license_section_project) }
            .entries
            .single()
        assertEquals(UiText.raw("chat-deepseek"), project.name)
        assertEquals(UiText.raw("MIT"), project.license)
        assertEquals(UiText.res(R.string.android_license_note_project), project.note)
    }

    @Test
    fun `GPL 义务文案在资源里且 en zh 都写明链接例外`() {
        val zh = licenseResource("values-zh")
        val en = licenseResource("values")

        // 义务句必须真的出现在页面上，不能只剩一个资源 id。
        assertTrue(
            "中文许可说明必须写明链接例外：${zh.getValue("android_license_note_jlatexmath")}",
            zh.getValue("android_license_note_jlatexmath").contains("链接例外"),
        )
        assertTrue(
            "英文许可说明必须写明链接例外：${en.getValue("android_license_note_jlatexmath")}",
            en.getValue("android_license_note_jlatexmath").contains("linking exception"),
        )
        assertTrue(zh.getValue("android_license_note_project").contains("2026 DeepSeek"))
        assertTrue(en.getValue("android_license_note_project").contains("2026 DeepSeek"))
        assertTrue(zh.getValue("android_license_name_go_deps").contains("Go 服务端依赖"))
        assertTrue(en.getValue("android_license_name_go_deps").contains("Go server dependencies"))
        assertTrue(zh.getValue("android_license_section_copyleft").contains("copyleft"))
        assertTrue(en.getValue("android_license_section_copyleft").lowercase().contains("copyleft"))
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
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}
