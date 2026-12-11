package app.amorechat.android

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ThemeStudioAppearanceTest : AppearanceHarness() {
    @Test fun fiveTabsBasicColorsFontsSaveAndReopen() {
        studio()
        listOf("basic","background","chat","input","interface").forEach {
            tab(it);compose.onNodeWithTag("operit.theme.tab.$it").assertIsSelected();evidence("tab-$it")
        }
        tab("basic")
        clickText("跟随系统")
        clickText("深色");save()
        assertEquals("dark",ThemeManager.config.operit.s("theme_mode"))
        compose.runOnIdle { assertEquals(android.graphics.Color.BLACK,background) }
        studio()
        compose.onNodeWithText("深色").assertIsSelected()
        clickText("浅色")
        clickText("自定义配色")
        clickText("主色")
        compose.onNode(hasSetTextAction()).performTextReplacement("#FFB52663")
        compose.onNodeWithText("确认").performClick()
        clickText("自定义字体")
        clickText("等宽")
        save()
        assertEquals(0xFFB52663.toInt(),ThemeManager.config.operit.i("custom_primary_color"))
        assertEquals("monospace",ThemeManager.config.operit.s("system_font_name"))
        compose.runOnIdle { assertNotNull(family);assertEquals(0xFFB52663.toInt(),primary) }
        studio()
        compose.onNodeWithText("等宽").assertIsSelected()
        evidence("saved-colors-font-reopened")
    }
    @Test fun draftCancelDiscardSaveResetAndPersonaScopeStayIsolated() {
        studio()
        clickText("自定义配色")
        assertFalse("Draft must not apply globally",ThemeManager.config.operit.b("use_custom_colors"))
        clickText("关闭")
        compose.onNodeWithTag("operit.theme.leave.cancel").performClick()
        assertEquals(0,closed)
        compose.onNodeWithTag("operit.theme.discard").performScrollTo().performClick()
        assertFalse(ThemeManager.config.operit.b("use_custom_colors"))
        clickText("自定义配色")
        clickText("关闭")
        compose.onNodeWithTag("operit.theme.leave.discard").performClick()
        assertEquals(1,closed)
        studio()
        clickText("自定义配色")
        clickText("关闭")
        compose.onNodeWithTag("operit.theme.leave.save").performClick()
        assertEquals(2,closed)
        assertTrue(ThemeManager.targetConfig("").operit.b("use_custom_colors"))
        studio()
        clickText("全局本机主题 ▾")
        compose.onNodeWithText("模拟器人设").performClick()
        compose.waitForIdle()
        assertFalse("Persona does not inherit global Operit settings",ThemeManager.targetConfig("emulator-persona").operit.b("use_custom_colors"))
        clickText("跟随系统")
        clickText("深色");save()
        assertEquals("dark",ThemeManager.targetConfig("emulator-persona").operit.s("theme_mode"))
        assertTrue(ThemeManager.targetConfig("").operit.b("use_custom_colors"))
        studio()
        compose.onNodeWithText("深色").assertIsSelected()
        evidence("persona-save-reopened")
        compose.onNodeWithTag("operit.theme.reset").performScrollTo().performClick()
        save()
        assertTrue(ThemeManager.targetConfig("emulator-persona").operit.b("use_system_theme"))
        clickText("模拟器人设 ▾")
        compose.onNodeWithText("全局本机主题").performClick()
        compose.waitForIdle()
        assertTrue(ThemeManager.config.operit.b("use_custom_colors"))
        evidence("global-isolated-after-persona-reset")
    }
}
