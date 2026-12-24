package app.amorechat.android

import org.json.JSONObject

/**
 * A mini-app ("小手机") delivered by the assistant inside one chat message:
 * an HTML document plus a JSON manifest. The chat keyword `小手机` in the
 * built-in persona tells the model to answer with exactly these two fences.
 */
data class MiniAppDraft(
    val name: String,
    val iconSymbol: String?,
    val html: String,
    /** The JSON block verbatim (trimmed). Null when the model only supplied HTML. */
    val manifestText: String?,
    /** The JSON object that seeds a brand-new app's state: `state` if present, otherwise the whole manifest. */
    val seedStateText: String?,
) {
    /** Stable FNV-1a fingerprint of the whole draft (HTML plus JSON manifest), used with the message id as the app's identity. */
    val fingerprint: String
        get() {
            var hash = 0xcbf29ce484222325uL
            for (byte in (html + "\u001F" + (manifestText ?: "")).toByteArray(Charsets.UTF_8)) {
                hash = hash xor byte.toUByte().toULong()
                hash *= 0x00000100000001b3uL
            }
            return hash.toString(16)
        }
}

data class MiniAppLaunch(val id: String, val draft: MiniAppDraft)

/**
 * Extracts a mini-app from Markdown the model produced: the last full HTML
 * fence plus the last JSON fence. Pure Kotlin, no Android types, so it can be
 * exercised by the JVM unit tests.
 */
object MiniAppExtractor {
    data class Fence(val language: String, val body: String)

    fun extract(content: String): MiniAppDraft? {
        val fences = fencedBlocks(content)
        if (fences.isEmpty()) return null
        val htmlFence = fences.lastOrNull { looksLikeHTML(it) } ?: fences.lastOrNull { isHTMLFence(it) } ?: return null
        val html = htmlFence.body.trim()
        if (html.isEmpty()) return null
        val jsonFence = fences.lastOrNull { isJSONFence(it) }
        val manifest = manifestInfo(jsonFence?.body)
        val name = manifest.name ?: htmlTitle(html) ?: "小手机"
        return MiniAppDraft(
            name = name,
            iconSymbol = manifest.iconSymbol,
            html = html,
            manifestText = jsonFence?.body?.trim(),
            seedStateText = manifest.seedStateText,
        )
    }

    /** Removes the generated HTML + JSON manifest fences from a mini-app reply
     * before rendering it in the main chat. The raw reply stays intact in
     * history, copy and sharing; only the app code is hidden behind the card. */
    fun visibleChatText(source: String): String {
        val fences = fencedBlocks(source)
        // A model sometimes emits several HTML blocks; hide every one of them
        // plus the final JSON manifest so only the single app card remains.
        val hidden = fences.indices.filterTo(hashSetOf()) { looksLikeHTML(fences[it]) || isHTMLFence(fences[it]) }
        val jsonIndex = fences.indexOfLast { isJSONFence(it) }
        if (jsonIndex >= 0) hidden += jsonIndex
        if (hidden.isEmpty()) return source
        val lines = source.split("\n")
        val drop = BooleanArray(lines.size)
        var index = 0
        var fenceIndex = 0
        while (index < lines.size) {
            val trimmed = lines[index].trim { it == ' ' || it == '\t' || it == '\r' }
            if (!trimmed.startsWith("```") && !trimmed.startsWith("~~~")) {
                index++
                continue
            }
            val fence = trimmed.takeWhile { it == trimmed[0] }
            var cursor = index + 1
            while (cursor < lines.size && !closesFence(lines[cursor], fence)) cursor++
            if (hidden.contains(fenceIndex)) {
                val end = minOf(cursor + 1, lines.size)
                for (i in index until end) drop[i] = true
            }
            fenceIndex++
            index = minOf(cursor + 1, lines.size)
        }
        return lines.filterIndexed { i, _ -> !drop[i] }.joinToString("\n").trim()
    }

    /** Fenced blocks (``` or ~~~): a closing fence is the same marker run with nothing but whitespace after it. */
    fun fencedBlocks(source: String): List<Fence> {
        val result = mutableListOf<Fence>()
        val lines = source.split("\n")
        var index = 0
        while (index < lines.size) {
            val trimmed = lines[index].trim { it == ' ' || it == '\t' || it == '\r' }
            if (!trimmed.startsWith("```") && !trimmed.startsWith("~~~")) {
                index++
                continue
            }
            val marker = trimmed[0]
            val fence = trimmed.takeWhile { it == marker }
            var language = trimmed.drop(fence.length).trim { it == ' ' || it == '\t' }
            val stop = language.indexOfFirst { it == ' ' || it == '\t' || it == '{' }
            if (stop >= 0) language = language.substring(0, stop)
            var cursor = index + 1
            val bodyStart = cursor
            while (cursor < lines.size && !closesFence(lines[cursor], fence)) cursor++
            val body = lines.subList(bodyStart, cursor).joinToString("\n")
            result += Fence(language.lowercase(), body)
            index = cursor + 1
        }
        return result
    }

    private fun closesFence(line: String, fence: String): Boolean {
        val trimmed = line.trim { it == ' ' || it == '\t' || it == '\r' }
        if (!trimmed.startsWith(fence)) return false
        return trimmed.all { it == fence[0] }
    }

    private fun isHTMLFence(fence: Fence): Boolean = fence.language in setOf("html", "htm", "xhtml")

    private fun looksLikeHTML(fence: Fence): Boolean {
        val head = fence.body.take(2048).lowercase()
        if (head.contains("<!doctype html") || head.contains("<html")) return true
        return isHTMLFence(fence) && fence.body.contains("<")
    }

    private fun isJSONFence(fence: Fence): Boolean {
        if (fence.language != "json" && fence.language.isNotEmpty()) return false
        val body = fence.body.trim()
        if (!body.startsWith("{")) return false
        return try { JSONObject(body); true } catch (_: Exception) { false }
    }

    private data class ManifestInfo(
        val name: String? = null,
        val iconSymbol: String? = null,
        val seedStateText: String? = null,
    )

    private fun manifestInfo(raw: String?): ManifestInfo {
        if (raw == null) return ManifestInfo()
        val obj = try { JSONObject(raw) } catch (_: Exception) { return ManifestInfo() }
        val nameValue = stringField(obj, "name") ?: stringField(obj, "title")
        val cleanName = nameValue?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
        val iconValue = stringField(obj, "icon") ?: stringField(obj, "iconSymbol")
        val cleanIcon = iconValue?.trim()?.takeIf { it.isNotEmpty() && it.all { ch -> ch.code < 128 && !ch.isWhitespace() } }?.take(60)
        val seedObject = obj.optJSONObject("state") ?: obj.optJSONObject("initialState") ?: obj
        return ManifestInfo(cleanName, cleanIcon, seedObject.toString())
    }

    private fun stringField(obj: JSONObject, key: String): String? =
        if (obj.has(key) && !obj.isNull(key)) obj.opt(key) as? String else null

    private fun htmlTitle(html: String): String? {
        val open = html.indexOf("<title", ignoreCase = true)
        if (open < 0) return null
        val openEnd = html.indexOf('>', (open + 6).coerceAtMost(html.length))
        if (openEnd < 0) return null
        val close = html.indexOf("</title", startIndex = (openEnd + 1).coerceAtMost(html.length), ignoreCase = true)
        if (close < 0) return null
        val title = html.substring(openEnd + 1, close).trim()
        return if (title.isEmpty()) null else title.take(40)
    }
}
