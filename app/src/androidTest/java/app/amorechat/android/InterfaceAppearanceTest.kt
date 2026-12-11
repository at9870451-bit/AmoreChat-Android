package app.amorechat.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class InterfaceAppearanceTest : AppearanceHarness() {
    private fun headerPixel():Color {
        val icon=compose.onNodeWithContentDescription("新建对话或打开市场").fetchSemanticsNode().boundsInRoot
        val image=compose.onRoot().captureToImage().toPixelMap()
        return image[image.width/2,icon.center.y.toInt().coerceIn(0,image.height-1)]
    }
    private fun closeColor(actual:Color,expected:Color) {
        assertTrue("Header pixel $actual expected $expected",abs(actual.red-expected.red)<.04f && abs(actual.green-expected.green)<.04f && abs(actual.blue-expected.blue)<.04f)
    }
    @Test fun defaultHeaderRevealsCanvasCustomTintAndTransparentOverlayWork() {
        val green=Color(0xFF18BFA2)
        val base=ThemeConfig().editing(listOf("background"),"type","solid")
            .editing(listOf("background"),"color","#18BFA2").operitSet("use_custom_colors",true)
        apply(base);route(Screen.APP)
        closeColor(headerPixel(),green)
        evidence("header-has-no-white-strip")
        val custom=base.operitSet("use_custom_app_bar_color",true).operitSet("custom_app_bar_color",0xFFBA2354.toInt())
        apply(custom);closeColor(headerPixel(),Color(0xFFBA2354))
        evidence("explicit-header-tint")
        apply(custom.operitSet("toolbar_transparent",true))
        closeColor(headerPixel(),green)
        apply(custom.operitSet("chat_header_transparent",true).operitSet("chat_header_overlay_mode",true))
        closeColor(headerPixel(),green)
        compose.onNodeWithTag("composer.draft").assertIsDisplayed()
        evidence("transparent-header-overlay")
    }
    @Test fun drawerTintAndSystemBarOptionsRenderInProductionApp() {
        val cfg=ThemeConfig().operitSet("use_custom_navigation_drawer_background_color",true)
            .operitSet("custom_navigation_drawer_background_color",0xFF223344.toInt())
            .operitSet("use_custom_navigation_drawer_accent_color",true).operitSet("custom_navigation_drawer_accent_color",0xFFBA2354.toInt())
            .operitSet("status_bar_transparent",true).operitSet("force_app_bar_content_color_enabled",true)
            .operitSet("app_bar_content_color_mode","light").operitSet("chat_header_history_icon_color",0xFFBA2354.toInt())
        apply(cfg);route(Screen.APP)
        assertEquals("#223344FF",cfg.page("sidebar").text("color"))
        val icon=compose.onNodeWithContentDescription("新建对话或打开市场").fetchSemanticsNode().boundsInRoot
        // The history icon is a Canvas without semantics. Tap its stable 40dp production hit area.
        val density=context.resources.displayMetrics.density
        compose.onRoot().performTouchInput { click(Offset(32*density,icon.center.y)) }
        compose.waitForIdle()
        compose.onNodeWithText("搜索对话内容…").assertIsDisplayed()
        evidence("drawer-custom-background-accent")
        apply(cfg.operitSet("navigation_drawer_water_glass",true).operitSet("navigation_drawer_button_liquid_glass",true))
        evidence("drawer-glass-partial")
        apply(cfg.operitSet("status_bar_hidden",true))
        compose.waitUntil(5_000) {
            var hidden=false
            compose.runOnUiThread {
                hidden=androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.statusBars())==false
            }
            hidden
        }
        evidence("status-bar-hidden")
    }
}
