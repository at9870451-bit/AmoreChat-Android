package app.amorechat.android

import android.content.Context
import android.os.Environment
import android.util.Base64
import java.io.File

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
    fun prepare(draft: MiniAppDraft, id: String, bridgeScript: String): Prepared {
        val directory = directory(id)
        if (!directory.exists()) directory.mkdirs()
        val html = injectBridgeScript(draft.html, bridgeScript)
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
            val lower = html.lowercase()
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

        fun safeComponent(raw: String): String {
            var value = raw.trim()
            for (bad in charArrayOf('/', '\\', ':', '\u0000')) value = value.replace(bad, '_')
            value = value.trimStart('.')
            return value.take(120)
        }
    }
}
