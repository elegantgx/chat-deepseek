package com.elegantgx.deepseek.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import com.halilibo.richtext.ui.string.RichTextString
import com.halilibo.richtext.ui.string.RichTextStringStyle
import com.halilibo.richtext.ui.string.richTextString
import com.halilibo.richtext.ui.string.withFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A′ 的角标注解链路要用 JVM 测试钉住：HaliLib 的 `Builder.append(RichTextString)` 必须把
 * 迷你角标里的 `LinkAnnotation.Clickable` 复制进外层文本，且最终 `toAnnotatedString` 不丢注解。
 *
 * HaliLib 的 `toAnnotatedString` 是 `internal`（跨模块不可见），这里用反射调用它——
 * 依赖的是 alpha03 这份 AAR 的实际字节码，版本固定在本项目的 version catalog 里；
 * 它验证的是「注解能不能活着到达 Compose Text」，比只看源码更接近运行时。
 */
class CitationBadgeTest {

    private val listener = object : LinkInteractionListener {
        var clicked: Int? = null
        override fun onClick(link: LinkAnnotation) {
            clicked = (link as? LinkAnnotation.Clickable)
                ?.tag?.let(::citationIndexFromTag)
        }
    }

    @Test
    fun `角标注解会带到最终 AnnotatedString，范围就是数字本身`() {
        val annotated = citationBadge(42, listener).toAnnotatedStringForTest()

        assertEquals("42", annotated.text)
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(1, links.size)
        val link = links.single()
        assertEquals(0, link.start)
        assertEquals(2, link.end)
        val clickable = link.item as LinkAnnotation.Clickable
        // tag 能还原成来源编号；styles = null 保证不套链接色/下划线。
        assertEquals("citation:42", clickable.tag)
        assertEquals(42, citationIndexFromTag(clickable.tag))
        assertNull(clickable.styles)
    }

    @Test
    fun `角标仍是 10sp 上标，视觉不变`() {
        val annotated = citationBadge(1, listener).toAnnotatedStringForTest()

        // HaliLib 的 Superscript.DefaultStyle：10sp + BaselineShift.Superscript。
        // 生产代码不改这两项，只是额外叠了一个 styles = null 的点击注解。
        val span = annotated.spanStyles.single()
        assertEquals(10f, span.item.fontSize.value)
        assertEquals(BaselineShift.Superscript, span.item.baselineShift)
        // 链接不带样式：AnnotatedString 里只有上标这一个 span，没有链接色/下划线。
        assertEquals(1, annotated.spanStyles.size)
    }

    @Test
    fun `追加到外层文本后注解仍在，偏移随位置走`() {
        // 生产路径就是这个形状：外层正文 builder `append(迷你角标)`。这一步验证 HaliLib
        // `Builder.append(RichTextString)` 会把注解和 Superscript 格式一起复制、偏移平移。
        val outer = richTextString {
            append("正文")
            append(citationBadge(3, listener))
            append("尾")
        }

        val annotated = outer.toAnnotatedStringForTest()
        assertEquals("正文3尾", annotated.text)
        val link = annotated.getLinkAnnotations(0, annotated.length).single()
        assertEquals(2, link.start)
        assertEquals(3, link.end)
        assertEquals("citation:3", (link.item as LinkAnnotation.Clickable).tag)
        // 上标格式也随 append 合并进外层格式表，范围只盖住数字。
        val span = annotated.spanStyles.single()
        assertEquals(2, span.start)
        assertEquals(3, span.end)
        assertEquals(10f, span.item.fontSize.value)
    }

    @Test
    fun `角标嵌套在粗体里也保留注解`() {
        // 正文里可能出现 `**注意[citation:N]**`：外层已经 push 了 Bold，仍要能追加迷你角标
        // 并把注解复制进去（不能因为「注解未闭合」炸掉 Compose 的 AnnotatedString.Builder）。
        val outer = richTextString {
            withFormat(RichTextString.Format.Bold) {
                append("注意")
                append(citationBadge(5, listener))
            }
        }

        val annotated = outer.toAnnotatedStringForTest()
        assertEquals("注意5", annotated.text)
        val link = annotated.getLinkAnnotations(0, annotated.length).single()
        assertEquals(2, link.start)
        assertEquals(3, link.end)
        assertEquals("citation:5", (link.item as LinkAnnotation.Clickable).tag)
        // 粗体只盖住「注意」，上标只盖住数字；两段样式互不吞并。
        assertEquals(1, annotated.spanStyles.count { it.item.fontWeight == FontWeight.Bold })
        assertEquals(1, annotated.spanStyles.count { it.item.fontSize.value == 10f })
    }

    @Test
    fun `同一 tag 与同一监听器构建的角标相等`() {
        // 这是「整篇正文不因重组重排」的前提：LinkAnnotation.Clickable.equals 会比较 listener，
        // 生产代码用 remember 住监听器，所以每次重组构建出的角标必须 equal。
        assertEquals(citationBadge(1, listener), citationBadge(1, listener))
        assertEquals(citationBadge(42, listener), citationBadge(42, listener))
        assertNotEquals(citationBadge(1, listener), citationBadge(2, listener))
    }

    @Test
    fun `监听器能收到点击并还原编号`() {
        val annotated = citationBadge(7, listener).toAnnotatedStringForTest()
        val clickable = annotated.getLinkAnnotations(0, annotated.length)
            .single().item as LinkAnnotation.Clickable
        clickable.linkInteractionListener?.onClick(clickable)
        assertEquals(7, listener.clicked)
    }

    /**
     * HaliLib 的 `toAnnotatedString(style, contentColor)` 与 `resolveDefaults()` 都是 internal，
     * 名字被编出 hash 后缀，只能按前缀反射调用；参数是 `RichTextStringStyle` 与 `Color`
     * 的内联存储（long）。HaliLib 渲染前会先 resolveDefaults（见 BasicRichText 的样式解析），
     * 所以这里用解析后的样式等价于真实渲染时的 string style。
     */
    private fun RichTextString.toAnnotatedStringForTest(): AnnotatedString {
        val resolve = RichTextStringStyle::class.java.declaredMethods.single {
            it.name.startsWith("resolveDefaults")
        }
        resolve.isAccessible = true
        val style = resolve.invoke(RichTextStringStyle.Default) as RichTextStringStyle

        val method = RichTextString::class.java.declaredMethods.single {
            it.name.startsWith("toAnnotatedString")
        }
        method.isAccessible = true
        return method.invoke(this, style, Color.Black.value.toLong()) as AnnotatedString
    }
}
