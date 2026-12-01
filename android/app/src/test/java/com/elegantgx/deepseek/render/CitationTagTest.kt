package com.elegantgx.deepseek.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A′ 的角标可点注解用 `citation:N` 作为 tag，点了以后要能还原出来源编号。
 *
 * 这里只钉纯逻辑：构造/解析必须一一对应，且不把别的链接 tag 误当成角标
 * （正文普通链接走 HaliLib 的 `Format.Link`，将来也可能出现别的注解）。
 */
class CitationTagTest {

    @Test
    fun `tag 形状固定为 citation 冒号编号`() {
        assertEquals("citation:1", citationTag(1))
        assertEquals("citation:3", citationTag(3))
        assertEquals("citation:42", citationTag(42))
    }

    @Test
    fun `编号与 tag 可以互相还原`() {
        for (index in listOf(1, 2, 9, 10, 11, 42, 999, 12_345)) {
            assertEquals(index, citationIndexFromTag(citationTag(index)))
        }
    }

    @Test
    fun `其它 tag 一律解析为 null`() {
        val notCitation = listOf(
            "",
            "citation:",
            "citation:0",
            "citation:00",
            "citation:01",
            "citation:-1",
            "citation:1.0",
            "citation:abc",
            "citation:1x",
            "citation:1 ",
            " citation:1",
            "Citation:1",
            "https://example.com",
            "mailto:a@example.com",
        )
        notCitation.forEach { tag ->
            assertNull("tag=$tag", citationIndexFromTag(tag))
        }
    }
}
