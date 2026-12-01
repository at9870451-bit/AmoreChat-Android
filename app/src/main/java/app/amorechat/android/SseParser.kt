package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import org.json.JSONArray
import org.json.JSONObject

internal fun localFailure(kind: String): AppFailure = AppFailure(kind, when (kind) {
    "unauthorized" -> "登录状态已失效，请重新登录。"
    "disabled" -> "账号已被停用，请联系管理员。"
    "credentials" -> "账号或密码错误。"
    "permission" -> "请求未获授权，请检查权限或稍后重试。"
    "gateway" -> "服务网关暂不可用，请手动验证或稍后重试。"
    "provider" -> "模型服务请求失败，请检查配置或稍后重试。"
    "quota" -> "账号额度不足，请补充后重试。"
    "rate_limit" -> "请求过于频繁，请稍后重试。"
    "timeout" -> "请求超时，请稍后重试。"
    "validation" -> "请求配置或输入无效，请检查后重试。"
    "attachment" -> "附件无效、过大或不在本机，请重新添加。"
    "empty" -> "模型未返回正文或思考内容。"
    "incomplete" -> "模型响应未完整结束，请重试。"
    "refusal" -> "模型拒绝了此请求。"
    "too_large" -> "响应超出安全大小限制。"
    "protocol" -> "服务返回了无效响应，请稍后重试。"
    else -> "网络连接失败，请稍后重试。"
})

internal fun strictUtf8(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: Exception) { throw localFailure("protocol") }

// org.json on Android is permissive. Validate JSON grammar before decoding, including full consumption.
internal fun jsonObject(text: String): JSONObject {
    class Grammar {
        var i = 0
        fun ws() { while (i < text.length && text[i] in " \r\n\t") i++ }
        fun take(c: Char): Boolean { ws(); return if (i < text.length && text[i] == c) { i++; true } else false }
        fun bad(): Nothing = throw localFailure("protocol")
        fun string() {
            if (i >= text.length || text[i++] != '"') bad()
            while (i < text.length) {
                val c = text[i++]
                if (c == '"') return
                if (c < ' ') bad()
                if (c == '\\') {
                    if (i >= text.length) bad()
                    when (text[i++]) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                        'u' -> repeat(4) { if (i >= text.length || text[i++].digitToIntOrNull(16) == null) bad() }
                        else -> bad()
                    }
                }
            }
            bad()
        }
        fun value(depth: Int = 0) {
            if (depth > 64) bad()
            ws(); if (i >= text.length) bad()
            when (text[i]) {
                '{' -> { i++; if (!take('}')) { do { ws(); string(); if (!take(':')) bad(); value(depth + 1) } while (take(',')); if (!take('}')) bad() } }
                '[' -> { i++; if (!take(']')) { do { value(depth + 1) } while (take(',')); if (!take(']')) bad() } }
                '"' -> string()
                't', 'f', 'n' -> { val s = when (text[i]) { 't' -> "true"; 'f' -> "false"; else -> "null" }; if (!text.startsWith(s, i)) bad(); i += s.length }
                else -> {
                    val start = i
                    if (text[i] == '-') i++
                    if (i >= text.length) bad()
                    if (text[i] == '0') i++ else { if (text[i] !in '1'..'9') bad(); while (i < text.length && text[i] in '0'..'9') i++ }
                    if (i < text.length && text[i] == '.') { i++; val s = i; while (i < text.length && text[i] in '0'..'9') i++; if (i == s) bad() }
                    if (i < text.length && text[i] in "eE") { i++; if (i < text.length && text[i] in "+-") i++; val s = i; while (i < text.length && text[i] in '0'..'9') i++; if (i == s) bad() }
                    if (i == start) bad()
                }
            }
        }
    }
    try {
        val g = Grammar(); g.ws()
        if (g.i >= text.length || text[g.i] != '{') throw localFailure("protocol")
        g.value(); g.ws(); if (g.i != text.length) throw localFailure("protocol")
        return JSONObject(text)
    } catch (e: AppFailure) { throw e } catch (_: Exception) { throw localFailure("protocol") }
}

internal data class SseFrame(val data: String, val event: String)

/** Byte-oriented framing avoids replacement characters when UTF-8 code points cross network packets. */
internal class SseParser(private val emit: suspend (SseFrame) -> Unit) {
    private val line = ByteArrayOutputStream()
    private val data = StringBuilder()
    private var event = "message"
    private var hasData = false
    private var first = true
    private var cr = false
    private var ended = false
    private var total = 0L
    private var frames = 0

    suspend fun feed(bytes: ByteArray, count: Int = bytes.size) {
        if (ended || count !in 0..bytes.size) throw localFailure("protocol")
        total += count
        if (total > MAX_TOTAL) throw localFailure("too_large")
        for (i in 0 until count) {
            val b = bytes[i].toInt() and 255
            if (b == 10 && cr) { cr = false; continue }
            cr = false
            if (b == 13 || b == 10) { readLine(); cr = b == 13 }
            else { if (line.size() >= MAX_LINE) throw localFailure("too_large"); line.write(b) }
        }
    }
    private suspend fun readLine() {
        var s = strictUtf8(line.toByteArray()); line.reset()
        if (first) { s = s.removePrefix("\uFEFF"); first = false }
        if (s.isEmpty()) {
            if (hasData) {
                if (++frames > 50_000) throw localFailure("too_large")
                emit(SseFrame(data.toString(), event))
            }
            data.setLength(0); hasData = false; event = "message"; return
        }
        if (s.trimStart().startsWith('<')) throw localFailure("gateway")
        if (s.startsWith(':')) return
        val at = s.indexOf(':')
        val field = if (at < 0) s else s.substring(0, at)
        val value = if (at < 0) "" else s.substring(at + 1).removePrefix(" ")
        when (field) {
            "data" -> {
                if (data.length + value.length + 1 > MAX_EVENT) throw localFailure("too_large")
                if (hasData) data.append('\n')
                data.append(value); hasData = true
            }
            "event" -> { if (value.length > 128) throw localFailure("protocol"); event = value }
        }
    }
    suspend fun finish() {
        if (ended) throw localFailure("protocol")
        ended = true
        if (line.size() > 0) readLine()
        // Never accept an unterminated data frame at EOF as a successful terminal.
        if (hasData) throw localFailure("incomplete")
    }
    companion object {
        const val MAX_LINE = 256 * 1024
        const val MAX_EVENT = 512 * 1024
        const val MAX_TOTAL = 16L * 1024 * 1024
    }
}

internal fun errorCode(root: JSONObject?): String? =
    (root?.opt("code") as? String) ?: (root?.optJSONObject("error")?.opt("code") as? String)

internal fun responseFailure(status: Int, type: String?, body: String?, server: Boolean): AppFailure {
    if (!server) return localFailure("provider")
    val text = body.orEmpty().trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    if (type.orEmpty().contains("html", true) || text.startsWith('<')) return localFailure("gateway")
    val isJson = type.orEmpty().substringBefore(';').trim().let { it == "application/json" || it.endsWith("+json") }
    val root = if (isJson) try { jsonObject(text) } catch (_: AppFailure) { null } else null
    val code = errorCode(root)
    return localFailure(when {
        status == 401 && code == "UNAUTHORIZED" -> "unauthorized"
        status == 403 && code == "ACCOUNT_DISABLED" -> "disabled"
        status == 401 || status == 403 -> "permission"
        code == "QUOTA_EXCEEDED" -> "quota"
        status == 429 || code == "RATE_LIMITED" || code == "UPSTREAM_BUSY" -> "rate_limit"
        status == 408 || status == 504 || code == "UPSTREAM_TIMEOUT" -> "timeout"
        status in 500..599 -> "gateway"
        else -> "protocol"
    })
}

internal class CompletionParser(private val server: Boolean, private val emit: suspend (ChatEvent) -> Unit) {
    private var terminal: String? = null
    private var visible = false
    private var done = false
    private var completed = false
    val terminalReceived: Boolean get() = terminal != null
    private var balance: Long? = null
    private val sources = LinkedHashMap<String, WebSource>()

    suspend fun frame(frame: SseFrame) {
        if (done) throw localFailure("protocol")
        if (frame.data == "[DONE]") {
            if (terminal == null) throw localFailure("incomplete")
            done = true; return
        }
        if (frame.data.isBlank()) return
        val root = jsonObject(frame.data)
        if (frame.event.equals("error", true) || (root.has("error") && !root.isNull("error"))) {
            throw responseFailure(200, "application/json", frame.data, server)
        }
        payload(root)
    }
    suspend fun json(root: JSONObject) {
        if (root.has("error") && !root.isNull("error")) throw responseFailure(200, "application/json", root.toString(), server)
        payload(root)
    }
    private suspend fun payload(root: JSONObject) {
        collect(root)
        for (key in listOf("balance", "amore_balance", "balanceAfter")) {
            val n = root.opt(key) as? Number
            if (server && n != null && n.toLong() >= 0) balance = n.toLong()
        }
        val choices = root.optJSONArray("choices") ?: throw localFailure("protocol")
        if (choices.length() > 8) throw localFailure("protocol")
        var selected = false
        for (i in 0 until choices.length()) {
            val choice = choices.optJSONObject(i) ?: throw localFailure("protocol")
            if (choice.optInt("index", i) != 0) continue
            if (selected) throw localFailure("protocol")
            selected = true
            val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: JSONObject()
            val refusal = delta.opt("refusal")
            if (refusal is String && refusal.isNotBlank()) throw localFailure("refusal")
            val content = content(delta.opt("content"))
            val reasoning = content(delta.opt("reasoning_content")).ifEmpty { content(delta.opt("reasoning")) }
            if (terminal != null && (content.isNotEmpty() || reasoning.isNotEmpty() || !choice.isNull("finish_reason"))) throw localFailure("protocol")
            if (content.isNotEmpty()) { if (content.isNotBlank()) visible = true; emit(ChatEvent.Text(content)) }
            if (reasoning.isNotEmpty()) { if (reasoning.isNotBlank()) visible = true; emit(ChatEvent.Reasoning(reasoning)) }
            collect(delta); collect(choice)
            if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
                val reason = choice.opt("finish_reason") as? String ?: throw localFailure("protocol")
                if (reason !in setOf("stop", "length", "content_filter", "tool_calls")) throw localFailure("protocol")
                terminal = reason
            }
        }
    }
    private fun content(value: Any?): String = when (value) {
        null, JSONObject.NULL -> ""
        is String -> value
        is JSONArray -> {
            if (value.length() > 256) throw localFailure("too_large")
            buildString {
                for (i in 0 until value.length()) {
                    val part = value.optJSONObject(i) ?: throw localFailure("protocol")
                    if (part.optString("type") == "refusal") throw localFailure("refusal")
                    if (part.optString("type") in setOf("text", "output_text")) {
                        val text = part.opt("text") as? String ?: throw localFailure("protocol")
                        append(text)
                    }
                }
            }
        }
        else -> throw localFailure("protocol")
    }
    private suspend fun collect(root: JSONObject) {
        val before = sources.toMap()
        for (key in listOf("citations", "sources", "annotations")) {
            val array = root.optJSONArray(key) ?: continue
            if (array.length() > 256) throw localFailure("too_large")
            for (i in 0 until array.length()) {
                val item = array.opt(i)
                val objectValue = (item as? JSONObject)?.let { it.optJSONObject("url_citation") ?: it }
                val url = if (item is String) item else objectValue?.opt("url") as? String ?: continue
                val safe = safeSourceUrl(url) ?: continue
                val title = (objectValue?.opt("title") as? String).orEmpty().take(500).ifBlank { URI(safe).host }
                if (safe !in sources && sources.size >= 64) continue
                sources[safe] = WebSource(title, safe)
            }
        }
        if (before != sources) emit(ChatEvent.Sources(sources.values.toList()))
    }
    suspend fun finish() {
        if (completed) throw localFailure("protocol")
        val reason = terminal ?: throw localFailure("incomplete")
        if (reason == "stop" && !visible) throw localFailure("empty")
        completed = true
        emit(ChatEvent.Completed(reason, balance))
    }
}

internal fun safeSourceUrl(raw: String): String? = try {
    val uri = URI(raw)
    if (raw.length > 2048 || uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.rawUserInfo != null ||
        raw.any { it.isWhitespace() || it.isISOControl() } || '\\' in raw) null else uri.toASCIIString()
} catch (_: Exception) { null }
