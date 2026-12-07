package app.amorechat.android

import android.app.Application
import android.os.Looper
import android.text.Spanned
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

/** Measures the real painted production wrapper, not a duplicate of its width formula. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w900dp-h1400dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class AssistantBubbleLayoutTest {
    private fun texts(view: View): List<TextView> = when(view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun paintedBubbleFitsShortGrowingWrappedAndMarkdownContent() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        var source by mutableStateOf("W")
        var column by mutableStateOf(320)
        var ratio by mutableStateOf(0.8)
        var padding by mutableStateOf(10)
        var size = IntSize.Zero
        try {
            activity.setContent {
                MaterialTheme {
                    Column(Modifier.width(column.dp)) {
                        val style = ThemeStyle(JSONObject().put("maxWidthRatio", ratio)
                            .put("paddingX", padding).put("paddingY", 4).put("bg", "#113355"))
                        AssistantMessageBubble(source, style, Modifier.onSizeChanged { size = it })
                    }
                }
            }
            val root = activity.window.decorView
            val looper = shadowOf(Looper.getMainLooper())
            fun settle(expected: () -> Boolean): IntSize {
                var stable = 0
                var last = IntSize.Zero
                repeat(200) {
                    looper.idleFor(20, TimeUnit.MILLISECONDS)
                    root.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, 900, 1400)
                    stable = if (size.width > 0 && expected() && size == last) stable + 1 else 0
                    last = size
                    // AndroidView.setText happens in composition before the following
                    // Compose measure pass; do not pair new text with the previous surface.
                    if (stable >= 3) return size
                    Thread.sleep(5)
                }
                throw AssertionError("No settled bubble for ${source.take(24)}: $size")
            }
            fun rendered(text: String) = texts(root).any { it.tag is Spanned && it.text.toString() == text }
            val one = settle { rendered("W") }
            assertTrue("short body must not fill 256px cap: $one", one.width in 21..100)
            padding = 18
            val padded = settle { rendered("W") && size.width >= one.width + 15 }
            assertEquals(16.0, (padded.width-one.width).toDouble(), 1.0)
            padding = 10
            var previous = one.width
            for(next in listOf("WW", "WWW", "WWWW")) {
                source = next
                val nextSize = settle { rendered(next) }
                assertTrue("append must grow painted surface", nextSize.width > previous)
                previous = nextSize.width
            }
            source = "WWWW\nW"
            val multiline = settle { rendered(source) }
            assertEquals(previous.toDouble(), multiline.width.toDouble(), 2.0)
            assertTrue(multiline.height > one.height)
            source = "width ".repeat(100).trimEnd()
            val phone = settle { rendered(source) }
            assertTrue("cap includes padding: $phone", phone.width in 201..257)
            column = 760; ratio = 0.9
            val wide = settle { rendered(source) && size.width > 600 }
            assertTrue(wide.width <= 685)
            assertTrue(wide.height < phone.height)
            column = 240; ratio = 0.65
            source = "| Header A | Header B | Header C | Header D |\n| --- | --- | --- | --- |\n| one | two | three | four |"
            val table = settle {
                texts(root).any { view ->
                    val rendered = view.tag as? Spanned
                    rendered != null && rendered.getSpans(0, rendered.length,
                        io.noties.markwon.ext.tables.TableSpan::class.java).isNotEmpty() && view.width > size.width
                } && size.width <= 157
            }
            assertTrue(table.width in 101..157)
            source = "**W**"
            val shortAgain = settle { rendered("W") }
            assertTrue("Markdown replacement must shrink: one=$one short=$shortAgain", shortAgain.width < one.width + 7)
            println("assistant bubble native dimensions: short=$one padded=$padded multi=$multiline phone=$phone wide=$wide table=$table shortMarkdown=$shortAgain")
        } finally { controller.pause().stop().destroy() }
    }
}
