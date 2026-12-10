package com.elegantgx.deepseek.ui.screens

import com.elegantgx.deepseek.R
import com.elegantgx.deepseek.data.text.UiText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

        private fun entry(namePart: String): LicenseEntry {
        val matches = entries.filter { fakeResolve(it.name).contains(namePart) }
        assertTrue("缺少条目：$namePart", matches.isNotEmpty())
        return matches.first()
    }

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
    fun `按许可证分组、组标题即许可证名，分组与条目都非空`() {
        assertTrue("许可清单不能为空", sections.isNotEmpty())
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
        sections.forEach { section ->
            assertTrue("分组「${fakeResolve(section.title)}」没有条目", section.entries.isNotEmpty())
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
    fun `每个条目的许可全文都在 assets 里且是那个许可证，许可页文案只讲用户关心的事`() {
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
