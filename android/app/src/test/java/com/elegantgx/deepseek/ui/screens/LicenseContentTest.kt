package com.elegantgx.deepseek.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 守住许可清单的两件事：条目不能漏（漏了就是分发义务没履行），版本不能漂
 * （页面写着旧版本比不写更误导）。
 *
 * 这里的版本常量与 `android/gradle/libs.versions.toml` 对齐。单测不读文件，
 * 所以升级依赖时要同时改这里和 `LicenseContent.kt`——两边不一致时本测试报错。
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

    private val sections = licenseSections()
    private val entries = sections.flatMap { it.entries }

    /** 按名称片段找条目；找不到时先给出可读的失败信息，避免 `first()` 抛空指针。 */
    private fun entry(namePart: String): LicenseEntry {
        val matches = entries.filter { it.name.contains(namePart) }
        assertTrue("缺少条目：$namePart", matches.isNotEmpty())
        return matches.first()
    }

    @Test
    fun `分组与条目都非空`() {
        assertTrue("许可清单不能为空", sections.isNotEmpty())
        sections.forEach { section ->
            assertTrue("分组标题不能为空", section.title.isNotBlank())
            assertTrue("分组「${section.title}」没有条目", section.entries.isNotEmpty())
        }
    }

    @Test
    fun `按本项目 宽松许可 copyleft 分组且组内按名称排序`() {
        assertEquals(
            listOf("本项目", "宽松许可", "copyleft 许可"),
            sections.map { it.title },
        )
        sections.forEach { section ->
            val names = section.entries.map { it.name }
            assertEquals("分组「${section.title}」的条目没有按名称排序", names.sorted(), names)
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
            assertTrue("缺少组件：$part", entries.any { it.name.contains(part) })
        }
        listOf("autolink", "gfm-tables", "task-list-items").forEach { extension ->
            assertTrue("缺少 commonmark 扩展：$extension", entries.any { it.name.contains(extension) })
        }
        assertEquals(
            "Go 服务端依赖只汇总一条",
            1,
            entries.count { it.name.contains("Go 服务端") },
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
        entries.filter { it.name.contains("commonmark") }.forEach { item ->
            assertEquals("${item.name} 版本与 version catalog 不一致", COMMONMARK_VERSION, item.version)
        }
        assertEquals(HALILIB_VERSION, entry("HaliLib").version)
        assertEquals(PRISM4J_VERSION, entry("Prism4j").version)
        assertEquals(JLATEXMATH_VERSION, entry("JLaTeXMath").version)
        assertEquals(MERMAID_VERSION, entry("mermaid").version)
    }

    @Test
    fun `mermaid 版本是 11_10_1`() {
        assertEquals("11.10.1", entry("mermaid").version)
    }

    @Test
    fun `JLaTeXMath 是 copyleft 且写明链接例外`() {
        val latex = entry("JLaTeXMath")
        assertTrue(
            "JLaTeXMath 的许可必须写明 GPL-2.0：${latex.license}",
            latex.license.contains("GPL-2.0"),
        )
        assertNotNull("JLaTeXMath 的 note 必须说明链接例外", latex.note)
        assertTrue("note 要提到链接例外", latex.note!!.contains("链接例外"))

        val copyleft = sections.single { it.title.contains("copyleft", ignoreCase = true) }
        assertTrue(
            "JLaTeXMath 必须落在 copyleft 分组",
            copyleft.entries.any { it.name.contains("JLaTeXMath") },
        )
        val permissive = sections.single { it.title == "宽松许可" }
        assertFalse(
            "copyleft 组件不能混进宽松许可分组",
            permissive.entries.any { it.name.contains("JLaTeXMath") },
        )
    }

    @Test
    fun `每个条目都有名称和许可`() {
        entries.forEach { item ->
            assertTrue("条目名称不能为空", item.name.isNotBlank())
            assertTrue("「${item.name}」的许可不能为空", item.license.isNotBlank())
            item.version?.let { version ->
                assertTrue("「${item.name}」的版本不能是空白", version.isNotBlank())
            }
        }
    }

    @Test
    fun `本项目以 MIT 发布且照抄作者年份`() {
        val project = sections.single { it.title == "本项目" }.entries.single()
        assertEquals("MIT", project.license)
        assertNotNull("本项目条目要写版权行", project.note)
        assertTrue("作者与年份照抄仓库根 LICENSE", project.note!!.contains("2026 DeepSeek"))
    }
}
