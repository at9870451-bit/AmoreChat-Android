package app.amorechat.android

import androidx.compose.ui.graphics.Color
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 蜜桃云朵 · 粉蓝梦境 is the default theme; its preset must stay in sync
 *  with the iOS amore-pink.json tokens the native pink layer expects. */
class AmorePinkThemeTest {
    private fun preset(): ThemeConfig {
        val root = listOf(File("src/main/assets/theme-presets"), File("app/src/main/assets/theme-presets"))
            .first { it.isDirectory }
        val doc = JSONObject(File(root, "amore-pink.json").readText()).put("theme_id", AmorePink.PRESET_ID)
        return ThemeCodec.parseObject(doc)
    }

    @Test fun pinkPresetIdentityAndTokens() {
        val config = preset()
        assertEquals("蜜桃云朵 · 粉蓝梦境", config.themeName)
        assertEquals(AmorePink.CATEGORY, config.themeCategory)
        assertEquals(AmorePink.PRESET_ID, config.themeId)
        assertTrue(AmorePink.isActive(config))
        assertFalse(AmorePink.isActive(ThemeConfig()))
        assertEquals("#FF5C9A", config.accent)
        assertEquals("#FFF9FB", config.cardBg)
        assertEquals("#5B2333", config.typography.hex("fg"))
        assertEquals("#A06A7A", config.typography.hex("muted"))
        assertEquals("#E83E7E", config.icons.hex("tint"))
        assertEquals(
            listOf(Color(0xFFFFDCE9), Color(0xFFFCE7F3), Color(0xFFF8E9F6), Color(0xFFE3F0FF)),
            config.canvas.colors(),
        )
        // 深度思考粉胶囊紫字 / 智能搜索蓝胶囊蓝字
        val labels = config.inputBar.child("labels")
        assertEquals("#FFE0EE", labels.child("thinking").hex("bg"))
        assertEquals("#7A4AE2", labels.child("thinking").hex("fg"))
        assertEquals("#DCEBFF", labels.child("search").hex("bg"))
        assertEquals("#4A6FE3", labels.child("search").hex("fg"))
        assertTrue(themeButtons.all { config.inputBar.child("buttons").child(it).present })
    }

    @Test fun pinkStickersAreBundled() {
        val root = listOf(File("src/main/res/drawable-xxxhdpi"), File("app/src/main/res/drawable-xxxhdpi"))
            .first { it.isDirectory }
        for (name in listOf(
            "amore_bow_big", "amore_bow_blue", "amore_bow_input", "amore_bow_pink",
            "amore_butterfly_pink", "amore_cat_face", "amore_cat_input", "amore_cat_left",
            "amore_cloud_pink", "amore_girl_cloud", "amore_girl_settings", "amore_heart_blue",
            "amore_paw", "amore_paw_chat", "amore_strawberry", "amore_strawberry_input",
        )) {
            val bytes = File(root, "$name.png").readBytes()
            assertTrue(name, bytes.size > 200 && bytes.copyOfRange(1, 4).contentEquals(byteArrayOf(80, 78, 71)))
        }
    }
}
