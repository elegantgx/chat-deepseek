package com.elegantgx.deepseek.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 12 抽屉重命名的判据，语义照 Web `components/sider/SessionItem.tsx`：
 * `title.trim() && title.trim() !== displayTitle` 才真的发改名。
 *
 * 只测纯函数 `renameTarget` / `displaySessionTitle`，不碰 Compose，也不需要设备
 * （与 `ui/screens/chat/BrowseUrlTest` 同一类）。空标题的显示文案由调用方传入资源值，
 * 这里用与 zh 资源相同的字符串参与断言。
 */
class SessionActionsTest {

    /** 与 `values-zh/strings_web.xml` 的 `untitled_chat` 一致。 */
    private val untitled = "新对话"

    @Test
    fun `正常输入返回 trim 后的标题`() {
        assertEquals("新标题", renameTarget("  新标题  ", "旧标题", untitled))
    }

    @Test
    fun `纯空白输入不改名`() {
        assertNull(renameTarget("", "旧标题", untitled))
        assertNull(renameTarget("   ", "旧标题", untitled))
        assertNull(renameTarget(" \n\t ", "旧标题", untitled))
    }

    @Test
    fun `只改了首尾空格不算改名`() {
        assertNull(renameTarget(" 旧标题 ", "旧标题", untitled))
        // 完全没改也不该白写一次服务端。
        assertNull(renameTarget("旧标题", "旧标题", untitled))
    }

    @Test
    fun `空标题输入新对话不算改名`() {
        // 空标题在列表与重命名框里都显示「新对话」，原样保存时两边是同一个标题。
        assertNull(renameTarget("新对话", "", untitled))
        assertNull(renameTarget("  新对话  ", "   ", untitled))
    }

    @Test
    fun `空标题下输入别的标题就改名`() {
        assertEquals("别的", renameTarget("别的", "", untitled))
        assertEquals("别的", renameTarget("  别的 ", "  ", untitled))
    }

    @Test
    fun `空标题的显示值回落为新对话`() {
        assertEquals("新对话", displaySessionTitle("", untitled))
        assertEquals("新对话", displaySessionTitle("   ", untitled))
        assertEquals("已有标题", displaySessionTitle("已有标题", untitled))
    }
}
