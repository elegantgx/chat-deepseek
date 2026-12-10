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

class PreferencesTest {

    @Test
    fun `没设置过时跟随系统`() {
        val preferences = Preferences.empty()

        assertTrue(preferences.fontFollowSystem)
        assertNull(preferences.fontSizePercent)
        assertEquals(1f, Preferences.fontScale(preferences))
    }

    @Test
    fun `关掉跟随系统才用自定义档位，打开时忽略它`() {
        val custom = Preferences.empty()
            .withFontFollowSystem(false)
            .withFontSizePercent(125)
        assertFalse(custom.fontFollowSystem)
        assertEquals(125, custom.fontSizePercent)
        assertEquals(1.25f, Preferences.fontScale(custom))

        val following = Preferences.empty()
            .withFontFollowSystem(true)
            .withFontSizePercent(85)
        assertEquals(1f, Preferences.fontScale(following))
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
