package app.amorechat.android

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ComposerAppearanceTest : AppearanceHarness() {
    private fun bounds(tag:String):Rect = compose.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
    private fun geometry() = listOf("composer.surface","composer.draft","composer.actions").associateWith(::bounds)
    private fun sameGeometry(expected:Map<String,Rect>) {
        val actual=geometry()
        expected.forEach { (tag,a) ->
            val b=actual.getValue(tag)
            listOf(a.left to b.left,a.top to b.top,a.right to b.right,a.bottom to b.bottom).forEach { (x,y) ->
                assertTrue("$tag geometry moved: $a -> $b",abs(x-y)<=1f)
            }
        }
    }
    @Test fun colorOnlyApplyAndRepeatedDefaultResetKeepOriginalGeometry() {
        val stock=geometry()
        evidence("original")
        val colors=ThemeConfig().operitSet("use_custom_colors",true)
            .operitSet("custom_primary_color",0xFFAC245C.toInt()).operitSet("custom_secondary_color",0xFF157D6F.toInt())
        apply(colors)
        compose.runOnIdle {
            assertEquals(0xFFAC245C.toInt(),primary)
            assertEquals(OperitInputLayout.ORIGINAL,ThemeManager.config.operit.inputLayout)
            assertNull(ThemeManager.config.operit.explicitBoolean("chat_input_floating"))
        }
        sameGeometry(stock)
        evidence("color-only-same-geometry")
        repeat(3) { n ->
            apply(ThemeManager.config.operitReset())
            assertEquals(OperitInputLayout.ORIGINAL,ThemeManager.config.operit.inputLayout)
            sameGeometry(stock)
            apply(colors)
            sameGeometry(stock)
            evidence("reset-and-color-$n")
        }
    }
    @Test fun originalClassicAgentAreOnlySelectedExplicitly() {
        apply(ThemeConfig().operitSet("input_style","original"))
        val original=geometry()
        compose.onNodeWithTag("composer.agent.model").assertDoesNotExist()
        evidence("explicit-original")
        apply(ThemeConfig().operitSet("input_style","classic"))
        val classic=geometry()
        val attach=compose.onNodeWithContentDescription("添加附件").fetchSemanticsNode().boundsInRoot
        assertTrue("Classic attachment belongs beside draft",attach.center.y>=classic.getValue("composer.draft").top)
        assertTrue("Classic attachment is above actions",attach.center.y<classic.getValue("composer.actions").top)
        assertTrue("Classic reserves side controls",classic.getValue("composer.draft").width<original.getValue("composer.draft").width)
        evidence("explicit-classic")
        apply(ThemeConfig().operitSet("input_style","agent"))
        compose.onNodeWithTag("composer.agent.model").assertIsDisplayed()
        val agent=geometry()
        assertTrue("Agent model row increases height",agent.getValue("composer.surface").height>original.getValue("composer.surface").height)
        evidence("explicit-agent")
        apply(ThemeConfig())
        sameGeometry(original)
    }
    @Test fun floatingTransparentAndGlassRenderWithStableControls() {
        val floated=geometry()
        val docked=ThemeConfig().operitSet("chat_input_floating",false)
        apply(docked)
        assertTrue("Docked input reaches farther left",bounds("composer.draft").left<floated.getValue("composer.draft").left)
        evidence("docked")
        for(mode in listOf("opaque","transparent","liquid","water")) {
            var config=ThemeConfig().operitSet("chat_input_floating",true).operitSet("chat_input_transparent",mode!="opaque")
            if(mode=="liquid"||mode=="water")config=config.operitSet("chat_input_${mode}_glass",true)
            apply(config)
            compose.onNodeWithTag("composer.draft").assertIsDisplayed()
            compose.onNodeWithContentDescription("添加附件").performClick()
            compose.onNodeWithText("拍照").assertIsDisplayed()
            compose.onNodeWithContentDescription("收起附件选项").performClick()
            assertEquals(if(mode=="liquid"||mode=="water")mode else null,operitGlassMode(config.operit,"input"))
            evidence("input-$mode")
        }
    }
}
