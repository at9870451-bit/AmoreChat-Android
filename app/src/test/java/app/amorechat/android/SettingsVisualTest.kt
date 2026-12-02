package app.amorechat.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Host screenshot of the actual Settings components; never uses account/chat content. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w393dp-h852dp-xhdpi")
class SettingsVisualTest {
    @get:Rule val compose = createComposeRule()

    @Test fun captureSettingsHomeNightAndDay() {
        val dark = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            AmoreTheme(Preferences(appearance = if (dark.value) "dark" else "light")) {
                AppLanguage("zh-Hans") {
                    IosSettingsSheet(onClose = {}) { SettingsHome(AppState()) {} }
                }
            }
        }
        compose.waitForIdle()
        save("settings-light")
        dark.value = true
        compose.waitForIdle()
        save("settings-dark")
    }

    private fun save(name: String) {
        runCatching {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            val dir = File("build/screenshots").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
