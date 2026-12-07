package app.amorechat.android

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.robolectric.Robolectric
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Reads the actual production Text layout across an in-place theme reset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UserBubbleThemeResetTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun resetRefreshesExistingUserTextAndRestoresContrastingLightAndDarkDefaults() {
        ThemeManager.bind(RuntimeEnvironment.getApplication())
        val spring = requireNotNull(ThemeManager.bundled(-2))
        assertTrue(ThemeManager.applyLocal(spring))
        var appearance by mutableStateOf("light")
        var background = Color.Unspecified
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            AmoreTheme(Preferences(appearance = appearance)) {
                background = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
                UserMessageBubble("USER contrast")
            }
        }
        fun foreground(): Color {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("USER contrast").performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                assertTrue(it(results))
            }
            return results.single().layoutInput.style.color
        }
        try {
            for (mode in listOf("light", "dark")) {
                compose.runOnIdle {
                    appearance = mode
                    assertTrue(ThemeManager.applyLocal(spring))
                }
                assertEquals("spring foreground must really be applied before reset", Color(0xFFFFE08A), foreground())
                compose.runOnIdle { assertTrue(ThemeManager.resetLocal()) }
                val fg = foreground()
                val expected = if (mode == "light") Color(0xFF171717) else Color(0xFFF0F0F0)
                assertEquals("existing Text must refresh immediately after reset", expected, fg)
                assertEquals(if (mode == "light") Color(0xFFEDEDED) else Color(0xFF333333), background)
                val ratio = (maxOf(fg.luminance(), background.luminance()) + 0.05f) /
                    (minOf(fg.luminance(), background.luminance()) + 0.05f)
                assertTrue("default USER contrast=$ratio ($mode)", ratio >= 4.5f)
                assertTrue(ThemeManager.config.isDefault)
                assertEquals("{}", RuntimeEnvironment.getApplication()
                    .getSharedPreferences("standalone.theme", 0).getString("theme", null))
                println("default USER native Text: $mode foreground=$fg background=$background contrast=$ratio")
            }
        } finally {
            compose.runOnIdle { ThemeManager.resetLocal() }
            controller.pause().stop().destroy()
        }
    }
}
