package app.amorechat.android

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 少年·清风 / 国风·青竹 / 赛博·霓虹 / 森系·精灵与蜜桃/御姐并列可选；
 *  默认仍蜜桃，赛博强制深色、其余新主题强制浅色。 */
class AmoreNewThemesTest {
    private fun preset(style: AmoreStyle): ThemeConfig {
        val root = listOf(File("src/main/assets/theme-presets"), File("app/src/main/assets/theme-presets"))
            .first { it.isDirectory }
        val doc = JSONObject(File(root, "${style.category}.json").readText())
            .put("theme_id", style.presetId)
        return ThemeCodec.parseObject(doc)
    }

    @Test fun newPresetsIdentityAndDarkFlags() {
        val expected = listOf(
            Triple(AmoreStyles.shaonian, "少年·清风", false),
            Triple(AmoreStyles.guofeng, "国风·青竹", false),
            Triple(AmoreStyles.cyber, "赛博·霓虹", true),
            Triple(AmoreStyles.senxi, "森系·精灵", false),
            Triple(AmoreStyles.bazong, "霸总·夜幕", true),
            Triple(AmoreStyles.yangguang, "阳光·学长", false),
            Triple(AmoreStyles.gongzi, "公子·竹影", false),
            Triple(AmoreStyles.cyberboy, "赛博·少年", true),
            Triple(AmoreStyles.knight, "骑士·银辉", false),
            Triple(AmoreStyles.vampire, "血族·夜宴", true),
            Triple(AmoreStyles.doctor, "医生·温柔", false),
            Triple(AmoreStyles.esports, "电竞·少年", true),
        )
        for ((style, name, dark) in expected) {
            val config = preset(style)
            assertEquals(name, config.themeName)
            assertEquals(style.category, config.themeCategory)
            assertEquals(style.presetId, config.themeId)
            assertEquals(dark, style.dark)
            assertSame(style, AmoreStyles.forConfig(config))
            assertFalse(AmorePink.isActive(config))
            assertTrue(themeButtons.all { config.inputBar.child("buttons").child(it).present })
            assertEquals(4, config.canvas.colors().size)
        }
        // 十四套互斥、预设 id 不撞、默认蜜桃不变。
        assertEquals(14, AmoreStyles.all.map { it.category }.distinct().size)
        assertEquals(14, AmoreStyles.all.map { it.presetId }.distinct().size)
        assertEquals(AmorePink.PRESET_ID, AmoreStyles.all.first().presetId)
        assertNull(AmoreStyles.forConfig(ThemeConfig()))
    }

    @Test fun newHeroStickersAreBundled() {
        val root = listOf(File("src/main/res/drawable-xxxhdpi"), File("app/src/main/res/drawable-xxxhdpi"))
            .first { it.isDirectory }
        for (name in listOf("shaonian_boy", "guofeng_girl", "cyber_girl", "senxi_elf", "bazong_man", "yangguang_boy", "gongzi_man", "cyber_boy", "knight_man", "vampire_man", "doctor_man", "esports_boy")) {
            val bytes = File(root, "$name.png").readBytes()
            assertTrue(name, bytes.size > 200 &&
                bytes.copyOfRange(1, 4).contentEquals(byteArrayOf(80, 78, 71)))
        }
    }
}
