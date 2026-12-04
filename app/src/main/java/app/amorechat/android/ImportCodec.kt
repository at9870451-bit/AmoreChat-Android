package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Inflater

/** Pure, bounded importer. No extraction, attachment reads, account reads, HTTP or persistence. */
object ImportCodec {
    private const val LOCAL_IMPORT_LIMIT = 1_024 * 1024 * 1024
    fun prepare(bytes: ByteArray, name: String, existing: List<ChatSession> = emptyList()): ImportPreview =
        plan(bytes, name, existing).preview

    internal fun plan(bytes: ByteArray, name: String, existing: List<ChatSession> = emptyList()): ImportPlan = Wire.safe("import_invalid") {
        if (bytes.size > LOCAL_IMPORT_LIMIT) Wire.fail("import_limit")
        val warnings = linkedSetOf<String>()
        val originals = linkedMapOf<String, ImportOriginal>()
        val sessions = if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) {
            val zip = SafeImportZip(bytes)
            if (zip.files.containsKey("manifest.json") || zip.files.containsKey("chat_session_index.json")) official(zip, warnings, originals)
            else {
                val path = zip.files.keys.singleOrNull { it == "conversations.json" || it.endsWith("/conversations.json") }
                    ?: Wire.fail("import_unsupported")
                warnings.add("压缩包中的附件原件未提取；不会抓取外部链接。")
                json(Wire.parse(zip.files.getValue(path), SafeImportZip.MAX_ENTRY), warnings)
            }
        } else {
            if (name.endsWith(".zip", ignoreCase = true)) Wire.fail("import_zip")
            json(Wire.parse(bytes, LOCAL_IMPORT_LIMIT), warnings)
        }
        finish(sessions, warnings, originals, existing)
    }

    /** Picked archives are mapped from disk; no whole-file heap copy. */
    internal fun planFile(file: java.io.File, name: String, existing: List<ChatSession> = emptyList()): ImportPlan = Wire.safe("import_invalid") {
        val warnings = linkedSetOf<String>()
        val originals = linkedMapOf<String, ImportOriginal>()
        val zip = SafeImportZip.map(file)
        val sessions = if (zip.files.containsKey("manifest.json") || zip.files.containsKey("chat_session_index.json")) {
            official(zip, warnings, originals)
        } else {
            val path = zip.files.keys.singleOrNull { it == "conversations.json" || it.endsWith("/conversations.json") }
                ?: Wire.fail("import_unsupported")
            warnings.add("压缩包中的附件原件未提取；不会抓取外部链接。")
            json(Wire.parse(zip.files.getValue(path), SafeImportZip.MAX_ENTRY), warnings)
        }
        finish(sessions, warnings, originals, existing)
    }

    private fun finish(sessions: List<ChatSession>, warnings: MutableSet<String>,
                       originals: Map<String, ImportOriginal>, existing: List<ChatSession>): ImportPlan {
        if (sessions.size > 65_535 || sessions.sumOf { it.messages.size.toLong() } > 1_000_000) Wire.fail("import_limit")
        val textSize = sessions.sumOf { s -> s.messages.sumOf { m ->
            m.content.toByteArray(Charsets.UTF_8).size.toLong() + m.reasoning.toByteArray(Charsets.UTF_8).size +
                m.attachments.sumOf { it.text.toByteArray(Charsets.UTF_8).size.toLong() }
        } }
        if (textSize > 2L * 1024 * 1024 * 1024) Wire.fail("import_limit")
        val seen = existing.mapTo(HashSet()) { it.id.lowercase(Locale.ROOT) }
        var duplicates = 0
        val result = sessions.filter { if (seen.add(it.id.lowercase(Locale.ROOT))) true else { duplicates++; false } }
        val retained = result.flatMap { it.messages }.flatMap { it.attachments }.mapTo(HashSet()) { it.id }
        return ImportPlan(ImportPreview(result, duplicates, warnings.toList()), originals.values.filter { it.attachmentId in retained })
    }

    private fun json(value: Any, warnings: MutableSet<String>): List<ChatSession> {
        val root = value as? JSONObject
        if (root != null && root.has("format")) {
            if (Wire.string(root, "format") != ArchiveCodec.FORMAT) Wire.fail("import_unsupported")
            val archive = ArchiveCodec.decode(root.toString().toByteArray(Charsets.UTF_8))
            warnings.add("仅重建会话；模型配置、账号和头像不导入，附件只有文字及缺失标记。")
            return portable(archive.sessions)
        }
        val list = when (value) {
            is JSONArray -> elements(value)
            is JSONObject -> when {
                value.has("conversations") -> Wire.list(value, "conversations")
                value.has("sessions") -> Wire.list(value, "sessions")
                value.has("chat_sessions") -> Wire.list(value, "chat_sessions")
                value.has("messages") -> listOf(value)
                else -> Wire.fail("import_unsupported")
            }
            else -> Wire.fail("import_unsupported")
        }
        if (list.size > 65_535) Wire.fail("import_limit")
        return list.flatMap { raw ->
            val s = Wire.obj(raw)
            val messages = Wire.list(s, "messages")
            if (!s.has("messages")) Wire.fail("import_unsupported")
            when {
                s.has("inserted_at") || messages.any { Wire.obj(it).has("fragments") } -> deepSession(s, warnings)
                s.has("isPinned") || s.has("draftAttachments") || messages.any { Wire.obj(it).has("failureReason") || Wire.obj(it).has("createdAt") } -> listOf(ios(s, warnings))
                else -> listOf(flat(s, warnings))
            }
        }
    }

    private fun portable(sessions: List<ChatSession>) = sessions.map { s ->
        s.copy(messages = s.messages.map { m -> m.copy(attachments = m.attachments.map { a ->
            a.copy(localPath = "", missing = a.missing || a.localPath.isNotEmpty() || (!a.localOnly && a.text.isEmpty()))
        }) })
    }
    private fun ios(s: JSONObject, warnings: MutableSet<String>): ChatSession {
        warnings.add("iOS 归档已转换；不会读取原设备路径或联网取图，额外消息元数据仅存本机。")
        val id = requiredID(s)
        val messages = Wire.list(s, "messages").mapIndexed { index, raw ->
            val m = Wire.obj(raw)
            val role = role(m)
            val rawStatus = Wire.string(m, "status", "complete")
            val (status, failure) = status(rawStatus, Wire.string(m, "failureReason"))
            ChatMessage(if (m.has("id")) requiredID(m) else stable("ios-msg|$id|$index"), role,
                Wire.string(m, "content"), Wire.string(m, "reasoning"), iosDate(m.opt("createdAt")), status, failure,
                Wire.list(m, "attachments").mapIndexed { aIndex, value ->
                    val a = Wire.obj(value)
                    Attachment(if (a.has("id")) requiredID(a) else stable("ios-file|$id|$index|$aIndex"),
                        Wire.string(a, "name", "附件"), safeMime(Wire.string(a, "mime", Wire.string(a, "type"))),
                        text = Wire.string(a, "text", Wire.string(a, "extractedText")),
                        missing = Wire.bool(a, "missing", true), localOnly = Wire.bool(a, "localOnly", false))
                }.let { files ->
                    if (files.any { it.localOnly && it.mime == "application/json" }) files else files + metadata(m, "ios|$id|$index")
                }, sources(m, warnings), ArchiveCodec.readVote(m),
                reasoningMillis(m))
        }
        Wire.unique(messages.map { it.id })
        return ChatSession(id, Wire.string(s, "title", "新对话"), messages,
            iosDate(s.opt("updatedAt")), Wire.string(s, "draft"), Wire.bool(s, "isPinned", Wire.bool(s, "pinned", false)),
            ArchiveCodec.readCompaction(s))
    }

    private fun flat(s: JSONObject, warnings: MutableSet<String>): ChatSession {
        val sourceID = optionalID(s) ?: digest(s.toString())
        val id = stable("flat-chat|$sourceID")
        val messages = Wire.list(s, "messages").mapIndexedNotNull { index, raw ->
            val m = Wire.obj(raw)
            val rawRole = Wire.string(m, "role").lowercase(Locale.ROOT)
            if (rawRole !in setOf("user", "assistant")) {
                warnings.add("未知角色、系统及工具消息已排除，不作为 AI 上下文。")
                null
            } else {
                val content = if (m.has("content")) m.get("content") as? String ?: Wire.fail("import_unsupported") else Wire.string(m, "text")
                val (state, failure) = status(Wire.string(m, "status", "done"), Wire.string(m, "failure"))
                val a = Wire.list(m, "attachments").mapIndexed { aIndex, rawAttachment ->
                    val attachment = Wire.obj(rawAttachment)
                    Attachment(stable("flat-file|$sourceID|$index|$aIndex"), Wire.string(attachment, "name", "附件"),
                        safeMime(Wire.string(attachment, "mime")), text = Wire.string(attachment, "text"), missing = true)
                }
                if (a.isNotEmpty()) warnings.add("附件原件不可用，已保留文字和缺失标记。")
                ChatMessage(stable("flat-msg|$sourceID|${optionalID(m) ?: index}"), rawRole, content,
                    Wire.string(m, "reasoning", Wire.string(m, "reasoning_content")), genericDate(m.opt("created_at") ?: m.opt("timestamp")),
                    state, failure, a, sources(m, warnings))
            }
        }
        Wire.unique(messages.map { it.id })
        return ChatSession(id, Wire.string(s, "title", "导入对话"), messages,
            genericDate(s.opt("updated_at") ?: s.opt("update_time")), pinned = Wire.bool(s, "pinned", false))
    }

    private fun official(zip: SafeImportZip, warnings: MutableSet<String>, originals: MutableMap<String, ImportOriginal>): List<ChatSession> {
        fun data(path: String) = zip.files[path] ?: Wire.fail("import_unsupported")
        val manifest = Wire.obj(Wire.parse(data("manifest.json"), SafeImportZip.MAX_ENTRY))
        if (Wire.long(manifest, "export_format_version", 0) != 3L) Wire.fail("import_unsupported")
        val index = Wire.parse(data("chat_session_index.json"), SafeImportZip.MAX_ENTRY) as? JSONArray ?: Wire.fail("import_unsupported")
        val raw = linkedMapOf<String, JSONObject>()
        for ((path, bytes) in zip.files) {
            when {
                path in setOf("manifest.json", "chat_session_index.json", "user.json") -> Unit // Never import account metadata.
                path.matches(Regex("chat_sessions/[^/]+\\.json")) -> {
                    val s = Wire.obj(Wire.parse(bytes, SafeImportZip.MAX_ENTRY))
                    val id = requiredID(s)
                    if (path != "chat_sessions/$id.json" || raw.put(id, s) != null) Wire.fail("import_invalid")
                }
                path.matches(Regex("chat_sessions/[^/]+_files/.+")) -> Unit // Only exact export_path references are retained below.
                else -> Wire.fail("import_unsupported")
            }
        }
        if (index.length() != raw.size) Wire.fail("import_invalid")
        val seen = HashSet<String>()
        var totalMessages = 0L
        val result = mutableListOf<ChatSession>()
        for (item in elements(index)) {
            val entry = Wire.obj(item)
            val id = requiredID(entry)
            if (!seen.add(id)) Wire.fail("import_invalid")
            val s = raw[id] ?: Wire.fail("import_invalid")
            if (entry.has("message_count") && Wire.long(entry, "message_count", -1) != Wire.list(s, "messages").size.toLong()) Wire.fail("import_invalid")
            if (isoDate(entry.opt("inserted_at")) != isoDate(s.opt("inserted_at"))) Wire.fail("import_invalid")
            if (s.has("updated_at") && isoDate(entry.opt("updated_at")) != isoDate(s.opt("updated_at"))) Wire.fail("import_invalid")
            val normalized = JSONObject(s.toString()).put("updated_at", entry.get("updated_at"))
                .put("pinned", Wire.bool(entry, "pinned", Wire.bool(s, "pinned", false)))
            val branches = deepSession(normalized, warnings, zip, originals)
            totalMessages += branches.sumOf { it.messages.size.toLong() }
            if (result.size + branches.size > 65_535 || totalMessages > 1_000_000) Wire.fail("import_limit")
            result.addAll(branches)
        }
        return result
    }

    private data class Node(val parent: Long?, val message: ChatMessage)
    private fun deepSession(s: JSONObject, warnings: MutableSet<String>, zip: SafeImportZip? = null,
        originals: MutableMap<String, ImportOriginal> = linkedMapOf()): List<ChatSession> {
        val id = requiredID(s)
        val raw = Wire.list(s, "messages")
        if (raw.size > 5000) Wire.fail("import_limit")
        val title = Wire.string(s, "title", "新对话").ifEmpty { "新对话" }
        val updated = if (s.has("updated_at")) isoDate(s.opt("updated_at")) else isoDate(s.opt("inserted_at"))
        val pinned = Wire.bool(s, "pinned", false)
        val nodes = linkedMapOf<Long, Node>()
        val hasChildren = HashSet<Long>()
        for (value in raw) {
            val m = Wire.obj(value)
            val nodeID = Wire.integer(m.get("id"))
            if (nodeID < 0 || nodes.containsKey(nodeID)) Wire.fail("import_invalid")
            val r = role(m)
            if (!m.has("parent_id")) Wire.fail("import_invalid")
            val parent = if (m.isNull("parent_id")) null else Wire.integer(m.get("parent_id"))
            if (parent != null) {
                if (parent < 0 || parent >= nodeID || nodes[parent]?.message?.role == r || !nodes.containsKey(parent)) Wire.fail("import_invalid")
                hasChildren.add(parent)
            } else if (r != "user") Wire.fail("import_invalid")
            if (!m.has("fragments")) Wire.fail("import_invalid")
            val content = StringBuilder()
            val thinking = StringBuilder()
            val attachments = mutableListOf<Attachment>()
            for ((index, fragment) in Wire.list(m, "fragments").withIndex()) {
                val f = Wire.obj(fragment)
                val type = Wire.string(f, "type")
                when (type) {
                    "REQUEST", "RESPONSE", "THINK" -> {
                        if ((type == "REQUEST" && r != "user") || (type != "REQUEST" && r != "assistant")) Wire.fail("import_invalid")
                        if (!f.has("content") || f.isNull("content")) Wire.fail("import_invalid")
                        val text = Wire.string(f, "content")
                        if (type == "THINK") thinking.append(text) else content.append(text)
                    }
                    "FILE", "IMAGE" -> {
                        ImportMedia.references(f, id).forEachIndexed { refIndex, ref ->
                            val attachmentID = stable("file|$id|$nodeID|$index" + if (refIndex == 0) "" else "|$refIndex")
                            val mime = safeMime(ref.mime)
                            if (ref.path != null && zip?.hasOriginal(ref.path) == true) {
                                originals[attachmentID] = ImportOriginal(attachmentID, ref.name, mime) {
                                    zip?.original(ref.path ?: "") ?: Wire.fail("import_zip")
                                }
                            } else warnings.add("部分附件原件缺失；已标记，不会访问外部链接或猜测文件路径。")
                            attachments.add(Attachment(attachmentID, ref.name, mime, missing = true))
                        }
                    }
                    else -> warnings.add("工具、风险、模板及未知片段已保存为仅本机 JSON 附件，不作为 AI 输入。")
                }
            }
            attachments.addAll(metadata(m, "deep|$id|$nodeID"))
            val rawStatus = Wire.string(m, "status")
            if (rawStatus.isEmpty()) Wire.fail("import_invalid")
            val (state, failure) = status(rawStatus)
            nodes[nodeID] = Node(parent, ChatMessage(stable("msg||$id|$nodeID"), r, content.toString(), thinking.toString(),
                isoDate(m.opt("inserted_at")), state, failure, attachments, vote = ArchiveCodec.readVote(m),
                reasoningMillis = reasoningMillis(m)))
        }
        if (nodes.isEmpty()) return listOf(ChatSession(stable("chat||$id|empty"), title, updatedAt = updated, pinned = pinned))
        val current = if (!s.has("current_message_id") || s.isNull("current_message_id")) nodes.keys.max()
            else Wire.integer(s.get("current_message_id")).also { if (!nodes.containsKey(it)) Wire.fail("import_invalid") }
        val endpoints = listOf(current) + nodes.keys.filter { it != current && it !in hasChildren }.sorted()
        if (endpoints.size > 256) Wire.fail("import_limit")
        fun path(endpoint: Long): List<ChatMessage> {
            val result = mutableListOf<ChatMessage>()
            var next: Long? = endpoint
            val visited = HashSet<Long>()
            while (next != null) {
                if (!visited.add(next) || result.size > 50_000) Wire.fail("import_limit")
                val node = nodes[next] ?: Wire.fail("import_invalid")
                result.add(node.message)
                next = node.parent
            }
            return result.asReversed()
        }
        // One source chat stays one local conversation, no matter how long it is.
        // Prefer the saved current path; otherwise use the longest leaf path. Other
        // historical edit branches are not turned into separate chat records.
        val chosen = if (s.has("current_message_id") && !s.isNull("current_message_id")) {
            path(current)
        } else {
            endpoints.map { it to path(it) }.maxByOrNull { it.second.size }!!.second
        }
        if (endpoints.size > 1) warnings.add("该聊天含 ${endpoints.size - 1} 个历史编辑分支，已按主线导入为一个会话；分支内容未展开。")
        return listOf(ChatSession(stable("chat||$id"), title.take(100), chosen, updated, pinned = pinned))
    }

    private fun metadata(m: JSONObject, source: String): List<Attachment> = listOf(Attachment(
        stable("metadata|$source"), "导入消息元数据.json", "application/json", text = m.toString(), localOnly = true))

    private fun reasoningMillis(m: JSONObject): Long = Wire.long(m, "reasoningMillis", 0).also {
        if (it < 0) Wire.fail("import_invalid")
    }

    private fun role(m: JSONObject): String = Wire.string(m, "role").lowercase(Locale.ROOT).also {
        if (it !in setOf("user", "assistant")) Wire.fail("archive_role")
    }
    private fun status(raw: String, failure: String = ""): Pair<String, String> = when (raw.uppercase(Locale.ROOT)) {
        "DONE", "COMPLETE", "FINISHED" -> "done" to ""
        "STREAMING", "WIP", "INCOMPLETE" -> "failed" to ArchiveCodec.INTERRUPTED
        "CONTENT_FILTER" -> "failed" to "回复被服务商中止"
        "CONTEXT_LENGTH_EXCEEDED" -> "failed" to "超出模型上下文"
        "TIMEOUT" -> "failed" to "响应超时"
        else -> "failed" to when (failure) {
            "cancelled" -> "已停止"
            "outputLimit" -> "已达输出上限"
            "filtered" -> "回复被服务商中止"
            "timedOut" -> "响应超时"
            "contextLimit" -> "超出模型上下文"
            "interrupted", "backgroundExpired" -> ArchiveCodec.INTERRUPTED
            "authentication", "serverAuthentication", "providerAuthentication" -> "请求授权未通过"
            else -> "导入的回复未完成"
        }
    }
    private fun requiredID(o: JSONObject): String = optionalID(o) ?: Wire.fail("import_invalid")
    private fun optionalID(o: JSONObject): String? {
        if (!o.has("id") || o.isNull("id")) return null
        val value = o.get("id")
        val text = if (value is String) value else Wire.integer(value).toString()
        if (text.isBlank() || text.length > 512 || text.any { it.code < 32 }) Wire.fail("import_invalid")
        return if (text.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))) text.lowercase(Locale.ROOT) else text
    }
    private fun sources(m: JSONObject, warnings: MutableSet<String>): List<WebSource> = Wire.list(m, "sources").also {
        if (it.size > 256) Wire.fail("import_limit")
    }.mapNotNull { value ->
        val s = Wire.obj(value)
        val url = Wire.string(s, "url")
        if (Wire.safeLink(url)) WebSource(Wire.string(s, "title"), url) else {
            warnings.add("不安全的引用链接已排除。")
            null
        }
    }
    private fun safeMime(raw: String): String = if (raw.lowercase(Locale.ROOT) in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "text/plain", "text/markdown", "text/csv", "application/json", "application/pdf")) raw.lowercase(Locale.ROOT) else "application/octet-stream"
    private fun elements(a: JSONArray): List<Any> = (0 until a.length()).map { a.get(it) }
    private fun isoDate(value: Any?): Long {
        val text = value as? String ?: Wire.fail("import_invalid")
        if (!text.endsWith("Z")) Wire.fail("import_invalid")
        return Instant.parse(text).toEpochMilli()
    }
    private fun iosDate(value: Any?): Long = when {
        value == null || value == JSONObject.NULL -> 0
        value is String -> Instant.parse(value).toEpochMilli()
        value is Number -> BigDecimal(value.toString()).multiply(BigDecimal(1000)).add(BigDecimal(978307200000L)).toBigInteger().toString().toLongOrNull() ?: Wire.fail("import_invalid")
        else -> Wire.fail("import_invalid")
    }
    private fun genericDate(value: Any?): Long = when {
        value == null || value == JSONObject.NULL -> 0
        value is String && value.contains('T') -> Instant.parse(value).toEpochMilli()
        else -> {
            val n = Wire.integer(value!!)
            if (n in -100000000000L..100000000000L) Math.multiplyExact(n, 1000L) else n
        }
    }
    // Match the public iOS v3 stableUUID algorithm, including the empty account namespace.
    private fun stable(source: String): String {
        val b = MessageDigest.getInstance("SHA-256").digest(("AmoreChat:DeepSeek:v3:" + source).toByteArray(Charsets.UTF_8)).copyOf(16)
        b[6] = ((b[6].toInt() and 15) or 0x50).toByte()
        b[8] = ((b[8].toInt() and 63) or 0x80).toByte()
        val buffer = ByteBuffer.wrap(b)
        return UUID(buffer.long, buffer.long).toString()
    }
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
}

