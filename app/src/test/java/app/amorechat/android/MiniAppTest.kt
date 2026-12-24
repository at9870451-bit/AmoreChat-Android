package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MiniAppTest {
    private val sample = """
        这台小手机给你。
        ```html
        <!DOCTYPE html>
        <html><head><title>日程 · 小手机</title></head>
        <body><script>window.PolarisRoom.whenReady()</script></body></html>
        ```
        ```json
        {"name":"日程小手机","icon":"calendar","state":{"items":[]}}
        ```
    """.trimIndent()

    @Test fun extractsHtmlAndManifestWithSeedState() {
        val draft = MiniAppExtractor.extract(sample)
        assertNotNull(draft)
        draft!!
        assertEquals("日程小手机", draft.name)
        assertEquals("calendar", draft.iconSymbol)
        assertTrue(draft.html.startsWith("<!DOCTYPE html>"))
        assertNotNull(draft.manifestText)
        val state = JSONObject(draft.seedStateText!!)
        assertEquals(0, state.getJSONArray("items").length())
    }

    @Test fun htmlOnlyMessageFallsBackToTitleAndWholeManifest() {
        val content = "```html\n<html><head><title>番茄钟</title></head><body>ok</body></html>\n```"
        val draft = MiniAppExtractor.extract(content)
        assertNotNull(draft)
        draft!!
        assertEquals("番茄钟", draft.name)
        assertNull(draft.iconSymbol)
        assertNull(draft.manifestText)
        assertNull(draft.seedStateText)
    }

    @Test fun ordinaryRepliesAreNotMiniApps() {
        assertNull(MiniAppExtractor.extract("这是普通回复，没有代码块。"))
        assertNull(MiniAppExtractor.extract("```json\n{\"name\":\"只有清单\"}\n```"))
        assertNull(MiniAppExtractor.extract("```kotlin\nprintln(1)\n```"))
    }

    @Test fun fingerprintTracksHtmlContent() {
        val first = MiniAppExtractor.extract(sample)!!
        val second = MiniAppExtractor.extract(sample)!!
        assertEquals(first.fingerprint, second.fingerprint)
        val changed = MiniAppExtractor.extract(sample.replace("whenReady()", "save()"))!!
        assertTrue(first.fingerprint != changed.fingerprint)
        val manifestChanged = MiniAppExtractor.extract(sample.replace("\"items\":[]", "\"items\":[1]"))!!
        assertTrue(first.fingerprint != manifestChanged.fingerprint)
    }

    @Test fun visibleChatTextHidesGeneratedCodeFences() {
        assertNotNull(MiniAppExtractor.extract(sample))
        val visible = MiniAppExtractor.visibleChatText(sample)
        assertTrue(visible.contains("这台小手机给你。"))
        assertTrue(!visible.contains("<!DOCTYPE html>"))
        assertTrue(!visible.contains("\"items\""))
        assertTrue(!visible.contains("```"))
        val plain = "```kotlin\nprintln(1)\n```"
        assertEquals(plain, MiniAppExtractor.visibleChatText(plain))
        assertEquals("普通回复", MiniAppExtractor.visibleChatText("普通回复"))
    }

    @Test fun personaRequiresWeChatDarkUiAndRealModelChat() {
        val persona = File(System.getProperty("user.dir"), "src/main/res/raw/persona.txt")
        assertTrue("missing ${persona.absolutePath}", persona.isFile)
        val text = persona.readText(Charsets.UTF_8)
        assertTrue(text.contains("小手机"))
        assertTrue(text.contains("window.PolarisRoom"))
        assertTrue(text.contains("微信"))
        assertTrue(text.contains("严禁写死回复"))
    }

    @Test fun sanitizedWebSourcesMatchIosRules() {
        val sources = listOf(
            WebSource("Example", "https://example.com/a"),
            WebSource("Example", "https://example.com/a"),
            WebSource("", "http://news.cn/item"),
            WebSource("Bad", "javascript:alert(1)"),
            WebSource("Bad", "https://user:pw@example.com/")
        )
        val safe = sanitizedWebSources(sources)
        assertEquals(2, safe.size)
        assertEquals("Example", safe[0].title)
        assertEquals("example.com", safe[0].host)
        assertEquals("news.cn", safe[1].host)
        assertEquals(null, safe[1].title)
    }
}
