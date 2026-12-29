package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import okio.Buffer
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.Reader
import java.math.BigDecimal
import java.net.URI
import java.nio.charset.CodingErrorAction

/** Pure codec: no files, credentials, network or Android runtime calls. */
object ArchiveCodec {
    const val FORMAT = "amorechat-android-v1"
    // Only the compatibility ByteArray APIs have a JVM representation limit. Disk streams do not.
    const val MAX_BYTES = Int.MAX_VALUE - 8
    const val INTERRUPTED = "回复中断，已保留部分内容"

    /** Portable exports intentionally omit every local path (including the avatar). */
    fun encode(archive: Archive, portable: Boolean = false, includeCompaction: Boolean = !portable): ByteArray =
        byteResult { writeArchive(archive, portable, includeCompaction, it) }

    /** The caller owns [output] and any atomic commit/rollback. No archive-sized UTF-8 conversion. */
    fun encodeTo(archive: Archive, output: OutputStream, portable: Boolean = false, includeCompaction: Boolean = !portable) =
        Wire.safe("archive_invalid") {
            val sink = output.sink().buffer()
            writeArchive(archive, portable, includeCompaction, sink)
            sink.flush()
        }

    private fun byteResult(write: (BufferedSink) -> Unit): ByteArray = Wire.safe("archive_invalid") {
        // Existing callers require one final ByteArray. Grow in segments, not by doubling a giant array.
        val buffer = Buffer()
        write(buffer)
        if (buffer.size > MAX_BYTES) Wire.fail("archive_too_large")
        buffer.readByteArray()
    }

    private fun headers(archive: Archive, portable: Boolean): JSONObject {
        val p = archive.preferences
        return JSONObject().put("format", FORMAT).put("models", Wire.array(archive.models.map(::model)))
            .put("selectedSessionId", archive.selectedSessionId)
            .put("preferences", JSONObject().put("appearance", p.appearance).put("fontScale", p.fontScale)
                .put("foldReasoning", p.foldReasoning).put("thinking", p.thinking).put("search", p.search)
                .put("selectedModelId", p.selectedModelId).put("avatarPath", if (portable) "" else p.avatarPath)
                .put("language", p.language).put("voiceName", p.voiceName).put("muted", p.muted)
                .put("backgroundRefresh", p.backgroundRefresh).put("selectedServerModel", p.selectedServerModel).put("contextJson", p.contextJson).put("summaryJson", p.summaryJson).put("themeAmbient", p.themeAmbient)
                .put("remoteVoiceId", p.remoteVoiceId).put("announcementsRead", p.announcementsRead)
                .put("personaEngine", p.personaEngine).put("notifications", p.notifications)
                .put("aiVoiceReply", p.aiVoiceReply))
            .apply { if (portable) put("notice", "仅含文字与附件缺失标记，不含原图、附件原件、头像、账号缓存或凭据。") }
    }

    private fun writeArchive(archive: Archive, portable: Boolean, includeCompaction: Boolean, sink: BufferedSink) {
        val head = headers(archive, portable)
        fromParts(head, emptyList()) // Validate endpoints, preferences, and model IDs before emitting anything.
        sink.writeUtf8("{")
        head.keys().forEach { key ->
            sink.jsonString(key); sink.writeUtf8(":"); sink.jsonValue(head.get(key)); sink.writeUtf8(",")
        }
        sink.writeUtf8("\"sessions\":[")
        val ids = HashSet<String>()
        archive.sessions.forEachIndexed { i, s ->
            if (!ids.add(s.id)) Wire.fail("archive_corrupt")
            val value = session(s, portable, includeCompaction)
            readSession(value) // Same status, role, source, ID and schema checks as restoration.
            if (i != 0) sink.writeUtf8(",")
            sink.jsonValue(value)
        }
        sink.writeUtf8("]}")
    }

    fun decode(bytes: ByteArray): Archive = decode(bytes.inputStream())

    /** Read one session at a time; large exports need no second copy of the complete JSON tree. */
    fun decode(input: InputStream): Archive = Wire.safe("archive_corrupt") {
        val root = JSONObject()
        var sessions: List<ChatSession>? = null
        val parser = StrictJson(Wire.reader(input))
        parser.documentObject { key ->
            if (key == "sessions") {
                val result = mutableListOf<ChatSession>()
                val ids = HashSet<String>()
                parser.arrayItems(1) { item ->
                    val s = readSession(Wire.obj(item))
                    if (!ids.add(s.id)) Wire.fail("archive_corrupt")
                    result.add(s)
                }
                sessions = result
            } else root.put(key, parser.value(1))
        }
        fromParts(root, sessions ?: Wire.fail("archive_corrupt"))
    }

    internal fun decode(root: JSONObject): Archive = Wire.safe("archive_corrupt") {
        if (!root.has("sessions")) Wire.fail("archive_corrupt")
        fromParts(root, readSessions(Wire.list(root, "sessions")))
    }

    private fun fromParts(root: JSONObject, sessions: List<ChatSession>): Archive {
        if (Wire.string(root, "format") != FORMAT) Wire.fail("archive_version")
        if (!root.has("models") || !root.has("preferences")) Wire.fail("archive_corrupt")
        // 容错：旧导出里单个模型配置损坏只丢该模型，不整包导不回。
        val models = Wire.list(root, "models").mapNotNull { runCatching { readModel(Wire.obj(it)) }.getOrNull() }
            .distinctBy { it.id }
        val p = Wire.objectOrEmpty(root, "preferences")
        val scale = Wire.decimal(p, "fontScale", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0.5f, 3f) else 1f }
        val preferences = Preferences(Wire.string(p, "appearance", "system"), scale,
            Wire.bool(p, "foldReasoning", true), Wire.bool(p, "thinking", false),
            Wire.bool(p, "search", false), Wire.string(p, "selectedModelId"), Wire.string(p, "avatarPath"),
            Wire.string(p, "language", "zh-Hans"), Wire.string(p, "voiceName"), Wire.bool(p, "muted", true),
            Wire.bool(p, "backgroundRefresh", false),Wire.string(p,"selectedServerModel",""),Wire.string(p,"contextJson",""),Wire.string(p,"summaryJson",""),Wire.bool(p,"themeAmbient",true),
            Wire.string(p,"remoteVoiceId",""),Wire.string(p,"announcementsRead",""),
            Wire.bool(p,"personaEngine",true),Wire.bool(p,"notifications",true),
            Wire.bool(p,"aiVoiceReply",true))
        return Archive(sessions, models, Wire.string(root, "selectedSessionId"), preferences)
    }

    internal fun readSessions(raw: List<Any>): List<ChatSession> {
        val ids = HashSet<String>()
        return raw.map { item -> readSession(Wire.obj(item)).also { if (!ids.add(it.id)) Wire.fail("archive_corrupt") } }
    }

    private fun readSession(s: JSONObject): ChatSession {
        if (!s.has("messages")) Wire.fail("archive_corrupt")
        val ids = HashSet<String>()
        val messages = Wire.list(s, "messages").map { item ->
            val m = Wire.obj(item)
            val id = Wire.id(m)
            if (!ids.add(id)) Wire.fail("archive_corrupt")
            val role = Wire.string(m, "role").let { if (it in setOf("user", "assistant", "system")) it else "assistant" }
            val reply = readReply(m)
            val versions = Wire.list(m, "otherReplyVersions").map { readReply(Wire.obj(it)) }
            val versionIndex = Wire.long(m, "replyVersionIndex", 0)
            if (versionIndex !in 0L..versions.size.toLong() || (role != "assistant" && versions.isNotEmpty())) {
                Wire.fail("archive_corrupt")
            }
            ChatMessage(id, role, reply.content, reply.reasoning, reply.createdAt, reply.status,
                reply.failure, reply.attachments, reply.sources, reply.vote, reply.reasoningMillis,
                versions, versionIndex.toInt(), Wire.bool(m, "voiceReply", false))
        }
        return ChatSession(Wire.id(s), Wire.string(s, "title", "新对话"), messages,
            Wire.long(s, "updatedAt", 0), Wire.string(s, "draft"), Wire.bool(s, "pinned", false),
            runCatching { readCompaction(s) }.getOrNull(), Wire.list(s, "draftAttachments").map(::readAttachment),
            Wire.string(s, "marketPrompt").takeIf { it.isNotBlank() }, Wire.bool(s, "isEditSnapshot", false),
            Wire.string(s, "personaId"))
    }

    private fun readAttachment(raw: Any): Attachment {
        val a = Wire.obj(raw)
        return Attachment(Wire.id(a), Wire.string(a, "name", "附件"), Wire.string(a, "mime", "application/octet-stream"),
            Wire.string(a, "localPath"), Wire.string(a, "text"), Wire.bool(a, "missing", false), Wire.bool(a, "localOnly", false),
            Wire.long(a, "durationSec", 0).toInt().coerceIn(0, 3600))
    }

    private fun readReply(m: JSONObject): ReplyVersion {
        val rawStatus = Wire.string(m, "status", "done")
        val status = when (rawStatus) {
            "streaming" -> "failed"
            "complete" -> "done"
            "done", "failed" -> rawStatus
            else -> "failed"
        }
        val attachments = Wire.list(m, "attachments").map(::readAttachment)
        val sources = Wire.list(m, "sources").mapNotNull {
            runCatching {
                val source = Wire.obj(it)
                val url = Wire.string(source, "url")
                if (Wire.safeLink(url)) WebSource(Wire.string(source, "title"), url) else null
            }.getOrNull()
        }
        return ReplyVersion(Wire.string(m, "content"), Wire.string(m, "reasoning"), Wire.long(m, "createdAt", 0), status,
            if (rawStatus == "streaming") INTERRUPTED else Wire.string(m, "failure"), attachments, sources,
            readVote(m), Wire.long(m, "reasoningMillis", 0).also { if (it < 0) Wire.fail("archive_corrupt") }, Wire.bool(m, "voiceReply", false))
    }

    internal fun readVote(m: JSONObject): Int = Wire.long(m, "vote", 0).also {
        if (it !in -1L..1L) Wire.fail("archive_corrupt")
    }.toInt()

    // Only structural validation here. The chat policy verifies digest/coverage before using a cache.
    internal fun readCompaction(s: JSONObject): CompactionState? {
        if (!s.has("compaction") || s.isNull("compaction")) return null
        val c = Wire.obj(s.get("compaction"))
        val ids = Wire.list(c, "coveredIds").map { it as? String ?: Wire.fail("archive_corrupt") }
        if (ids.any { it.isBlank() || it.length > 512 || it.any { c -> c.code < 32 } }) Wire.fail("archive_corrupt")
        Wire.unique(ids)
        return CompactionState(Wire.string(c, "summary"), ids, Wire.string(c, "digest"), Wire.string(c, "lastUserId"),
            Wire.list(c,"sourceIds").map { it as? String ?: Wire.fail("archive_corrupt") },
            Wire.string(c,"sourceDigest"),Wire.string(c,"modelId"),Wire.long(c,"createdAt",0))
    }
    internal fun compaction(c: CompactionState): JSONObject = JSONObject().put("summary", c.summary)
        .put("coveredIds", Wire.array(c.coveredIds)).put("digest", c.digest).put("lastUserId", c.lastUserId)
        .put("sourceIds", Wire.array(c.sourceIds)).put("sourceDigest",c.sourceDigest).put("modelId",c.modelId).put("createdAt",c.createdAt)

    private fun readModel(m: JSONObject): ModelProfile {
        val server = Wire.bool(m, "server", false)
        val url = archiveModelBase(Wire.string(m, "baseUrl"), server)
        val max = Wire.long(m, "maxOutput", 4096)
        if (max !in 1..1_000_000) Wire.fail("archive_corrupt")
        return ModelProfile(Wire.id(m), Wire.string(m, "name"), url, Wire.string(m, "model"),
            server, Wire.bool(m, "thinking", true), Wire.bool(m, "search", false), max.toInt(),
            thinkingProtocol = Wire.string(m, "thinkingProtocol", "auto"),
            stableModel = Wire.string(m, "stableModel", ""),appendV1=Wire.bool(m,"appendV1",true),
            capabilities = Wire.list(m, "capabilities").mapNotNull { (it as? String)?.take(64) }.take(32))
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
        .put("capabilities", Wire.array(m.capabilities))

    /** Swift Codable session-array flavour; the default Android envelope remains unchanged. */
    fun encodeIos(archive: Archive, includeCompaction: Boolean = false): ByteArray = byteResult { sink ->
        fromParts(headers(archive, true), emptyList())
        val ids = HashSet<String>()
        fun date(ms: Long): BigDecimal = BigDecimal.valueOf(ms).subtract(BigDecimal(978307200000L)).movePointLeft(3)
        sink.writeUtf8("[")
        archive.sessions.forEachIndexed { n, s ->
            if (!ids.add(s.id)) Wire.fail("archive_corrupt")
            val value = session(s, true, includeCompaction)
            readSession(value)
            value.put("updatedAt", date(s.updatedAt)).put("isPinned", s.pinned).put("draftAttachments", JSONArray())
            val messages = value.getJSONArray("messages")
            s.messages.forEachIndexed { i, m -> messages.getJSONObject(i).apply {
                put("createdAt", date(m.createdAt)); put("status", if (m.status == "done") "complete" else m.status)
                put("failureReason", m.failure)
                val files = getJSONArray("attachments")
                m.attachments.forEachIndexed { j, a -> files.getJSONObject(j).put("type", a.mime) }
            } }
            if (n != 0) sink.writeUtf8(",")
            sink.jsonValue(value)
        }
        sink.writeUtf8("]")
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
        clean(Wire.parse(text.reader())).toString()
    }

    private fun session(s: ChatSession, portable: Boolean, includeCompaction: Boolean): JSONObject = JSONObject().put("id", s.id)
        .apply { if (includeCompaction) s.compaction?.let { put("compaction", compaction(it)) } }
        .put("title", s.title).put("updatedAt", s.updatedAt).put("draft", s.draft).put("pinned", s.pinned)
        .put("draftAttachments",Wire.array(s.draftAttachments.map { a ->
            JSONObject().put("id",a.id).put("name",a.name).put("mime",a.mime).put("text",a.text)
                .put("localPath",if(portable)"" else a.localPath).put("localOnly",a.localOnly).put("durationSec",a.durationSec)
                .put("missing",a.missing || (portable && a.localPath.isNotEmpty()))
        }))
        .put("marketPrompt", s.marketPrompt ?: JSONObject.NULL)
        .apply { if (s.isEditSnapshot) put("isEditSnapshot", true) }
        .put("personaId", s.personaId)
        .put("messages", Wire.array(s.messages.map { m ->
            reply(m.replyVersion(), portable).put("id", m.id).put("role", m.role).put("voiceReply", m.voiceReply).apply {
                if (m.otherReplyVersions.isNotEmpty() || m.replyVersionIndex != 0) {
                    put("otherReplyVersions", Wire.array(m.otherReplyVersions.map { reply(it, portable) }))
                    put("replyVersionIndex", m.replyVersionIndex)
                }
            }
        }))

    private fun reply(v: ReplyVersion, portable: Boolean): JSONObject = JSONObject()
        .put("content", v.content).put("reasoning", v.reasoning)
        .put("createdAt", v.createdAt).put("status", v.status).put("failure", v.failure)
        .put("vote", v.vote).put("reasoningMillis", v.reasoningMillis).put("voiceReply", v.voiceReply)
        .put("sources", Wire.array(v.sources.map { JSONObject().put("title", it.title).put("url", it.url) }))
        .put("attachments", Wire.array(v.attachments.map { a ->
            JSONObject().put("id", a.id).put("name", a.name).put("mime", a.mime)
                .put("localPath", if (portable) "" else a.localPath)
                .put("text", if (portable && a.localOnly && a.mime == "application/json") portableMetadata(a.text) else a.text)
                .put("localOnly", a.localOnly).put("durationSec", a.durationSec)
                .put("missing", a.missing || (portable && (a.localPath.isNotEmpty() || (!a.localOnly && a.text.isEmpty()))))
        }))
}

/** JSON strings go directly to the UTF-8 sink. Do not materialize an escaped copy of long Markdown. */
private fun BufferedSink.jsonString(value: String) {
    writeByte(34)
    var start = 0
    var i = 0
    val hex = "0123456789abcdef"
    fun runTo(end: Int) {
        while (start < end) {
            var stop = start + minOf(8192, end - start)
            if (stop < end && value[stop - 1].isHighSurrogate() && value[stop].isLowSurrogate()) stop--
            writeUtf8(value, start, stop)
            start = stop
        }
    }
    while (i < value.length) {
        val c = value[i]
        if (c.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate()) { i += 2; continue }
        if (c == '"' || c == '\\' || c.code < 32 || c.isSurrogate()) {
            runTo(i)
            if (c == '"' || c == '\\') { writeByte(92); writeByte(c.code) }
            else {
                writeUtf8("\\u")
                for (shift in 12 downTo 0 step 4) writeByte(hex[(c.code ushr shift) and 15].code)
            }
            start = i + 1
        }
        i++
    }
    runTo(i)
    writeByte(34)
}

private fun BufferedSink.jsonValue(value: Any) {
    when (value) {
        is String -> jsonString(value)
        is JSONObject -> {
            writeUtf8("{")
            val keys = value.keys()
            while (keys.hasNext()) {
                val k = keys.next(); jsonString(k); writeUtf8(":"); jsonValue(value.get(k))
                if (keys.hasNext()) writeUtf8(",")
            }
            writeUtf8("}")
        }
        is JSONArray -> {
            writeUtf8("[")
            for (i in 0 until value.length()) { if (i != 0) writeUtf8(","); jsonValue(value.get(i)) }
            writeUtf8("]")
        }
        is Boolean, is Number -> writeUtf8(value.toString())
        JSONObject.NULL -> writeUtf8("null")
        else -> Wire.fail("archive_invalid")
    }
}

/** Shared strict JSON boundary. Never propagate parser messages, values, causes or filenames. */
internal object Wire {
    fun fail(kind: String): Nothing = throw AppFailure(kind, when (kind) {
        "archive_version" -> "归档版本不受支持；原文件未修改。"
        "archive_too_large", "import_limit" -> "此内容超出本机处理能力，未导入；请拆分后重试。"
        "import_attachment_zip" -> "这不是聊天记录导出 ZIP。请在聊天输入框通过「附件」添加普通 ZIP。"
        "import_zip" -> "ZIP 已损坏、加密或含不安全条目；未导入。"
        "import_unsupported" -> "不支持此导入结构；未导入。"
        "archive_invalid" -> "归档配置无效，未覆盖原文件。"
        else -> "文件格式不完整或损坏；原文件已保留，可重试或从导出文件恢复。"
    })
    inline fun <T> safe(kind: String, block: () -> T): T = try { block() }
        catch (e: AppFailure) { throw e }
        catch (_: Exception) { fail(kind) }
    fun reader(input: InputStream): Reader = InputStreamReader(input, Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT))
    fun utf8(bytes: ByteArray): String = reader(bytes.inputStream()).use { it.readText() }
    fun parse(bytes: ByteArray, limit: Int): Any {
        if (bytes.size > limit) fail("import_limit")
        return parse(reader(bytes.inputStream()))
    }
    fun parse(reader: Reader): Any = safe("archive_corrupt") { StrictJson(reader).document() }
    fun obj(value: Any): JSONObject = value as? JSONObject ?: fail("archive_corrupt")
    fun list(o: JSONObject, key: String): List<Any> = if (!o.has(key)) emptyList()
        else items(o.opt(key) as? JSONArray ?: fail("archive_corrupt"))
    fun items(a: JSONArray): List<Any> = object : AbstractList<Any>() {
        override val size get() = a.length()
        override fun get(index: Int): Any = a.get(index)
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

/** Strict RFC 8259 reader. Buffering is independent of the size or declared size of the input. */
private class StrictJson(private val reader: Reader) {
    private val buffer = CharArray(8192)
    private var pos = 0
    private var end = 0
    private fun bad(): Nothing = Wire.fail("archive_corrupt")
    private fun peek(): Int {
        if (pos == end) {
            end = reader.read(buffer); pos = 0
            if (end == 0) bad()
        }
        return if (end < 0) -1 else buffer[pos].code
    }
    private fun next(): Int = peek().also { if (it >= 0) pos++ }
    private fun ws() { while (peek() in whitespace) pos++ }
    private fun take(c: Char): Boolean {
        if (peek() != c.code) return false
        pos++; return true
    }
    private fun need(c: Char) { if (!take(c)) bad() }
    private fun finish() { ws(); if (peek() != -1) bad() }
    fun document(): Any { take('\uFEFF'); val result = value(0); finish(); return result }
    fun documentObject(field: (String) -> Unit) { take('\uFEFF'); ws(); fields(field); finish() }
    fun value(depth: Int): Any {
        if (depth > 64) bad()
        ws()
        return when (peek()) {
            '{'.code -> JSONObject().also { o -> fields { key -> o.put(key, value(depth + 1)) } }
            '['.code -> JSONArray().also { a -> arrayItems(depth) { a.put(it) } }
            '"'.code -> quoted()
            't'.code -> { literal("true"); true }
            'f'.code -> { literal("false"); false }
            'n'.code -> { literal("null"); JSONObject.NULL }
            else -> number()
        }
    }
    private fun fields(field: (String) -> Unit) {
        need('{'); ws(); if (take('}')) return
        val keys = HashSet<String>()
        do {
            ws(); val key = quoted(); if (!keys.add(key)) bad()
            ws(); need(':'); field(key); ws()
        } while (take(','))
        need('}')
    }
    fun arrayItems(depth: Int, item: (Any) -> Unit) {
        ws(); need('['); ws(); if (take(']')) return
        do { item(value(depth + 1)); ws() } while (take(','))
        need(']')
    }
    private fun literal(word: String) { for (c in word) need(c) }
    private fun quoted(): String {
        need('"')
        val out = StringBuilder()
        while (true) {
            // Append contiguous runs directly, including strings spanning many input buffers.
            if (peek() < 0) bad()
            val start = pos
            while (pos < end && buffer[pos] >= ' ' && buffer[pos] != '"' && buffer[pos] != '\\') pos++
            out.append(buffer, start, pos - start)
            if (pos == end) continue
            when (next()) {
                '"'.code -> return out.toString()
                '\\'.code -> when (val c = next()) {
                    '"'.code, '\\'.code, '/'.code -> out.append(c.toChar())
                    'b'.code -> out.append('\b')
                    'f'.code -> out.append('\u000c')
                    'n'.code -> out.append('\n')
                    'r'.code -> out.append('\r')
                    't'.code -> out.append('\t')
                    'u'.code -> {
                        var unit = 0
                        repeat(4) {
                            val n = next()
                            if (n !in 0..127) bad()
                            unit = unit * 16 + (n.toChar().digitToIntOrNull(16) ?: bad())
                        }
                        out.append(unit.toChar())
                    }
                    else -> bad()
                }
                else -> bad()
            }
        }
    }
    private fun number(): Number {
        val raw = StringBuilder()
        while (peek() >= 0 && peek().toChar() in "0123456789-.+eE") {
            if (raw.length == 128) bad()
            raw.append(next().toChar())
        }
        val n = raw.toString()
        if (!numberSyntax.matches(n)) bad()
        if (n.none { it in ".eE" }) return n.toLongOrNull() ?: bad()
        return BigDecimal(n).also { if (it.scale() !in -308..1024 || !it.toDouble().isFinite()) bad() }
    }
    private companion object {
        val whitespace = setOf(9, 10, 13, 32)
        val numberSyntax = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
    }
}
