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

    @Test fun visibleChatTextHidesAllHtmlFencesAndMultipleMiniApps() {
        val multiple = """
            开始
            ```html
            <!DOCTYPE html><html><head><title>甲</title></head><body>1</body></html>
            ```
            ```html
            <!DOCTYPE html><html><head><title>乙</title></head><body>2</body></html>
            ```
            ```json
            {"name":"乙"}
            ```
            结束
        """.trimIndent()
        val draft = MiniAppExtractor.extract(multiple)
        assertNotNull(draft)
        assertEquals("乙", draft!!.name)
        val visible = MiniAppExtractor.visibleChatText(multiple)
        assertTrue(visible.contains("开始"))
        assertTrue(visible.contains("结束"))
        assertTrue(!visible.contains("<!DOCTYPE html>"))
        assertTrue(!visible.contains("```"))
    }

    @Test fun injectBridgeScriptIntoHeadBeforePageScripts() {
        val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><script>window.PolarisRoom.whenReady()</script></head><body>hi</body></html>"
        val injected = MiniAppStore.injectBridgeScript(html, "window.PolarisRoom = {};")
        assertTrue(injected.indexOf("<!--amore-miniapp-bridge-injected-->") < injected.indexOf("<script>window.PolarisRoom.whenReady()"))
        assertEquals(injected, MiniAppStore.injectBridgeScript(injected, "window.PolarisRoom = {};"))
        val fragment = "<div>hello</div>"
        assertTrue(MiniAppStore.injectBridgeScript(fragment, "window.PolarisRoom = {};").startsWith("<!--amore-miniapp-bridge-injected-->"))
    }

    @Test fun injectBridgeScriptUnwrapsPreWrappedScriptAndIncludesErrorHandler() {
        val html = "<!DOCTYPE html><html><head></head><body>hi</body></html>"
        val bridge = MiniAppBridge.INJECT_SCRIPT
        val injected = MiniAppStore.injectBridgeScript(html, bridge)
        assertEquals(1, injected.split("<script>", ignoreCase = true).size - 1)
        assertTrue(!injected.contains("<script>\n<script>", ignoreCase = true))
        assertTrue(injected.contains("window.addEventListener('error'"))
        assertTrue(injected.contains("window.PolarisRoom = {"))
        assertEquals(injected, MiniAppStore.injectBridgeScript(injected, bridge))
    }

    @Test fun androidCompatibleHtmlAddsVhInsetAndViewportFallbacks() {
        val raw = """
            <html><head><style>
            body{height:100dvh;inset:0 0 0 0;}
            .phone{position:absolute;inset:0;max-height:100dvh;width:min(390px,100vw);}
            </style></head><body><div class="phone">hi</div></body></html>
        """.trimIndent()
        val out = MiniAppStore.androidCompatibleHtml(raw)
        assertTrue(out.startsWith("<!DOCTYPE html>"))
        assertTrue(out.contains("<meta charset=\"utf-8\">"))
        assertTrue(out.contains("name=\"viewport\""))
        assertTrue(out.contains("height: 100vh; height:100dvh;"))
        assertTrue(out.contains("top: 0; right: 0; bottom: 0; left: 0; inset:0 0 0 0;"))
        assertTrue(out.contains("max-height: 100vh; max-height:100dvh;"))
        assertTrue(out.contains("width:100%"))
        assertTrue(out.contains("height: 100vh;"))
        assertTrue(out.contains("DOMContentLoaded"))
    }

    @Test fun androidCompatibleHtmlNormalizesViewportMeta() {
        val out = MiniAppStore.androidCompatibleHtml(
            "<html><head><meta name='viewport' content='width=1290, initial-scale=1.0'>" +
                "<style>body{height:100dvh;}</style></head><body>ok</body></html>"
        )
        assertEquals(1, Regex("(?i)<meta\\b[^>]*name=['\"]viewport['\"]", RegexOption.IGNORE_CASE).findAll(out).count())
        assertTrue(out.contains("content=\"width=device-width, initial-scale=1, viewport-fit=cover\""))
        assertTrue(!out.contains("width=1290"))
        val sized = MiniAppStore.androidCompatibleHtml(
            "<html><head><meta name='viewport' content='width=1290, initial-scale=1.0'>" +
                "<style>body{height:100dvh;}</style></head><body>ok</body></html>",
            cssWidthPx = 412, cssHeightPx = 915,
        )
        assertTrue(sized.contains("content=\"width=412, height=915, initial-scale=1, minimum-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover\""))
        assertTrue(sized.contains("width:412px!important"))
        assertTrue(!sized.contains("width=1290"))
    }

    @Test fun androidCompatibleHtmlFallsBackFractionalDynamicViewportUnits() {
        val out = MiniAppStore.androidCompatibleHtml(
            "<html><head><style>.x{height:1dvh;</style></head><body>ok</body></html>"
        )
        assertTrue(out.contains("height: 1vh;"))
    }

    @Test fun androidCompatibleHtmlLeavesDataUrisAndCalcIntact() {
        val raw = """<html><head><style>
            .a{background:url("data:image/svg+xml;base64,AA==");inset:calc(1px + 2px);}
            .b{content:"x;y";width:100dvw;}
        </style></head><body>ok</body></html>"""
        val out = MiniAppStore.androidCompatibleHtml(raw)
        assertTrue(out.contains("data:image/svg+xml;base64,AA=="))
        assertTrue(out.contains("inset:calc(1px + 2px)"))
        assertTrue(out.contains("content:\"x;y\""))
    }

    @Test fun personaRequiresWeChatDarkUiAndRealModelChat() {        val persona = File(System.getProperty("user.dir"), "src/main/res/raw/persona.txt")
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
