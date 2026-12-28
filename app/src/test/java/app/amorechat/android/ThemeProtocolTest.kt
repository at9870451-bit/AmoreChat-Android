package app.amorechat.android

import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ThemeProtocolTest {
    @Test fun unknownFieldsSurviveEditorRoundTripAndInvalidValuesFallBackIndependently() {
        val config = ThemeCodec.parseObject(JSONObject("""{
            "schema_version":2,"theme_name":"试验","future":{"key":7},
            "background":{"type":"image","imageUrl":"javascript:bad()"},
            "input_bar":{"radius":"big","fontSize":17,"alpha":8,"fg":"#23AB90CC",
                "states":{"focus":{"borderColor":"#FFFFFF"},"sending":{"borderColor":"#0000FF"}},
                "buttons":{"attach":{"glyph":"heart","pressed":{"alpha":0.6},"future":"preserved"}}}
        }"""))
        assertEquals(2, config.schemaVersion)
        assertNull(config.canvas.imageUrl)
        assertNull(config.inputBar.radius)
        assertNull(config.inputBar.alpha)
        assertEquals(17f, config.inputBar.number("fontSize", 10f..36f)!!, 0f)
        assertEquals(0xCC23AB90.toInt(), parseThemeColor(config.inputBar.fg)!!.toArgb())
        assertEquals("#0000FF", config.input("focus", "sending").hex("borderColor"))
        val edited = config.editing(listOf("input_bar", "buttons", "attach"), "minSize", 46).custom("已编辑")
        assertEquals(7, edited.toJson().getJSONObject("future").getInt("key"))
        val attach = edited.inputBar.child("buttons").child("attach")
        assertEquals("preserved", attach.text("future"))
        assertEquals(46f, attach.number("minSize", 36f..64f)!!, 0f)
        assertEquals(.6f, attach.child("pressed").alpha!!, 0f)
        assertEquals("diy", edited.themeCategory)
        assertEquals("试验", config.themeName)
    }

    @Test fun windowsAndUrlsAreValidatedWithoutNetwork() {
        val from = Instant.parse("2026-12-24T00:00:00Z")
        val end = from.plusSeconds(86400)
        val config = ThemeCodec.parseObject(JSONObject().put("theme_start_time",from.toString()).put("theme_end_time",end.toString()))
        assertTrue(config.available(from)); assertFalse(config.available(from.minusSeconds(1))); assertFalse(config.available(end))
        assertTrue(themeImageReference("/theme-presets/christmas-background.png"))
        assertTrue(themeImageReference("https://cdn.example.com/art.webp?version=2"))
        for (invalid in listOf("//cdn.example.com/x.png", "https://id@cdn.example.com/x.png", "file:///x.png",
            "/theme-presets/../x.png", "http://cdn.example.com/x.png")) assertFalse(invalid, themeImageReference(invalid))
    }

    @Test fun bothBundledThemesHaveAllNativeComponentConfigurations() {
        val root = listOf(File("src/main/assets/theme-presets"), File("app/src/main/assets/theme-presets")).first { it.isDirectory }
        for (name in listOf("christmas", "spring")) {
            val config = ThemeCodec.parseObject(JSONObject(File(root, "$name.json").readText()))
            assertEquals(2, config.themeVersion)
            assertEquals(name, config.animations.splash.text("festival"))
            assertEquals(if (name == "christmas") true else false, config.animations.snow)
            assertEquals(if (name == "spring") true else false, config.animations.fireworks)
            assertTrue(themeButtons.all { config.inputBar.child("buttons").child(it).present })
            assertTrue(themeInputStates.all { config.inputBar.child("states").child(it).present })
            for (file in listOf("background", "splash", "cover")) {
                val bytes = File(root, "$name-$file.png").readBytes()
                assertTrue(bytes.size > 200 && bytes.copyOfRange(1,4).contentEquals(byteArrayOf(80,78,71)))
            }
        }
    }
}
