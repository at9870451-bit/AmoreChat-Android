package app.amorechat.android

import android.content.Context
import android.os.Environment
import android.util.Base64
import java.io.File
import java.util.Locale

/**
 * Local storage for generated mini-apps. Each app lives in
 * filesDir/miniapps/<id>/ with index.html, manifest.json and state.json, so
 * reopening it keeps its saved state. Exported files land in the app's
 * external Downloads/Exports folder, reachable from the system file manager.
 */
internal class MiniAppStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "miniapps")
    private val exports = File(
        appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir,
        "Exports",
    )

    class Prepared(val directory: File, val htmlFile: File)

    /** Writes index.html and manifest.json only when their content changed, so
     * reopening an app never resets its saved state. Android WebView's file://
     * loader sniffs HTML via the extension: index.htm for <!DOCTYPE html>,
     * index.html for plain HTML fragments (some models omit the doctype).
     * The `window.PolarisRoom` bridge script is inlined into the HTML head so
     * generated pages can call it without depending on WebView version hooks. */
    fun prepare(draft: MiniAppDraft, id: String, bridgeScript: String, cssWidthPx: Int = 0, cssHeightPx: Int = 0): Prepared {
        val directory = directory(id)
        if (!directory.exists()) directory.mkdirs()
        val html = injectBridgeScript(androidCompatibleHtml(draft.html, cssWidthPx, cssHeightPx), bridgeScript)
        val fileName = if (draft.html.contains("<!doctype html", ignoreCase = true)) "index.htm" else "index.html"
        val htmlFile = File(directory, fileName)
        val htmlBytes = html.toByteArray(Charsets.UTF_8)
        if (!htmlFile.isFile || !htmlFile.readBytes().contentEquals(htmlBytes)) htmlFile.writeBytes(htmlBytes)
        val legacy = File(directory, if (fileName == "index.htm") "index.html" else "index.htm")
        if (legacy.isFile) legacy.delete()
        val manifestText = draft.manifestText
        if (manifestText != null) {
            val manifestFile = File(directory, "manifest.json")
            val manifestBytes = manifestText.toByteArray(Charsets.UTF_8)
            if (!manifestFile.isFile || !manifestFile.readBytes().contentEquals(manifestBytes)) {
                manifestFile.writeBytes(manifestBytes)
            }
        }
        return Prepared(directory, htmlFile)
    }

    fun loadState(id: String): String? = try {
        val file = File(directory(id), "state.json")
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (_: Exception) {
        null
    }

    fun saveState(id: String, stateText: String) {
        try {
            val dir = directory(id)
            if (!dir.exists()) dir.mkdirs()
            File(dir, "state.json").writeText(stateText, Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    /** Writes a file exported from a mini-app (`PolarisRoom.saveFile`). Returns the stored name. */
    fun saveExport(name: String, base64: String): String? {
        val data = try { Base64.decode(base64, Base64.DEFAULT) } catch (_: Exception) { return null }
        if (data.size > 64 * 1024 * 1024) return null
        try {
            if (!exports.exists()) exports.mkdirs()
            val clean = safeComponent(name).ifEmpty { "小手机文件" }
            val dot = clean.lastIndexOf('.')
            val base = if (dot > 0) clean.substring(0, dot) else clean
            val suffix = if (dot > 0) clean.substring(dot) else ""
            var candidate = clean
            var attempt = 2
            while (File(exports, candidate).exists()) {
                if (attempt > 999) return null
                candidate = "$base-$attempt$suffix"
                attempt++
            }
            File(exports, candidate).writeBytes(data)
            return candidate
        } catch (_: Exception) {
            return null
        }
    }

    fun exportsDirectory(): File = exports

    private fun directory(id: String): File = File(root, safeComponent(id))

    companion object {
        /** Inlines the `window.PolarisRoom` bridge before any page script so a
         * generated page can call `PolarisRoom.whenReady()` synchronously. Android
         * WebView's document-start injection is not available on every WebView
         * version and `onPageStarted` evaluateJavascript can race inline scripts. */
        fun injectBridgeScript(html: String, bridgeScript: String): String {
            val marker = "<!--amore-miniapp-bridge-injected-->"
            if (html.contains(marker, ignoreCase = true)) return html
            // Accept either raw JavaScript or an already <script>-wrapped snippet.
            var clean = bridgeScript.trim()
            if (clean.startsWith("<script", ignoreCase = true)) {
                val openEnd = clean.indexOf('>')
                if (openEnd >= 0) clean = clean.substring(openEnd + 1)
                val close = clean.lastIndexOf("</script>", ignoreCase = true)
                if (close >= 0) clean = clean.substring(0, close)
            }
            val tag = "$marker\n<script>\n${clean.trim()}\n</script>"
            val lower = html.lowercase(Locale.ROOT)
            // Inject right after <head ...> so the bridge exists before any inline page script.
            val headOpen = lower.indexOf("<head")
            if (headOpen >= 0) {
                val openEnd = html.indexOf('>', headOpen + 5)
                if (openEnd >= 0) return html.substring(0, openEnd + 1) + "\n" + tag + html.substring(openEnd + 1)
            }
            val headClose = lower.indexOf("</head")
            if (headClose >= 0) {
                val closeEnd = html.indexOf('>', headClose + 6)
                if (closeEnd >= 0) return html.substring(0, closeEnd) + "\n" + tag + "\n" + html.substring(closeEnd)
            }
            val htmlOpen = lower.indexOf("<html")
            if (htmlOpen >= 0) {
                val openEnd = html.indexOf('>', htmlOpen + 5)
                if (openEnd >= 0) return html.substring(0, openEnd + 1) + "\n" + tag + html.substring(openEnd + 1)
            }
            return tag + "\n" + html
        }

        /**
         * Normalizes assistant-generated HTML for Android's system WebView,
         * which on many devices is older than the CSS/JS features models emit.
         *
         * The most common cause of an apparently blank mini-app is that the
         * root layout relies on 100dvh / inset:0 / min() and the WebView drops
         * the entire declaration, collapsing the container to zero height while
         * the body background still paints. We add plain-CSS fallbacks for
         * every such declaration plus a load-time layout repair, without
         * changing the page's design on modern WebViews.
         */
        fun androidCompatibleHtml(raw: String, cssWidthPx: Int = 0, cssHeightPx: Int = 0): String {
            var html = raw.replace("\uFEFF", "")
            if (!html.lowercase(Locale.ROOT).startsWith("<!doctype html")) {
                html = "<!DOCTYPE html>\n" + html
            }
            val lower = html.lowercase(Locale.ROOT)
            if (!lower.contains("<meta charset=")) {
                html = insertInHead(html, "<meta charset=\"utf-8\">")
            }
            // Explicit CSS-pixel size from Android's display density. Some OEM
            // WebViews report raw physical pixels (1290x2796) as innerWidth,
            // pushing a 390px-designed page off-screen. Anchoring width/height
            // to dp makes CSS pixels match iOS WKWebView points.
            val viewportContent = if (cssWidthPx > 0 && cssHeightPx > 0) {
                "width=$cssWidthPx, height=$cssHeightPx, initial-scale=1, minimum-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover"
            } else {
                "width=device-width, initial-scale=1, viewport-fit=cover"
            }
            val viewportTag = "<meta name=\"viewport\" content=\"$viewportContent\">"
            val viewportMeta = Regex("(?is)<meta\\b[^>]*name\\s*=\\s*['\"]viewport['\"][^>]*>")
            html = if (viewportMeta.containsMatchIn(html)) {
                html.replace(viewportMeta, viewportTag)
            } else {
                insertInHead(html, viewportTag)
            }
            if (cssWidthPx > 0 && cssHeightPx > 0) {
                html = insertInHead(html, "<style>html,body{width:${cssWidthPx}px!important;height:${cssHeightPx}px!important;max-width:${cssWidthPx}px;overflow:hidden;}</style>")
            }
            html = html.replace(Regex("(?is)<style([^>]*)>(.*?)</style>")) { match ->
                "<style${match.groupValues[1]}>" + cssFallbacks(match.groupValues[2]) + "</style>"
            }
            // A last-resort repair if the page still collapsed: runs before the
            // bridge probe and never overrides a correctly laid-out page.
            val repair = """
<style>html,body{width:100%;height:100%;margin:0;min-height:100%;}</style>
<script>
(function(){
  function fix(){
    var b=document.body;if(!b)return;
    var r=b.firstElementChild;if(!r)return;
    if(r.getBoundingClientRect().height>=8)return;
    document.documentElement.style.height='100%';
    b.style.height='100%';
    b.style.width='100%';
    var nodes=b.querySelectorAll('*');
    for(var i=0;i<nodes.length;i++){
      var e=nodes[i],cs=window.getComputedStyle(e),st=e.style;
      if(cs.position==='absolute'||cs.position==='fixed'){
        if(cs.top==='auto'&&cs.bottom==='auto')st.top='0';
        if(cs.left==='auto'&&cs.right==='auto')st.left='0';
        if(e.offsetWidth===0&&cs.right==='auto')st.right='0';
        if(e.offsetHeight===0&&cs.bottom==='auto')st.bottom='0';
      }
    }
    if(r.getBoundingClientRect().height<8){r.style.height='100vh';r.style.minHeight='100vh';}
  }
  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',fix);
  else fix();
})();
</script>
""".trimIndent()
            val closeBody = html.lowercase(Locale.ROOT).lastIndexOf("</body")
            return if (closeBody >= 0) {
                html.substring(0, closeBody) + "\n" + repair + "\n" + html.substring(closeBody)
            } else {
                html + "\n" + repair
            }
        }

        /** Add vh / top-right-bottom-left fallbacks immediately before newer CSS declarations. */
        internal fun cssFallbacks(css: String): String {
            val out = StringBuilder(css.length + 256)
            val buf = StringBuilder()
            var quote = '\u0000'
            var inComment = false
            var parens = 0
            var i = 0
            while (i < css.length) {
                val c = css[i]
                if (inComment) {
                    buf.append(c)
                    if (c == '/' && i > 0 && css[i - 1] == '*') inComment = false
                    i++
                    continue
                }
                if (quote != '\u0000') {
                    buf.append(c)
                    if (c == '\\' && i + 1 < css.length) {
                        buf.append(css[i + 1])
                        i += 2
                        continue
                    }
                    if (c == quote) quote = '\u0000'
                    i++
                    continue
                }
                if (c == '/' && i + 1 < css.length && css[i + 1] == '*') {
                    buf.append("/*")
                    inComment = true
                    i += 2
                    continue
                }
                if (c == '"' || c == '\'') {
                    quote = c
                    buf.append(c)
                    i++
                    continue
                }
                if (c == '(') {
                    parens++
                    buf.append(c)
                    i++
                    continue
                }
                if (c == ')') {
                    if (parens > 0) parens--
                    buf.append(c)
                    i++
                    continue
                }
                if (parens == 0 && (c == ';' || c == '}' || c == '{')) {
                    val raw = buf.toString()
                    if (c != '{') out.append(declarationFallbacks(raw)) else out.append(raw)
                    out.append(c)
                    buf.setLength(0)
                    i++
                    continue
                }
                buf.append(c)
                i++
            }
            out.append(buf)
            return out.toString()
        }

        private fun declarationFallbacks(raw: String): String {
            val colon = raw.indexOf(':')
            if (colon <= 0) return raw
            val prop = raw.substring(0, colon).trim().lowercase(Locale.ROOT)
            if (!Regex("^(--)?[a-z][a-z0-9-]*$").matches(prop)) return raw
            var value = raw.substring(colon + 1).trim()
            val important = value.endsWith("!important", ignoreCase = true)
            if (important) value = value.substring(0, value.length - 10).trim()
            if (value.isEmpty()) return raw
            val suffix = if (important) " !important" else ""
            val extra = mutableListOf<String>()
            val dynamic = Regex("(?i)\\d+(?:\\.\\d+)?(?:dvh|svh|lvh)\\b")
            if (dynamic.containsMatchIn(value)) {
                val fallback = value.replace(
                    Regex("(?i)(\\d+(?:\\.\\d+)?)(?:dvh|svh|lvh)\\b"), "$1vh"
                )
                if (!fallback.equals(value, ignoreCase = true)) extra += "$prop: $fallback$suffix;"
            }
            // inset:0 → top/right/bottom/left. Only when the value is plain
            // lengths/keywords; calc() or var() is left untouched.
            if (prop == "inset") {
                val parts = value.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (parts.size in 1..4 && parts.none { it.contains('(') || it.contains(')') }) {
                    val top = parts[0]
                    val right = if (parts.size >= 2) parts[1] else top
                    val bottom = if (parts.size >= 3) parts[2] else top
                    val left = if (parts.size >= 4) parts[3] else right
                    extra += "top: $top$suffix; right: $right$suffix; bottom: $bottom$suffix; left: $left$suffix;"
                }
            }
            return if (extra.isEmpty()) raw else extra.joinToString(" ") + " " + raw
        }

        private fun insertInHead(html: String, tag: String): String {
            val lower = html.lowercase(Locale.ROOT)
            val headOpen = lower.indexOf("<head")
            if (headOpen >= 0) {
                val openEnd = html.indexOf('>', headOpen + 5)
                if (openEnd >= 0) return html.substring(0, openEnd + 1) + "\n" + tag + html.substring(openEnd + 1)
            }
            val htmlOpen = lower.indexOf("<html")
            if (htmlOpen >= 0) {
                val openEnd = html.indexOf('>', htmlOpen + 5)
                if (openEnd >= 0) return html.substring(0, openEnd + 1) + "\n<head>" + tag + "</head>" + html.substring(openEnd + 1)
            }
            return "<head>" + tag + "</head>\n" + html
        }

        fun safeComponent(raw: String): String {
            var value = raw.trim()
            for (bad in charArrayOf('/', '\\', ':', '\u0000')) value = value.replace(bad, '_')
            value = value.trimStart('.')
            return value.take(120)
        }
    }
}
