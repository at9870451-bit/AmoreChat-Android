package app.amorechat.android

import androidx.compose.ui.graphics.Color
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 御姐 · 玫瑰夜幕与蜜桃云朵并列可选、互斥；默认仍蜜桃。 */
class AmoreYujieThemeTest {
    private fun preset(): ThemeConfig {
        val root = listOf(File("src/main/assets/theme-presets"), File("app/src/main/assets/theme-presets"))
            .first { it.isDirectory }
        val doc = JSONObject(File(root, "amore-yujie.json").readText()).put("theme_id", AmoreYujie.PRESET_ID)
        return ThemeCodec.parseObject(doc)
    }

    @Test fun yujiePresetIdentityAndTokens() {
        val config = preset()
        assertEquals("御姐 · 玫瑰夜幕", config.themeName)
        assertEquals(AmoreYujie.CATEGORY, config.themeCategory)
        assertEquals(AmoreYujie.PRESET_ID, config.themeId)
        assertTrue(AmoreYujie.isActive(config))
        assertFalse(AmorePink.isActive(config))
        assertFalse(AmoreYujie.isActive(ThemeConfig()))
        assertEquals("#8E2434", config.accent)
        assertEquals("#2E1626", config.cardBg)
        assertEquals("#FFF6E8", config.typography.hex("fg"))
        assertEquals("#C9B8A6", config.typography.hex("muted"))
        assertEquals("#C9A227", config.icons.hex("tint"))
        assertEquals(
            listOf(Color(0xFF3A1220), Color(0xFF2A0F24), Color(0xFF1E0F2E), Color(0xFF140A1E)),
            config.canvas.colors(),
        )
        assertTrue(themeButtons.all { config.inputBar.child("buttons").child(it).present })
    }

    @Test fun yujieStickersAreBundled() {
        val root = listOf(File("src/main/res/drawable-xxxhdpi"), File("app/src/main/res/drawable-xxxhdpi"))
            .first { it.isDirectory }
        for (name in listOf(
            "yujie_woman", "yujie_rose", "yujie_crown", "yujie_cat",
            "yujie_lipstick", "yujie_pearl", "yujie_bow",
        )) {
            val bytes = File(root, "$name.png").readBytes()
            assertTrue(name, bytes.size > 200 && bytes.copyOfRange(1, 4).contentEquals(byteArrayOf(80, 78, 71)))
        }
    }
}
