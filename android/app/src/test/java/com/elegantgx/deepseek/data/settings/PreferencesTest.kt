package com.elegantgx.deepseek.data.settings

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 字号偏好是 Android 先加的两个键（Web 还没有字号设置）。
 *
 * 两条要守住：默认**跟随系统**（没设置过时不替用户定字号），以及只认 [Preferences.FONT_PERCENTS]
 * 里的档位——服务端存的是不透明 JSON，手改或旧版本写进来的值不该让界面崩。
 */
class PreferencesTest {

    @Test
    fun `没设置过时跟随系统`() {
        val preferences = Preferences.empty()

        assertTrue(preferences.fontFollowSystem)
        assertNull(preferences.fontSizePercent)
        assertEquals(1f, Preferences.fontScale(preferences))
    }

    @Test
    fun `关掉跟随系统才用自定义档位`() {
        val preferences = Preferences.empty()
            .withFontFollowSystem(false)
            .withFontSizePercent(125)

        assertFalse(preferences.fontFollowSystem)
        assertEquals(125, preferences.fontSizePercent)
        assertEquals(1.25f, Preferences.fontScale(preferences))
    }

    @Test
    fun `跟随系统时忽略自定义档位`() {
        val preferences = Preferences.empty()
            .withFontFollowSystem(true)
            .withFontSizePercent(85)

        assertEquals(1f, Preferences.fontScale(preferences))
    }

    @Test
    fun `白名单外的档位当没设置过`() {
        val preferences = Preferences.from(
            buildJsonObject {
                put("fontSize", JsonPrimitive(73))
                put("fontFollowSystem", JsonPrimitive(false))
            },
        )

        assertNull(preferences.fontSizePercent)
        assertEquals(1f, Preferences.fontScale(preferences))
    }

    @Test
    fun `写字号不动未知键`() {
        val preferences = Preferences.from(
            buildJsonObject {
                put("location", JsonPrimitive("auto"))
                put("ttsVoice", JsonPrimitive("stella"))
            },
        )

        val next = preferences.withFontFollowSystem(false).withFontSizePercent(110)

        assertEquals("auto", next.raw["location"]?.jsonPrimitive?.content)
        assertEquals("stella", next.raw["ttsVoice"]?.jsonPrimitive?.content)
        assertEquals(110, next.fontSizePercent)
    }

    @Test
    fun `非法档位在写入前就被挡住`() {
        assertFailsWith<IllegalArgumentException> {
            Preferences.empty().withFontSizePercent(80)
        }
    }
}
