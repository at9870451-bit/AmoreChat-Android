package app.amorechat.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceControlsTest : AppearanceHarness() {
    private fun panel(tab:Int,config:ThemeConfig=ThemeConfig()) {
        compose.runOnIdle { panelTab=tab;panelDraft=config }
        route(Screen.PANEL)
    }
    private fun toggle(key:String,label:String) {
        val before=panelDraft.operit.b(key)
        clickText(label)
        compose.runOnIdle { assertEquals("$key UI toggle",!before,panelDraft.operit.b(key)) }
        clickText(label)
        compose.runOnIdle { assertEquals("$key UI toggle round-trip",before,panelDraft.operit.b(key)) }
    }
    private fun slider(label:String,value:Float) {
        val matcher=SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and hasAnySibling(hasText(label,substring=true))
        compose.onNode(matcher).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        compose.waitForIdle()
    }
    @Test fun basicFontAndColorChoicesCycleWithRenderedEffects() {
        panel(0,ThemeConfig().operitSet("use_system_theme",false).operitSet("use_custom_colors",true).operitSet("use_custom_font",true))
        toggle("use_system_theme","跟随系统")
        for((label,mode) in listOf("浅色" to "light","深色" to "dark")) {
            compose.onNode(hasText(label) and hasParent(hasAnySibling(hasText("外观")))).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(mode,panelDraft.operit.s("theme_mode"))
            compose.runOnIdle { assertEquals(if(mode=="dark")android.graphics.Color.BLACK else android.graphics.Color.WHITE,background) }
        }
        for((label,mode) in listOf("自动" to "auto","浅色" to "light","深色" to "dark")) {
            // "light" and "dark" also occur in appearance; select inside the foreground choices group.
            compose.onNode(hasText(label) and hasAnyAncestor(hasAnyChild(hasText("前景文字")))).performScrollTo().performClick()
            assertEquals(mode,panelDraft.operit.s("on_color_mode"))
        }
        for((label,name) in listOf("系统默认" to "default","衬线" to "serif","无衬线" to "sans-serif","等宽" to "monospace","手写" to "cursive")) {
            clickText(label)
            assertEquals(name,panelDraft.operit.s("system_font_name"))
            compose.runOnIdle { assertNotNull("$name registered",operitTypeface(context,panelDraft.operit));assertNotNull(family) }
        }
        slider("字号倍率",1.3f)
        assertEquals(1.3f,panelDraft.operit.f("font_scale"),.02f)
        evidence("global-system-fonts")
        clickText("本机文件");assertEquals("file",panelDraft.operit.s("font_type"))
        compose.onNodeWithText("选择 TTF / OTF / TTC").assertExists()
        evidence("font-file-control")
    }
    @Test fun backgroundControlsToggleAndSliderActuallyUpdateProjection() {
        panel(1,ThemeConfig().operitSet("use_background_image",true))
        toggle("use_background_image","启用自定义背景")
        toggle("use_background_blur","图片模糊")
        clickText("图片模糊")
        slider("模糊半径",12f);slider("不透明度",.65f)
        assertEquals(12f,panelDraft.page("chat").number("blur",0f..30f)!!,.05f)
        assertEquals(.65f,panelDraft.operit.f("background_image_opacity"),.02f)
        clickText("视频")
        toggle("video_background_muted","静音");toggle("video_background_loop","循环播放")
        assertEquals("video",panelDraft.operit.s("background_media_type"))
        evidence("background-video-options")
        clickText("图片");assertEquals("image",panelDraft.operit.s("background_media_type"))
    }
    @Test fun chatCursorBubbleAvatarAndEveryDisplaySwitchRoundTrip() {
        panel(2)
        toggle("cursor_user_bubble_follow_theme","用户气泡跟随主题")
        toggle("cursor_user_bubble_liquid_glass","用户气泡液态玻璃（Android 13+）")
        toggle("cursor_user_bubble_water_glass","用户气泡水玻璃（Android 13+）")
        clickText("气泡")
        toggle("bubble_show_avatar","显示头像");toggle("bubble_wide_layout_enabled","宽布局")
        for(mode in listOf("nine_patch" to "九切拉伸","tiled_nine_slice" to "平铺九宫格")) {
            clickText(mode.second);assertEquals(mode.first,panelDraft.operit.s("bubble_image_render_mode"))
        }
        clickText("方形");slider("方形圆角",9f)
        assertEquals("square",panelDraft.operit.s("avatar_shape"));assertEquals(9f,panelDraft.operit.f("avatar_corner_radius"),.05f)
        compose.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("Fixture title")
        assertEquals("Fixture title",panelDraft.operit.s("custom_chat_title"))
        clickText("圆形")
        operitDisplayOptions.forEach { (key,label) -> toggle(key,label) }
        evidence("all-display-switches")
        // Both identical-looking bubble sections: isolate by rendering the actual editor for each side in resource tests.
        assertEquals(.85f,panelDraft.userBubble.number("maxWidthRatio",0f..1f)!!,.001f)
    }
    @Test fun inputChoicesAndTransparentGlassTogglesAreExplicit() {
        panel(3)
        for((label,value) in listOf("原版布局" to "original","经典" to "classic","智能体" to "agent")) {
            clickText(label);assertEquals(value,panelDraft.operit.explicitString("input_style"))
            evidence("input-choice-$value")
        }
        clickText("浮动输入栏");assertEquals(false,panelDraft.operit.explicitBoolean("chat_input_floating"))
        clickText("浮动输入栏");assertEquals(true,panelDraft.operit.explicitBoolean("chat_input_floating"))
        toggle("chat_input_transparent","透明输入栏")
        clickText("透明输入栏")
        clickText("输入栏液态玻璃（Android 13+）")
        assertEquals("liquid",operitGlassMode(panelDraft.operit,"input"))
        clickText("输入栏水玻璃（Android 13+）")
        assertEquals("water",operitGlassMode(panelDraft.operit,"input"))
        assertFalse(panelDraft.operit.b("chat_input_liquid_glass"))
        evidence("input-exclusive-water-glass")
    }
    @Test fun interfaceEverySwitchAndConditionalControlRoundTrips() {
        panel(4,ThemeConfig().operitSet("status_bar_transparent",false).operitSet("toolbar_transparent",false))
        listOf("status_bar_hidden" to "隐藏状态栏","status_bar_transparent" to "状态栏透明",
            "use_custom_status_bar_color" to "自定义状态栏颜色","toolbar_transparent" to "工具栏透明",
            "use_custom_app_bar_color" to "自定义工具栏颜色","navigation_drawer_water_glass" to "侧栏水玻璃（Android 13+）",
            "navigation_drawer_button_liquid_glass" to "侧栏按钮液态玻璃（Android 13+）",
            "use_custom_navigation_drawer_background_color" to "自定义侧栏背景",
            "use_custom_navigation_drawer_accent_color" to "自定义侧栏强调色",
            "chat_header_transparent" to "聊天头部透明","force_app_bar_content_color_enabled" to "指定顶部文字 / 图标色").forEach { (key,label) -> toggle(key,label) }
        clickText("聊天头部透明");toggle("chat_header_overlay_mode","聊天内容覆盖到头部下方")
        clickText("指定顶部文字 / 图标色")
        clickText("浅色");assertEquals("light",panelDraft.operit.s("app_bar_content_color_mode"))
        clickText("深色");assertEquals("dark",panelDraft.operit.s("app_bar_content_color_mode"))
        evidence("interface-conditional-options")
    }
}
