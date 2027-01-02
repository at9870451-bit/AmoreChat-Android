package app.amorechat.android

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import androidx.compose.ui.graphics.toArgb
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Plain JUnit with an in-memory preferences store: no Robolectric or device runtime. */
class AppearanceModeRegressionTest {
    private fun decode(value: ThemeConfig) = ThemeCodec.parseObject(JSONObject(value.toJson().toString()))

    @Test fun unrelatedOperitEditsDoNotOverrideNativeModeButExplicitStudioModesSurviveReload() {
        val unrelated = ThemeConfig().operitSet("use_custom_colors", true)
            .operitSet("custom_primary_color", 0xFF123456.toInt())
        for (mode in listOf("light", "dark", "system")) {
            assertEquals(mode, decode(unrelated).appearanceMode(mode))
        }
        val dark = unrelated.operitSet("use_system_theme", false).operitSet("theme_mode", "dark")
        assertEquals("dark", decode(dark).appearanceMode("light"))
        assertEquals("light", decode(dark.operitSet("theme_mode", "light")).appearanceMode("dark"))
        assertEquals("system", decode(dark.operitSet("use_system_theme", true)).appearanceMode("light"))
        assertFalse(appearanceIsDark("system", false))
        assertTrue(appearanceIsDark("system", true))
        assertFalse(appearanceIsDark("light", true))
        assertTrue(appearanceIsDark("dark", false))
    }

    @Test fun nativeResetPersistsEmptyTargetAndClearsOnlyItsDraft() {
        val store = PreferenceStore()
        ThemeManager.resetForTests(store.context, true)
        val global = ThemeCodec.parseObject(JSONObject("""{"cards":{"bg":"#123456"},"background":{"color":"#234567"}}"""))
        val persona = global.operitSet("use_system_theme", false).operitSet("theme_mode", "dark")
        assertTrue(ThemeManager.applyTarget("", global))
        assertTrue(ThemeManager.applyTarget("A", persona))
        assertTrue(ThemeManager.applyTarget("B", persona.operitSet("theme_mode", "light")))
        ThemeManager.selectTarget("")
        assertTrue(ThemeManager.saveDraft(global))
        ThemeManager.selectTarget("B")
        assertTrue(ThemeManager.saveDraft(persona))
        ThemeManager.selectTarget("A")
        assertNull(ThemeManager.draft())
        assertTrue(ThemeManager.saveDraft(persona))
        store.values["favorites"] = setOf("-1")
        store.values["catalog"] = "{}"
        val untouched = store.values.filterKeys { it != themeTargetKey("A") && it != themeDraftKey("A") && it != "explicit" }

        assertTrue(ThemeManager.resetLocal("A"))
        assertTrue(ThemeManager.config.isDefault)
        assertFalse(ThemeManager.config.operit.enabled)
        assertNull(ThemeManager.config.cardBg)
        assertNull(ThemeManager.config.background)
        assertNull(ThemeManager.draft())
        assertEquals(untouched, store.values.filterKeys { it != themeTargetKey("A") && it != themeDraftKey("A") && it != "explicit" })

        ThemeManager.resetForTests(store.context)
        ThemeManager.selectTarget("A")
        assertTrue(ThemeManager.config.isDefault) // Must not inherit the global DIY palette after restart.
        assertEquals("light", ThemeManager.config.appearanceMode("light"))
        assertEquals("dark", ThemeManager.config.appearanceMode("dark"))
        assertEquals("system", ThemeManager.config.appearanceMode("system"))
        assertNull(ThemeManager.draft())
        ThemeManager.selectTarget("B")
        assertEquals("light", ThemeManager.config.appearanceMode("system"))
        assertNotNull(ThemeManager.draft())
        ThemeManager.selectTarget("")
        assertEquals("#123456", ThemeManager.config.cardBg)
        assertNotNull(ThemeManager.draft())
        assertTrue(ThemeManager.resetLocal())
        assertNull(ThemeManager.draft())
        assertEquals("light", ThemeManager.targetConfig("B").appearanceMode("system"))
    }

    @Test fun studioResetDropsLegacyPaletteAndRemainsDraftUntilSaved() {
        val legacy = ThemeCodec.parseObject(JSONObject("""{"cards":{"bg":"#112233","fg":"#FFFFFF"},"buttons":{"primaryBg":"#445566"},"background":{"color":"#000000"},"typography":{"fg":"#FFFFFF"},"animations":{"snow":{"enabled":true}},"future":{"keep":42}}"""))
            .operitSet("use_custom_colors", true).operitSet("custom_primary_color", 0xFF778899.toInt())
            .operitSet("custom_ai_avatar_uri", "owned-avatar").operitSet("custom_chat_title", "my title")
        val session = OperitThemeSession("A", legacy)
        session.reset()
        assertTrue(session.dirty)
        assertEquals(legacy, session.baseline)
        val reset = decode(session.draft)
        assertNull(reset.background)
        assertNull(reset.cardBg)
        assertNull(reset.cardFg)
        assertNull(reset.accent)
        assertNull(reset.typography.hex("fg"))
        assertFalse(reset.animations.snow)
        assertEquals("system", reset.appearanceMode("dark"))
        assertEquals("owned-avatar", reset.operit.s("custom_ai_avatar_uri"))
        assertEquals("my title", reset.operit.s("custom_chat_title"))
        assertEquals(42, reset.toJson().getJSONObject("future").getInt("keep"))
        session.discard()
        assertEquals(legacy, session.draft)
    }

    @Test fun deepSeekLightProjectionAndVariantSelection() {
        val dark = ThemeCodec.parseObject(JSONObject(
            """{"theme_name":"DeepSeek","theme_version":3,"theme_category":"amore-deepseek",""" +
            """"background":{"color":"#111111","colors":["#111111","#111111"]},""" +
            """"user_bubble":{"bg":"#26315E","fg":"#FFFFFF"},""" +
            """"input_bar":{"bg":"#1F1F1F","fg":"#FFFFFF","labels":{"thinking":{"bg":"#262626"}}},""" +
            """"typography":{"fg":"#FFFFFF","muted":"#A6A6A6"}}"""))
        val light = deepSeekLightConfig(dark)
        assertEquals("amore-deepseek", light.themeCategory)
        assertEquals("#FFFFFF", light.background)
        assertEquals("#E3EBFF", light.userBubble.bg)
        assertEquals("#171717", light.userBubble.fg)
        assertEquals("#F5F5F5", light.inputBar.bg)
        assertEquals("#171717", light.typography.hex("fg"))
        // Stored document is not rewritten by the render projection.
        assertEquals("#111111", dark.background)
        assertEquals("#26315E", dark.userBubble.bg)
        // Variant selection: light only when effective dark is explicitly false.
        assertFalse(AmoreStyles.forConfig(dark, false)!!.dark)
        assertTrue(AmoreStyles.forConfig(dark, true)!!.dark)
        assertTrue(AmoreStyles.forConfig(dark)!!.dark)
        assertEquals(0xFF111111.toInt(), AmoreStyles.deepSeek(true).sheetBackground.toArgb())
        assertEquals(0xFFFFFFFF.toInt(), AmoreStyles.deepSeek(false).sheetBackground.toArgb())
        assertEquals(0xFFE3EBFF.toInt(), AmoreStyles.deepSeek(false).selectedRow.toArgb())
        // Non-DeepSeek configs pass through untouched.
        val other = ThemeCodec.parseObject(JSONObject("""{"theme_category":"amore-pink"}"""))
        assertSame(other, deepSeekLightConfig(other))
    }

    /** Proxy only the storage interface; ContextWrapper is supplied by AGP's mockable android.jar. */
    private class PreferenceStore {
        val values = linkedMapOf<String, Any>()
        private val pending = linkedMapOf<String, Any?>()
        private var clearing = false
        private val editor: SharedPreferences.Editor = Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "clear" -> { clearing = true; proxy }
                "remove" -> { pending[args!![0] as String] = null; proxy }
                "commit", "apply" -> {
                    if (clearing) values.clear()
                    pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                    pending.clear(); clearing = false
                    if (method.name == "commit") true else null
                }
                else -> if (method.name.startsWith("put")) { pending[args!![0] as String] = args[1]; proxy } else null
            }
        } as SharedPreferences.Editor
        private val preferences: SharedPreferences = Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "edit" -> editor
                "getAll" -> values.toMap()
                "contains" -> values.containsKey(args!![0])
                else -> if (method.name.startsWith("get")) values[args!![0] as String] ?: args[1] else null
            }
        } as SharedPreferences
        val context: Context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences
        }
    }
}
