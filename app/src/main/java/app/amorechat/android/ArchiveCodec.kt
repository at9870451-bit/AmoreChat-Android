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
    fun encode(archive: Archive, portable: Boolean = false, includeCompaction: Boolean = !portable): ByteArray = Wire.safe("archive_invalid") {
        val root = JSONObject().put("format", FORMAT)
            .put("sessions", Wire.array(archive.sessions.map { session(it, portable, includeCompaction) }))
            .put("models", Wire.array(archive.models.map { model(it) }))
            .put("selectedSessionId", archive.selectedSessionId)
        val p = archive.preferences
        root.put("preferences", JSONObject().put("appearance", p.appearance).put("fontScale", p.fontScale)
            .put("foldReasoning", p.foldReasoning).put("thinking", p.thinking).put("search", p.search)
            .put("selectedModelId", p.selectedModelId).put("avatarPath", if (portable) "" else p.avatarPath)
            .put("language", p.language).put("voiceName", p.voiceName).put("muted", p.muted)
            .put("backgroundRefresh", p.backgroundRefresh).put("selectedServerModel",p.selectedServerModel).put("contextJson", p.contextJson))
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
            Wire.bool(p, "search", false), Wire.string(p, "selectedModelId"), Wire.string(p, "avatarPath"),
            Wire.string(p, "language", "zh-Hans"), Wire.string(p, "voiceName"), Wire.bool(p, "muted", true),
            Wire.bool(p, "backgroundRefresh", false),Wire.string(p,"selectedServerModel",""),Wire.string(p,"contextJson",""))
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
                val reply = readReply(m)
                val versions = Wire.list(m, "otherReplyVersions").map {
                    if (++count > 50000) Wire.fail("archive_too_large")
                    readReply(Wire.obj(it))
                }
                val versionIndex = Wire.long(m, "replyVersionIndex", 0)
                if (versionIndex !in 0L..versions.size.toLong() || (role != "assistant" && versions.isNotEmpty())) {
                    Wire.fail("archive_corrupt")
                }
                ChatMessage(Wire.id(m), role, reply.content, reply.reasoning, reply.createdAt, reply.status,
                    reply.failure, reply.attachments, reply.sources, reply.vote, reply.reasoningMillis,
                    versions, versionIndex.toInt())
            }
            Wire.unique(messages.map { it.id })
            ChatSession(Wire.id(s), Wire.string(s, "title", "新对话"), messages,
                Wire.long(s, "updatedAt", 0), Wire.string(s, "draft"), Wire.bool(s, "pinned", false),
                runCatching { readCompaction(s) }.getOrNull(),
                Wire.list(s,"draftAttachments").also { if(it.size>1024)Wire.fail("archive_too_large") }.map { raw ->
                    val a=Wire.obj(raw)
                    Attachment(Wire.id(a),Wire.string(a,"name","附件"),Wire.string(a,"mime","application/octet-stream"),
                        Wire.string(a,"localPath"),Wire.string(a,"text"),Wire.bool(a,"missing",false),Wire.bool(a,"localOnly",false))
                }, Wire.string(s,"marketPrompt").takeIf { it.isNotBlank() }, Wire.bool(s, "isEditSnapshot", false))
        }
        Wire.unique(sessions.map { it.id })
        return sessions
    }

    private fun readReply(m: JSONObject): ReplyVersion {
        val rawStatus = Wire.string(m, "status", "done")
        val status = when (rawStatus) {
            "streaming" -> "failed"
            "complete" -> "done"
            "done", "failed" -> rawStatus
            else -> Wire.fail("archive_status")
        }
        val attachments = Wire.list(m, "attachments").also { if (it.size > 1024) Wire.fail("archive_too_large") }.map {
            val a = Wire.obj(it)
            Attachment(Wire.id(a), Wire.string(a, "name", "附件"), Wire.string(a, "mime", "application/octet-stream"),
                Wire.string(a, "localPath"), Wire.string(a, "text"), Wire.bool(a, "missing", false), Wire.bool(a, "localOnly", false))
        }
        val sources = Wire.list(m, "sources").also { if (it.size > 256) Wire.fail("archive_too_large") }.map {
            val source = Wire.obj(it)
            val url = Wire.string(source, "url")
            if (!Wire.safeLink(url)) Wire.fail("archive_url")
            WebSource(Wire.string(source, "title"), url)
        }
        return ReplyVersion(Wire.string(m, "content"), Wire.string(m, "reasoning"), Wire.long(m, "createdAt", 0), status,
            if (rawStatus == "streaming") INTERRUPTED else Wire.string(m, "failure"), attachments, sources,
            readVote(m), Wire.long(m, "reasoningMillis", 0).also { if (it < 0) Wire.fail("archive_corrupt") })
    }

    internal fun readVote(m: JSONObject): Int = Wire.long(m, "vote", 0).also {
        if (it !in -1L..1L) Wire.fail("archive_corrupt")
    }.toInt()

    // Only structural validation here. The chat policy verifies digest/coverage before using a cache.
    internal fun readCompaction(s: JSONObject): CompactionState? {
        if (!s.has("compaction") || s.isNull("compaction")) return null
        val c = Wire.obj(s.get("compaction"))
        val ids = Wire.list(c, "coveredIds").map { it as? String ?: Wire.fail("archive_corrupt") }
        if (ids.size > 50000 || ids.any { it.isBlank() || it.length > 512 }) Wire.fail("archive_corrupt")
        Wire.unique(ids)
        return CompactionState(Wire.string(c, "summary"), ids, Wire.string(c, "digest"), Wire.string(c, "lastUserId"))
    }
    internal fun compaction(c: CompactionState): JSONObject = JSONObject().put("summary", c.summary)
        .put("coveredIds", Wire.array(c.coveredIds)).put("digest", c.digest).put("lastUserId", c.lastUserId)

    private fun readModel(m: JSONObject): ModelProfile {
        val server = Wire.bool(m, "server", false)
        val url = archiveModelBase(Wire.string(m, "baseUrl"), server)
        val max = Wire.long(m, "maxOutput", 4096)
        if (max !in 1..1_000_000) Wire.fail("archive_corrupt")
        return ModelProfile(Wire.id(m), Wire.string(m, "name"), url, Wire.string(m, "model"),
            server, Wire.bool(m, "thinking", true), Wire.bool(m, "search", false), max.toInt(),
            thinkingProtocol = Wire.string(m, "thinkingProtocol", "auto"),
            stableModel = Wire.string(m, "stableModel", ""),appendV1=Wire.bool(m,"appendV1",true))
    }

    private fun archiveModelBase(raw: String, server: Boolean): String {
        if (server) return canonicalServerModelBase(raw) ?: Wire.fail("archive_endpoint")
        if (!Wire.safeEndpoint(raw)) Wire.fail("archive_endpoint")
        return raw
    }

    private fun model(m: ModelProfile) = JSONObject().put("id", m.id).put("name", m.name)
        .put("baseUrl", archiveModelBase(m.baseUrl, m.server)).put("model", m.model).put("server", m.server)
        .put("thinking", m.thinking).put("search", m.search).put("maxOutput", m.maxOutput)
        .put("thinkingProtocol", m.thinkingProtocol).put("stableModel",m.stableModel).put("appendV1",m.appendV1)

    /** Swift Codable session-array flavour; the default Android envelope remains unchanged. */
    fun encodeIos(archive: Archive, includeCompaction: Boolean = false): ByteArray = Wire.safe("archive_invalid") {
        // Validate the common fields before translating millisecond dates to Swift reference seconds.
        decode(encode(archive, portable = true, includeCompaction = includeCompaction))
        fun date(ms: Long): BigDecimal = BigDecimal.valueOf(ms).subtract(BigDecimal(978307200000L)).movePointLeft(3)
        val result = Wire.array(archive.sessions.map { s ->
            session(s, true, includeCompaction).apply {
                put("updatedAt", date(s.updatedAt)); put("isPinned", s.pinned); put("draftAttachments", JSONArray())
                getJSONArray("messages").let { messages ->
                    s.messages.forEachIndexed { i, m -> messages.getJSONObject(i).apply {
                        put("createdAt", date(m.createdAt))
                        put("status", if (m.status == "done") "complete" else m.status)
                        put("failureReason", m.failure)
                        getJSONArray("attachments").let { files ->
                            m.attachments.forEachIndexed { j, a -> files.getJSONObject(j).put("type", a.mime) }
                        }
                    } }
                }
            }
        }).toString().toByteArray(Charsets.UTF_8)
        if (result.size > MAX_BYTES) Wire.fail("archive_too_large")
        result
    }

    // Raw service metadata remains exact locally. Portable copies remove credential/path-bearing keys.
    private fun portableMetadata(text: String): String = Wire.safe("archive_invalid") {
        fun clean(value: Any): Any = when (value) {
            is JSONObject -> JSONObject().also { out -> value.keys().forEach { key ->
                val k = key.lowercase().filter { it.isLetterOrDigit() }
                if (!(k.contains("token") || k.contains("password") || k.contains("secret") ||
                    k.contains("credential") || k.contains("cookie") || k.contains("apikey") ||
                    k.contains("authorization") || k.endsWith("path") || k in setOf("localurl", "fileurl"))) {
                    out.put(key, clean(value.get(key)))
                }
            } }
            is JSONArray -> Wire.array((0 until value.length()).map { clean(value.get(it)) })
            is String -> if (value.startsWith("file:", true) || value.startsWith("content:", true) ||
                value.startsWith('/') || value.matches(Regex("^[A-Za-z]:[\\\\/].*"))) "[local path omitted]" else value
            else -> value
        }
        clean(Wire.parse(text.toByteArray(Charsets.UTF_8), MAX_BYTES)).toString()
    }

    private fun session(s: ChatSession, portable: Boolean, includeCompaction: Boolean): JSONObject = JSONObject().put("id", s.id)
        .apply { if (includeCompaction) s.compaction?.let { put("compaction", compaction(it)) } }
        .put("title", s.title).put("updatedAt", s.updatedAt).put("draft", s.draft).put("pinned", s.pinned)
        .put("draftAttachments",Wire.array(s.draftAttachments.map { a ->
            JSONObject().put("id",a.id).put("name",a.name).put("mime",a.mime).put("text",a.text)
                .put("localPath",if(portable)"" else a.localPath).put("localOnly",a.localOnly)
                .put("missing",a.missing || (portable && a.localPath.isNotEmpty()))
        }))
        .put("marketPrompt", s.marketPrompt ?: JSONObject.NULL)
        .apply { if (s.isEditSnapshot) put("isEditSnapshot", true) }
        .put("messages", Wire.array(s.messages.map { m ->
            reply(m.replyVersion(), portable).put("id", m.id).put("role", m.role).apply {
                if (m.otherReplyVersions.isNotEmpty() || m.replyVersionIndex != 0) {
                    put("otherReplyVersions", Wire.array(m.otherReplyVersions.map { reply(it, portable) }))
                    put("replyVersionIndex", m.replyVersionIndex)
                }
            }
        }))

    private fun reply(v: ReplyVersion, portable: Boolean): JSONObject = JSONObject()
        .put("content", v.content).put("reasoning", v.reasoning)
        .put("createdAt", v.createdAt).put("status", v.status).put("failure", v.failure)
        .put("vote", v.vote).put("reasoningMillis", v.reasoningMillis)
        .put("sources", Wire.array(v.sources.map { JSONObject().put("title", it.title).put("url", it.url) }))
        .put("attachments", Wire.array(v.attachments.map { a ->
            JSONObject().put("id", a.id).put("name", a.name).put("mime", a.mime)
                .put("localPath", if (portable) "" else a.localPath)
                .put("text", if (portable && a.localOnly && a.mime == "application/json") portableMetadata(a.text) else a.text)
                .put("localOnly", a.localOnly)
                .put("missing", a.missing || (portable && (a.localPath.isNotEmpty() || (!a.localOnly && a.text.isEmpty()))))
        }))
}

/** Shared strict JSON boundary. Never propagate parser messages, values, causes or filenames. */
internal object Wire {
    fun fail(kind: String): Nothing = throw AppFailure(kind, when (kind) {
        "archive_version" -> "归档版本不受支持；原文件未修改。"
        "archive_too_large", "import_limit" -> "文件结构过大或条目数异常；本机导入上限为 1 GiB，请拆分后重试。"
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
