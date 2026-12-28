package app.amorechat.android

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import android.text.Spanned
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.robolectric.Shadows.shadowOf
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Synthetic local rendering only. Bounds come from production layout and painted
 * UserMessageBubble / Markwon AssistantMessageBubble, not a copied layout formula. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w900dp-h1400dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class MessageAvatarLayoutTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val hostRegistration = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val component = ComponentName(app, ComponentActivity::class.java)
            val manager = shadowOf(app.packageManager)
            val info = manager.addActivityIfNotPresent(component)
            info.exported = true; info.enabled = true
            manager.addOrUpdateActivity(info)
            manager.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            })
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(hostRegistration).around(compose)
    private val bubble = ThemeConfig().operitSet("chat_style", "bubble")
    private val state = AppState(loading = false)
    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun near(expected: Float, actual: Float) = assertEquals(expected.toDouble(), actual.toDouble(), 1.0)
    private fun inside(parent: Rect, child: Rect) {
        assertTrue("left overflow: parent=$parent child=$child", child.left >= parent.left - 1)
        assertTrue("right overflow: parent=$parent child=$child", child.right <= parent.right + 1)
    }
    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun awaitMarkdown(expected: String) {
        // Mutable Compose input is published before the async Markwon result. Pump
        // both main-thread composition/layout and the worker delivery, not only a
        // stale Android TextView from before the latest state mutation.
        compose.waitForIdle()
        compose.waitUntil(10_000) {
            var rendered = false
            compose.runOnIdle {
                rendered = texts(compose.activity.window.decorView).any { it.tag is Spanned && it.text.toString() == expected }
            }
            rendered
        }
        compose.waitForIdle()
    }
    private fun assertPair(side: String) {
        val row = bounds("$side.row")
        val body = bounds("$side.bubble")
        val avatar = bounds("message.$side.avatar")
        val name = bounds("message.$side.name")
        val dp = row.width / 320f
        near(36f * dp, avatar.width)
        near(36f * dp, avatar.height)
        near(body.top, avatar.top)
        assertTrue("name above body: name=$name body=$body", name.bottom <= body.top)
        inside(row, body); inside(row, avatar); inside(row, name)
        if (side == "user") {
            near(row.right, avatar.right)
            near(8f * dp, avatar.left - body.right)
            near(body.right, name.right)
        } else {
            near(row.left, avatar.left)
            near(8f * dp, body.left - avatar.right)
            near(body.left, name.left)
        }
    }

    @Test fun shortUserAndAiPutAvatarsNextToRealBubblesAndBelowNames() {
        var theme by mutableStateOf(bubble)
        compose.setContent {
            CompositionLocalProvider(LocalOperitConfig provides theme) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        OperitMessageBlock(true, state, true, Modifier.testTag("user.row")) {
                            UserMessageBubble("W", theme.userBubble, Modifier.testTag("user.bubble"))
                        }
                        OperitMessageBlock(false, state, true, Modifier.testTag("ai.row")) {
                            AssistantMessageBubble("W", theme.assistantBubble, Modifier.testTag("ai.bubble"))
                        }
                    }
                }
            }
        }
        awaitMarkdown("W")
        for (shape in listOf("circle", "square")) {
            compose.runOnIdle { theme = theme.operitSet("avatar_shape", shape) }
            assertPair("user"); assertPair("ai")
            assertTrue("short user must shrink", bounds("user.bubble").width < bounds("user.row").width / 2)
            assertTrue("short Markdown must shrink", bounds("ai.bubble").width < bounds("ai.row").width / 2)
        }
    }

    @Test fun avatarOffAndNoOperitRecoverOriginalWidthAndNameSwitches() {
        var theme by mutableStateOf(bubble)
        compose.setContent {
            CompositionLocalProvider(LocalOperitConfig provides theme) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        for (user in listOf(true, false)) {
                            val side = if (user) "user" else "ai"
                            OperitMessageBlock(user, state, true, Modifier.testTag("$side.row")) {
                                // Use the same style before/after disabling Operit to isolate its reserved width.
                                if (user) UserMessageBubble("line ".repeat(80).trimEnd(), bubble.userBubble, Modifier.testTag("$side.bubble"))
                                else AssistantMessageBubble("line ".repeat(80).trimEnd(), bubble.assistantBubble, Modifier.testTag("$side.bubble"))
                            }
                        }
                    }
                }
            }
        }
        awaitMarkdown("line ".repeat(80).trimEnd())
        val narrowUser = bounds("user.bubble").width
        val narrowAi = bounds("ai.bubble").width
        compose.runOnIdle {
            theme = theme.operitSet("bubble_show_avatar", false)
                .operitSet("custom_user_avatar_uri", "operitasset://00000000-0000-4000-8000-000000000001.png")
                .operitSet("custom_ai_avatar_uri", "operitasset://00000000-0000-4000-8000-000000000002.png")
                .operitSet("show_user_name", false).operitSet("show_role_name", false)
        }
        for (side in listOf("user", "ai")) {
            compose.onNodeWithTag("message.$side.avatar", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("message.$side.name", useUnmergedTree = true).assertDoesNotExist()
        }
        val fullUser = bounds("user.bubble").width
        val fullAi = bounds("ai.bubble").width
        assertTrue(fullUser > narrowUser + 25)
        assertTrue(fullAi > narrowAi + 25)
        compose.runOnIdle { theme = ThemeConfig() }
        for (side in listOf("user", "ai")) {
            compose.onNodeWithTag("message.$side.avatar", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("message.$side.name", useUnmergedTree = true).assertDoesNotExist()
            inside(bounds("$side.row"), bounds("$side.bubble"))
        }
        near(fullUser, bounds("user.bubble").width)
        near(fullAi, bounds("ai.bubble").width)
        near(bounds("user.row").right, bounds("user.bubble").right)
        near(bounds("ai.row").left, bounds("ai.bubble").left)
    }

    @Test fun cursorCustomAvatarIsSideSpecificAndTheOffSwitchWinsInRealLayout() {
        var theme by mutableStateOf(ThemeConfig().operitSet("chat_style", "cursor")
            .operitSet("show_user_name", false).operitSet("show_role_name", false))
        compose.setContent {
            CompositionLocalProvider(LocalOperitConfig provides theme) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        OperitMessageBlock(true, state, true, Modifier.testTag("user.row")) {
                            UserMessageBubble("W", theme.userBubble, Modifier.testTag("user.bubble"))
                        }
                        OperitMessageBlock(false, state, true, Modifier.testTag("ai.row")) {
                            AssistantMessageBubble("W", theme.assistantBubble, Modifier.testTag("ai.bubble"))
                        }
                    }
                }
            }
        }
        awaitMarkdown("W")
        for (side in listOf("user", "ai")) compose.onNodeWithTag("message.$side.avatar", useUnmergedTree = true).assertDoesNotExist()
        val originalRight = bounds("user.bubble").right
        val originalLeft = bounds("ai.bubble").left
        compose.runOnIdle { theme = theme.operitSet("custom_user_avatar_uri", "operitasset://00000000-0000-4000-8000-000000000001.png") }
        val userAvatar = bounds("message.user.avatar")
        near(bounds("user.bubble").top, userAvatar.top)
        near(8f, userAvatar.left - bounds("user.bubble").right)
        compose.onNodeWithTag("message.ai.avatar", useUnmergedTree = true).assertDoesNotExist()
        near(originalLeft, bounds("ai.bubble").left)
        compose.runOnIdle { theme = theme.operitSet("custom_ai_avatar_uri", "operitasset://00000000-0000-4000-8000-000000000002.png") }
        val aiAvatar = bounds("message.ai.avatar")
        near(bounds("ai.bubble").top, aiAvatar.top)
        near(8f, bounds("ai.bubble").left - aiAvatar.right)
        compose.runOnIdle { theme = theme.operitSet("bubble_show_avatar", false) }
        for (side in listOf("user", "ai")) compose.onNodeWithTag("message.$side.avatar", useUnmergedTree = true).assertDoesNotExist()
        near(originalRight, bounds("user.bubble").right)
        near(originalLeft, bounds("ai.bubble").left)
    }

    @Test fun growingMultilineMarkdownAndContinuationSlicesKeepTheirWholeContentColumn() {
        var source by mutableStateOf("W")
        var first by mutableStateOf(true)
        val noNames = bubble.operitSet("show_user_name", false).operitSet("show_role_name", false)
        compose.setContent {
            CompositionLocalProvider(LocalOperitConfig provides noNames) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        OperitMessageBlock(true, state, first, Modifier.testTag("user.row")) {
                            UserMessageBubble(source, noNames.userBubble, Modifier.testTag("user.bubble"))
                        }
                        OperitMessageBlock(false, state, first, Modifier.testTag("ai.row")) {
                            AssistantMessageBubble(source, noNames.assistantBubble, Modifier.testTag("ai.bubble"))
                        }
                    }
                }
            }
        }
        awaitMarkdown("W")
        val singleHeight = bounds("user.bubble").height
        var previousUser = bounds("user.bubble").width
        var previousAi = bounds("ai.bubble").width
        for (next in listOf("WW", "WWWW", "WWWW\nW")) {
            compose.runOnIdle { source = next }
            awaitMarkdown(next)
            assertTrue(bounds("user.bubble").width >= previousUser - 1)
            assertTrue(bounds("ai.bubble").width >= previousAi - 1)
            previousUser = bounds("user.bubble").width
            previousAi = bounds("ai.bubble").width
        }
        assertTrue(bounds("user.bubble").height > singleHeight)
        compose.runOnIdle { source = "wrapped body ".repeat(30).trimEnd() }
        awaitMarkdown(source)
        val firstUser = bounds("user.bubble")
        val firstAi = bounds("ai.bubble")
        for (side in listOf("user", "ai")) {
            val row = bounds("$side.row")
            val body = bounds("$side.bubble")
            val avatar = bounds("message.$side.avatar")
            inside(row, body)
            assertTrue("body must not collapse into avatar's 44dp slot: $body", body.width > row.width * .6f)
            assertTrue("cap must include avatar slot and padding", body.width < row.width - avatar.width)
            near(body.top, avatar.top)
        }
        // Simulate the same long message's middle/tail entering the 40-row window.
        compose.runOnIdle { first = false }
        for (side in listOf("user", "ai")) compose.onNodeWithTag("message.$side.avatar", useUnmergedTree = true).assertDoesNotExist()
        near(firstUser.left, bounds("user.bubble").left)
        near(firstUser.right, bounds("user.bubble").right)
        near(firstAi.left, bounds("ai.bubble").left)
        near(firstAi.right, bounds("ai.bubble").right)
        compose.runOnIdle { source = "**W**" }
        awaitMarkdown("W")
        assertTrue("Markdown replacement shrinks inside the same column", bounds("ai.bubble").width < previousAi + 7)
        near(firstAi.left, bounds("ai.bubble").left)
        compose.runOnIdle {
            source = "| Header A | Header B | Header C | Header D |\n| --- | --- | --- | --- |\n| one | two | three | four |"
        }
        compose.waitForIdle()
        compose.waitUntil(10_000) {
            var tableReady = false
            compose.runOnIdle {
                tableReady = texts(compose.activity.window.decorView).any { view ->
                    val styled = view.tag as? Spanned
                    styled != null && styled.getSpans(0, styled.length, io.noties.markwon.ext.tables.TableSpan::class.java).isNotEmpty()
                }
            }
            tableReady
        }
        inside(bounds("ai.row"), bounds("ai.bubble"))
        near(firstAi.left, bounds("ai.bubble").left)
        assertTrue(bounds("ai.bubble").width <= firstAi.width + 1)
    }
}
