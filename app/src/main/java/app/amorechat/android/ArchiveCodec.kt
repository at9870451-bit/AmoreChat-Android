package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Pure codec: no files, credentials, network or Android runtime calls. */
object ArchiveCodec {
    const val FORMAT = "amorechat-android-v1"
    const val MAX_BYTES = 64 * 1024 * 1024
    const val INTERRUPTED = "回复中断，已保留部分内容"

    /** Portable exports intentionally omit every local path (including the avatar). */
    fun encode(archive: Archive, portable: Boolean = false): ByteArray = Wire.safe("archive_invalid") {
        val root = JSONObject().put("format", FORMAT)
            .put("sessions", Wire.array(archive.sessions.map { session(it, portable) }))
            .put("models", Wire.array(archive.models.map { model(it) }))
            .put("selectedSessionId", archive.selectedSessionId)
        val p = archive.preferences
        root.put("preferences", JSONObject().put("appearance", p.appearance).put("fontScale", p.fontScale)
            .put("foldReasoning", p.foldReasoning).put("thinking", p.thinking).put("search", p.search)
            .put("selectedModelId", p.selectedModelId).put("avatarPath", if (portable) "" else p.avatarPath))
        if (portable) root.put("notice", "仅含文字与附件缺失标记，不含原图、附件原件、头像、账号缓存或凭据。")
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) Wire.fail("archive_too_large")
        // Validate our own output, including duplicate IDs, roles and non-secret endpoints.
        decode(bytes)
        bytes
    }

    fun decode(bytes: ByteArray): Archive = Wire.safe("archive_corrupt") {
        val root = Wire.parse(bytes, MAX_BYTES) as? JSONObject ?: Wire.fail("archive_corrupt")
        if (Wire.string(root, "format") != FORMAT) Wire.fail("archive_version")
        if (!root.has("sessions") || !root.has("models") || !root.has("preferences")) Wire.fail("archive_corrupt")
        val sessions = readSessions(Wire.list(root, "sessions"))
        val models = Wire.list(root, "models").map { readModel(Wire.obj(it)) }
        Wire.unique(models.map { it.id })
        val p = Wire.objectOrEmpty(root, "preferences")
        val scale = Wire.decimal(p, "fontScale", 1.0).toFloat()
        if (!scale.isFinite() || scale !in 0.5f..3f) Wire.fail("archive_corrupt")
        val preferences = Preferences(Wire.string(p, "appearance", "system"), scale,
            Wire.bool(p, "foldReasoning", true), Wire.bool(p, "thinking", false),
            Wire.bool(p, "search", false), Wire.string(p, "selectedModelId"), Wire.string(p, "avatarPath"))
        Archive(sessions, models, Wire.string(root, "selectedSessionId"), preferences)
    }

    internal fun readSessions(raw: List<Any>): List<ChatSession> {
        if (raw.size > 4096) Wire.fail("archive_too_large")
        var count = 0
        val sessions = raw.map { value ->
            val s = Wire.obj(value)
            if (!s.has("messages")) Wire.fail("archive_corrupt")
            val messages = Wire.list(s, "messages").map { item ->
                if (++count > 50000) Wire.fail("archive_too_large")
                val m = Wire.obj(item)
                val role = Wire.string(m, "role")
                if (role != "user" && role != "assistant") Wire.fail("archive_role")
                val rawStatus = Wire.string(m, "status", "done")
                if (rawStatus !in setOf("done", "complete", "streaming", "failed")) Wire.fail("archive_status")
                val status = when (rawStatus) { "streaming" -> "failed"; "complete" -> "done"; else -> rawStatus }
                ChatMessage(Wire.id(m), role, Wire.string(m, "content"), Wire.string(m, "reasoning"),
                    Wire.long(m, "createdAt", 0), status,
                    if (rawStatus == "streaming") INTERRUPTED else Wire.string(m, "failure"),
                    Wire.list(m, "attachments").also { if (it.size > 1024) Wire.fail("archive_too_large") }.map {
                        val a = Wire.obj(it)
                        Attachment(Wire.id(a), Wire.string(a, "name", "附件"), Wire.string(a, "mime", "application/octet-stream"),
                            Wire.string(a, "localPath"), Wire.string(a, "text"), Wire.bool(a, "missing", false))
                    }, Wire.list(m, "sources").also { if (it.size > 256) Wire.fail("archive_too_large") }.map {
                        val source = Wire.obj(it)
                        val url = Wire.string(source, "url")
                        if (!Wire.safeLink(url)) Wire.fail("archive_url")
                        WebSource(Wire.string(source, "title"), url)
                    })
            }
            Wire.unique(messages.map { it.id })
            ChatSession(Wire.id(s), Wire.string(s, "title", "新对话"), messages,
                Wire.long(s, "updatedAt", 0), Wire.string(s, "draft"), Wire.bool(s, "pinned", false))
        }
        Wire.unique(sessions.map { it.id })
        return sessions
    }

    private fun readModel(m: JSONObject): ModelProfile {
        val url = Wire.string(m, "baseUrl")
        if (!Wire.safeEndpoint(url)) Wire.fail("archive_endpoint")
        val max = Wire.long(m, "maxOutput", 4096)
        if (max !in 1..1_000_000) Wire.fail("archive_corrupt")
        return ModelProfile(Wire.id(m), Wire.string(m, "name"), url, Wire.string(m, "model"),
            Wire.bool(m, "server", false), Wire.bool(m, "thinking", true), Wire.bool(m, "search", false), max.toInt())
    }

    private fun model(m: ModelProfile) = JSONObject().put("id", m.id).put("name", m.name)
        .put("baseUrl", m.baseUrl).put("model", m.model).put("server", m.server)
        .put("thinking", m.thinking).put("search", m.search).put("maxOutput", m.maxOutput)

    private fun session(s: ChatSession, portable: Boolean): JSONObject = JSONObject().put("id", s.id)
        .put("title", s.title).put("updatedAt", s.updatedAt).put("draft", s.draft).put("pinned", s.pinned)
        .put("messages", Wire.array(s.messages.map { m ->
            JSONObject().put("id", m.id).put("role", m.role).put("content", m.content).put("reasoning", m.reasoning)
                .put("createdAt", m.createdAt).put("status", m.status).put("failure", m.failure)
                .put("sources", Wire.array(m.sources.map { JSONObject().put("title", it.title).put("url", it.url) }))
                .put("attachments", Wire.array(m.attachments.map { a ->
                    JSONObject().put("id", a.id).put("name", a.name).put("mime", a.mime)
                        .put("localPath", if (portable) "" else a.localPath).put("text", a.text)
                        .put("missing", if (portable) true else a.missing)
                }))
        }))
}

/** Shared strict JSON boundary. Never propagate parser messages, values, causes or filenames. */
internal object Wire {
    fun fail(kind: String): Nothing = throw AppFailure(kind, when (kind) {
        "archive_version" -> "归档版本不受支持；原文件未修改。"
        "archive_too_large", "import_limit" -> "文件或展开后的内容超过安全上限；未导入。"
        "import_zip" -> "ZIP 已损坏、加密或含不安全条目；未导入。"
        "import_unsupported" -> "不支持此导入结构；未导入。"
        "archive_invalid" -> "归档配置无效，未覆盖原文件。"
        else -> "文件格式不完整或损坏；原文件已保留，可重试或从导出文件恢复。"
    })
    inline fun <T> safe(kind: String, block: () -> T): T = try { block() }
        catch (e: AppFailure) { throw e }
        catch (_: Exception) { fail(kind) }
    fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
    fun parse(bytes: ByteArray, limit: Int): Any = safe("archive_corrupt") {
        if (bytes.size > limit) fail("import_limit")
        val text = utf8(bytes).removePrefix("\uFEFF")
        StrictJson(text).check()
        JSONTokener(text).nextValue()
    }
    fun obj(value: Any): JSONObject = value as? JSONObject ?: fail("archive_corrupt")
    fun list(o: JSONObject, key: String): List<Any> {
        if (!o.has(key)) return emptyList()
        val a = o.opt(key) as? JSONArray ?: fail("archive_corrupt")
        return (0 until a.length()).map { a.get(it) }
    }
    fun objectOrEmpty(o: JSONObject, key: String): JSONObject = if (!o.has(key)) JSONObject() else obj(o.get(key))
    fun string(o: JSONObject, key: String, default: String = ""): String {
        if (!o.has(key) || o.isNull(key)) return default
        return o.get(key) as? String ?: fail("archive_corrupt")
    }
    fun id(o: JSONObject): String = string(o, "id").also {
        if (it.isBlank() || it.length > 512 || it.any { c -> c.code < 32 }) fail("archive_corrupt")
    }
    fun bool(o: JSONObject, key: String, default: Boolean): Boolean =
        if (!o.has(key)) default else o.get(key) as? Boolean ?: fail("archive_corrupt")
    fun long(o: JSONObject, key: String, default: Long): Long = if (!o.has(key)) default else integer(o.get(key))
    fun integer(value: Any): Long {
        if (value !is Number && value !is String) fail("archive_corrupt")
        // Do not coerce Double: Android org.json rounds overlong integers to double.
        if (value is Double || value is Float) fail("archive_corrupt")
        return value.toString().toLongOrNull() ?: fail("archive_corrupt")
    }
    fun decimal(o: JSONObject, key: String, default: Double): Double {
        if (!o.has(key)) return default
        val value = o.get(key) as? Number ?: fail("archive_corrupt")
        return value.toDouble().also { if (!it.isFinite()) fail("archive_corrupt") }
    }
    fun unique(ids: List<String>) { if (ids.size != ids.toSet().size) fail("archive_corrupt") }
    fun array(values: List<Any>): JSONArray = JSONArray().also { a -> values.forEach { a.put(it) } }
    fun safeEndpoint(url: String): Boolean = try {
        val u = URI(url)
        u.scheme.equals("https", true) && !u.host.isNullOrEmpty() && u.rawUserInfo == null && u.rawQuery == null && u.rawFragment == null
    } catch (_: Exception) { false }
    fun safeLink(url: String): Boolean = try {
        val u = URI(url)
        u.scheme?.lowercase() in setOf("https", "http") && !u.host.isNullOrEmpty() && u.rawUserInfo == null
    } catch (_: Exception) { false }
}

/** org.json on Android is lenient; preflight enforces RFC8259, depth, duplicate keys and exact Longs. */
private class StrictJson(private val s: String) {
    private var i = 0
    private var nodes = 0
    fun check() { value(0); ws(); if (i != s.length) bad() }
    private fun bad(): Nothing = Wire.fail("archive_corrupt")
    private fun ws() { while (i < s.length && s[i] in " \r\n\t") i++ }
    private fun take(c: Char): Boolean { ws(); return if (i < s.length && s[i] == c) { i++; true } else false }
    private fun need(c: Char) { if (!take(c)) bad() }
    private fun value(depth: Int) {
        ws(); if (depth > 64 || ++nodes > 1_000_000 || i >= s.length) bad()
        when (s[i]) {
            '{' -> {
                i++; val keys = HashSet<String>()
                if (!take('}')) {
                    do { ws(); val key = quoted(); if (!keys.add(key)) bad(); need(':'); value(depth + 1) } while (take(','))
                    need('}')
                }
            }
            '[' -> { i++; if (!take(']')) { do { value(depth + 1) } while (take(',')); need(']') } }
            '"' -> quoted()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            else -> number()
        }
    }
    private fun literal(word: String) { if (!s.startsWith(word, i)) bad(); i += word.length }
    private fun quoted(): String {
        need('"'); val start = i - 1
        while (i < s.length) {
            val c = s[i++]
            if (c == '"') return JSONTokener(s.substring(start, i)).nextValue() as String
            if (c.code < 32) bad()
            if (c == '\\') {
                if (i >= s.length) bad()
                when (s[i++]) {
                    '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                    'u' -> { repeat(4) { if (i >= s.length || s[i++].digitToIntOrNull(16) == null) bad() } }
                    else -> bad()
                }
            }
        }
        bad()
    }
    private fun number() {
        val start = i
        if (i < s.length && s[i] == '-') i++
        if (i >= s.length) bad()
        if (s[i] == '0') i++ else { if (s[i] !in '1'..'9') bad(); while (i < s.length && s[i] in '0'..'9') i++ }
        var integral = true
        if (i < s.length && s[i] == '.') { integral = false; i++; digits() }
        if (i < s.length && s[i] in "eE") { integral = false; i++; if (i < s.length && s[i] in "+-") i++; digits() }
        if (i - start > 128) bad()
        val n = s.substring(start, i)
        if (integral) { if (n.toLongOrNull() == null) bad() }
        else { if (n.toDoubleOrNull()?.isFinite() != true || BigDecimal(n).scale() !in -308..1024) bad() }
    }
    private fun digits() { val start = i; while (i < s.length && s[i] in '0'..'9') i++; if (i == start) bad() }
}
