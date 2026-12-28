package app.amorechat.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BubbleAppearanceTest : AppearanceHarness() {
    private fun choose(label:String,index:Int=0) {
        compose.onAllNodesWithText(label)[index].performScrollTo().performClick()
        compose.waitForIdle()
    }
    private fun changeSlider(label:String,value:Float) {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and hasAnySibling(hasText(label,substring=true)))
            .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        compose.waitForIdle()
    }
    private fun color(label:String,index:Int,argb:Int) {
        choose(label,index)
        compose.onNode(hasSetTextAction()).performTextReplacement("#%08X".format(argb))
        compose.onNodeWithText("确认").performClick();compose.waitForIdle()
    }
    @Test fun bothBubbleEditorsApplyEveryColorFontCornerGlassAndNineSliceParameter() {
        compose.runOnIdle { panelTab=2;panelDraft=ThemeConfig().operitSet("chat_style","bubble") }
        route(Screen.PANEL)
        for((index,side) in listOf("user","ai").withIndex()) {
            val style = { if(side=="user")panelDraft.userBubble else panelDraft.assistantBubble }
            val rounded=if(side=="user")"bubble_rounded_corners_enabled" else "bubble_ai_rounded_corners_enabled"
            choose("圆角",index);assertFalse(panelDraft.operit.b(rounded));assertEquals(0f,style().number("radius",0f..64f)!!,.001f)
            choose("圆角",index);assertTrue(panelDraft.operit.b(rounded))
            val bg=if(side=="user")0xFFBA2354.toInt() else 0xFF18BFA2.toInt()
            color("气泡颜色",index,bg);color("文字颜色",index,0xFF172334.toInt())
            assertEquals(bg,panelDraft.operit.i("bubble_${side}_bubble_color"))
            assertEquals(operitArgb(bg),style().text("bg"));assertEquals("#172334FF",style().text("fg"))
            choose("自定义字体",index)
            for((label,value) in listOf("系统默认" to "default","衬线" to "serif","无衬线" to "sans-serif","等宽" to "monospace","手写" to "cursive")) {
                choose(label);assertEquals(value,panelDraft.operit.s("bubble_${side}_system_font_name"))
                assertNotNull(operitTypeface(context,panelDraft.operit,side))
            }
            choose("本机文件");assertEquals("file",panelDraft.operit.s("bubble_${side}_font_type"))
            compose.onNodeWithText("选择 TTF / OTF / TTC").assertExists()
            choose("系统");choose("自定义字体",index)
            choose("液态玻璃（Android 13+）",index);assertEquals("liquid",operitGlassMode(panelDraft.operit,side))
            choose("水玻璃（Android 13+）",index);assertEquals("water",operitGlassMode(panelDraft.operit,side))
            assertFalse(panelDraft.operit.b("bubble_${side}_bubble_liquid_glass"))
            choose("水玻璃（Android 13+）",index)
            choose("图片气泡",index)
            for((label,suffix,value) in listOf(
                Triple("裁切左侧","crop_left",.1f),Triple("裁切顶部","crop_top",.1f),
                Triple("裁切右侧","crop_right",.1f),Triple("裁切底部","crop_bottom",.1f),
                Triple("X重复起点","repeat_start",.25f),Triple("X重复终点","repeat_end",.75f),
                Triple("Y重复起点","repeat_y_start",.2f),Triple("Y重复终点","repeat_y_end",.8f),Triple("图片缩放","scale",1.4f))) {
                changeSlider(label,value);assertEquals(value,panelDraft.operit.f("bubble_${side}_image_$suffix"),.02f)
            }
            changeSlider("内容左边距",9f);changeSlider("内容右边距",17f)
            assertEquals(9f,style().number("paddingX",0f..64f)!!,.02f)
            assertEquals(17f,style().number("paddingRight",0f..64f)!!,.02f)
            val spec=nineSliceSpec(panelDraft.operit,side)
            assertEquals(.1f,spec.left,.02f);assertEquals(.2f,spec.y0,.02f);assertEquals(1.4f,spec.scale,.02f)
            evidence("$side-all-bubble-controls")
            choose("图片气泡",index)
        }
    }
}
