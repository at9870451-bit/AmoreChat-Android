package app.amorechat.android

import android.app.Application
import android.os.Looper
import android.text.Spanned
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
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

    @Test fun emptyEdgeLinesDoNotAddBubbleHeightIncludingFallbackAndStreamingReplacement() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        var source by mutableStateOf("W")
        var themed by mutableStateOf(true)
        var parentSize = IntSize.Zero
        var size = IntSize.Zero
        try {
            activity.setContent {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        Box(Modifier.onSizeChanged { parentSize = it }) {
                            val style = if (themed) ThemeStyle(JSONObject().put("bg", "#7F1425")
                                .put("fg", "#FFE08A").put("paddingX", 13).put("paddingY", 9)) else ThemeStyle()
                            AssistantMessageBubble(source, style, Modifier.onSizeChanged { size = it })
                        }
                    }
                }
            }
            val root = activity.window.decorView
            val looper = shadowOf(Looper.getMainLooper())
            fun settle(expected: String?): IntSize {
                var stable = 0
                var last = IntSize.Zero
                repeat(200) {
                    looper.idleFor(20, TimeUnit.MILLISECONDS)
                    root.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, 900, 1400)
                    val native = texts(root)
                    // The literal fallback must be safe too; do not wait for Spanned.
                    assertTrue("edge lines leaked to native TextView", native.all {
                        val text = it.text.toString()
                        text.isEmpty() || (!text.startsWith("\n") && !text.startsWith("\r") &&
                            !text.endsWith("\n") && !text.endsWith("\r"))
                    })
                    val ready = if (expected == null) native.isEmpty() && parentSize.height == 0
                        else native.any { it.tag is Spanned && it.text.toString() == expected } && size.height > 0
                    stable = if (ready && parentSize == last) stable + 1 else 0
                    last = parentSize
                    if (stable >= 3) return parentSize
                    Thread.sleep(5)
                }
                throw AssertionError("No edge-line layout for ${source.take(24)}: $parentSize/$size")
            }
            for (theme in listOf(true, false)) {
                themed = theme; source = "W"
                val plain = settle("W")
                for (padded in listOf("\n\nW\n\n", " \t\r\n\r\nW\r\n \t", "\r\rW\r")) {
                    source = padded
                    assertEquals("empty edge lines may not enlarge the painted surface", plain, settle("W"))
                }
                source = "\n \t\n\r\n"
                assertEquals(0, settle(null).height)
                source = "\n\nWW\n\n"
                val reply = settle("WW")
                assertTrue("reply arriving after blank chunks still grows naturally", reply.width > plain.width)
                println("edge-line native geometry: themed=$theme plain=$plain replacement=$reply")
            }
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun displayOffsetsPreserveCodeIndentationInteriorSpacingSurrogatesAndRawMessage() {
        val body = "  first  \r\n\r\n```kotlin\r\n\r\n    val x = 1  \r\n\r\n```\r\n  last  "
        val raw = "\r\n \t\r\n" + body + "\r\n\t\r\n"
        val message = ChatMessage(role = "assistant", content = raw)
        assertEquals(body, raw.substring(bubbleContentRange(raw)))
        assertEquals(raw, message.content)
        assertTrue(bubbleTextSlices(" \t\r\n\n").isEmpty())
        val longBody = "x".repeat(TEXT_SLICE_CHARS - 1) + "😀\n\n    code  \n" + "y".repeat(TEXT_SLICE_CHARS)
        val longRaw = "\n".repeat(TEXT_SLICE_CHARS + 5) + longBody + "\n\t\n"
        val slices = bubbleTextSlices(longRaw)
        assertEquals(TEXT_SLICE_CHARS + 5, slices.first().first)
        assertEquals(longBody, slices.joinToString("") { longRaw.substring(it) })
        assertTrue(slices.all { it.last - it.first + 1 <= TEXT_SLICE_CHARS })
        assertTrue(slices.all { !longRaw[it.first].isLowSurrogate() && !longRaw[it.last].isHighSurrogate() })
        assertEquals(longBody, longRaw.substring(bubbleContentRange(longRaw)))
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
