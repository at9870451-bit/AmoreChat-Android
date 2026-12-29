package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID

/** A plan never fetches a URL or adopts an archive path. Original payloads stay lazy until staging. */
object ImportCodec {
    fun prepare(bytes: ByteArray, name: String, existing: List<ChatSession> = emptyList()): ImportPreview =
        plan(bytes, name, existing).preview

    internal fun plan(bytes: ByteArray, name: String, existing: List<ChatSession> = emptyList()): ImportPlan =
        planSource(name, existing, { bytes.inputStream() }, { SafeImportZip(bytes) }, null)

    internal fun planFile(file: File, name: String, existing: List<ChatSession> = emptyList()): ImportPlan =
        planSource(name, existing, { file.inputStream() }, { SafeImportZip.map(file) }, file.parentFile)

    private fun planSource(name: String, existing: List<ChatSession>, open: () -> InputStream,
                           openZip: () -> SafeImportZip, tempDir: File?): ImportPlan = Wire.safe("import_invalid") {
        val warnings = linkedSetOf<String>()
        val originals = linkedMapOf<String, ImportOriginal>()
        val zipSignature = open().use { input ->
            if (input.read() != 0x50 || input.read() != 0x4b) false
            else when (input.read()) { 3 -> input.read() == 4; 5 -> input.read() == 6; 6 -> input.read() == 6; 7 -> input.read() == 8; else -> false }
        }
        val sessions = when {
            zipSignature || name.endsWith(".zip", ignoreCase = true) -> {
                val zip = openZip()
                if ("manifest.json" in zip.paths || "chat_session_index.json" in zip.paths) {
                    official(zip, warnings, originals, tempDir)
                } else {
                    val candidates = zip.paths.filter(::conversationsPath)
                    if (candidates.isEmpty()) Wire.fail("import_attachment_zip")
                    val path = candidates.singleOrNull() ?: Wire.fail("import_invalid")
                    warnings.add("压缩包中的附件原件未提取；不会抓取外部链接。")
                    json(zipJson(zip, path, tempDir), warnings)
                }
            }
            MarkdownHistory.matches(name) -> {
                val hash = MessageDigest.getInstance("SHA-256")
                val text = open().use { Wire.reader(DigestInputStream(it, hash)).readText() }
                val id = stable("md-import|${hex(hash.digest())}")
                warnings.add("Markdown 聊天记录已解析；没有发言标题的文档将按一条用户消息保留全文。")
                listOf(MarkdownHistory.session(text, name, id) { index -> stable("md-msg|$id|$index") })
            }
            else -> open().use { json(Wire.parse(Wire.reader(it)), warnings) }
        }
        finish(sessions, warnings, originals, existing)
    }

    private fun conversationsPath(path: String) = path == "conversations.json" || path.endsWith("/conversations.json")

    // copyTo verifies expanded size and CRC. Never allocate from an untrusted JSON member size.
    // Only the single metadata member currently being parsed is staged; originals are not opened here.
    private fun zipJson(zip: SafeImportZip, path: String, tempDir: File?): Any {
        if (path !in zip.paths) Wire.fail("import_unsupported")
        val member = File.createTempFile("amore-history-", ".part", tempDir)
        try {
            member.outputStream().buffered().use { zip.copyTo(path, it) }
            return member.inputStream().use { Wire.parse(Wire.reader(it)) }
        } finally { member.delete() }
    }

    private fun finish(sessions: List<ChatSession>, warnings: MutableSet<String>,
                       originals: Map<String, ImportOriginal>, existing: List<ChatSession>): ImportPlan {
        // 导回兼容：同 ID 且内容一致才算重复跳过；同 ID 但内容不同（本机改过/删过消息）
        // 换新 ID 作为副本导入，不再整段丢弃导致“导出文件导不回去”。
        fun fingerprint(s: ChatSession) = s.messages.joinToString("|") { "${it.id}:${it.role}:${it.content.hashCode()}" }
        val known = existing.associateBy { it.id.lowercase(Locale.ROOT) }.toMutableMap()
        var duplicates = 0
        val result = sessions.mapNotNull { s ->
            val key = s.id.lowercase(Locale.ROOT)
            val clash = known[key]
            when {
                clash == null -> { known[key] = s; s }
                fingerprint(clash) == fingerprint(s) -> { duplicates++; null }
                else -> {
                    var n = 1
                    var copy = s.copy(id = stable("reimport|${s.id}|${fingerprint(s).hashCode()}"),
                        title = if (s.title.endsWith("（导入）")) s.title else s.title + "（导入）")
                    while (known.containsKey(copy.id.lowercase(Locale.ROOT)) &&
                        fingerprint(known.getValue(copy.id.lowercase(Locale.ROOT))) != fingerprint(copy)) {
                        n++; copy = copy.copy(id = stable("reimport|${s.id}|${fingerprint(s).hashCode()}|$n"))
                    }
                    if (known.containsKey(copy.id.lowercase(Locale.ROOT))) { duplicates++; null }
                    else { known[copy.id.lowercase(Locale.ROOT)] = copy
                        warnings.add("与本机同名会话内容不同，已作为副本导入，未覆盖原对话。"); copy }
                }
            }
        }
        val retained = result.asSequence().flatMap { it.messages.asSequence() }
            .flatMap { it.attachments.asSequence() }.mapNotNull { originals[it.id] }.distinctBy { it.attachmentId }.toList()
        return ImportPlan(ImportPreview(result, duplicates, warnings.toList()), retained)
    }

    private fun json(value: Any, warnings: MutableSet<String>): List<ChatSession> {
        val root = value as? JSONObject
        if (root != null && root.has("format")) {
            if (Wire.string(root, "format") != ArchiveCodec.FORMAT) Wire.fail("import_unsupported")
            val archive = ArchiveCodec.decode(root)
            warnings.add("仅重建会话；模型配置、账号和头像不导入，附件只有文字及缺失标记。")
            return portable(archive.sessions)
        }
        val list = when (value) {
            is JSONArray -> Wire.items(value)
            is JSONObject -> when {
                value.has("conversations") -> Wire.list(value, "conversations")
                value.has("sessions") -> Wire.list(value, "sessions")
                value.has("chat_sessions") -> Wire.list(value, "chat_sessions")
                value.has("messages") -> listOf(value)
                else -> Wire.fail("import_unsupported")
            }
            else -> Wire.fail("import_unsupported")
        }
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

    private fun portable(sessions: List<ChatSession>): List<ChatSession> {
        fun detached(a: Attachment) = a.copy(localPath = "", missing = a.missing || a.localPath.isNotEmpty() || (!a.localOnly && a.text.isEmpty()))
        return sessions.map { s -> s.copy(draftAttachments = s.draftAttachments.map(::detached),
            messages = s.messages.map { m -> m.copy(attachments = m.attachments.map(::detached),
                otherReplyVersions = m.otherReplyVersions.map { v -> v.copy(attachments = v.attachments.map(::detached)) }) }) }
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

    private val sessionPath = Regex("chat_sessions/[^/]+\\.json")
    private fun official(zip: SafeImportZip, warnings: MutableSet<String>, originals: MutableMap<String, ImportOriginal>,
                         tempDir: File?): List<ChatSession> {
        fun data(path: String) = zipJson(zip, path, tempDir)
        val manifest = Wire.obj(data("manifest.json"))
        if (Wire.long(manifest, "export_format_version", 0) != 3L) Wire.fail("import_unsupported")
        val index = data("chat_session_index.json") as? JSONArray ?: Wire.fail("import_unsupported")
        val remaining = HashSet<String>()
        for (path in zip.paths) {
            when {
                path == "manifest.json" || path == "chat_session_index.json" || path == "user.json" -> Unit
                sessionPath.matches(path) -> remaining.add(path)
                zip.hasOriginal(path) || conversationsPath(path) -> Unit // No account reads or alternate-history fallback.
                else -> Wire.fail("import_unsupported")
            }
        }
        if (index.length() != remaining.size) Wire.fail("import_invalid")
        val result = mutableListOf<ChatSession>()
        for (item in Wire.items(index)) {
            val entry = Wire.obj(item)
            val id = requiredID(entry)
            val path = "chat_sessions/$id.json"
            if (!remaining.remove(path)) Wire.fail("import_invalid")
            val s = Wire.obj(data(path))
            if (requiredID(s) != id || !s.has("messages")) Wire.fail("import_invalid")
            if (entry.has("message_count") && Wire.long(entry, "message_count", -1) != Wire.list(s, "messages").size.toLong()) Wire.fail("import_invalid")
            if (isoDate(entry.opt("inserted_at")) != isoDate(s.opt("inserted_at"))) Wire.fail("import_invalid")
            if (s.has("updated_at") && isoDate(entry.opt("updated_at")) != isoDate(s.opt("updated_at"))) Wire.fail("import_invalid")
            s.put("updated_at", entry.get("updated_at")).put("pinned", Wire.bool(entry, "pinned", Wire.bool(s, "pinned", false)))
            result.addAll(deepSession(s, warnings, zip, originals))
        }
        return result
    }

    private data class Node(val parent: Long?, val message: ChatMessage, val depth: Int)
    private fun deepSession(s: JSONObject, warnings: MutableSet<String>, zip: SafeImportZip? = null,
        originals: MutableMap<String, ImportOriginal> = linkedMapOf()): List<ChatSession> {
        val id = requiredID(s)
        if (!s.has("messages")) Wire.fail("import_invalid")
        val raw = Wire.list(s, "messages")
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
            val ancestor = parent?.let { nodes[it] ?: Wire.fail("import_invalid") }
            if (parent != null) {
                if (parent < 0 || parent >= nodeID || ancestor?.message?.role == r) Wire.fail("import_invalid")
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
                            val path = ref.path
                            if (path != null && zip != null && zip.hasOriginal(path)) {
                                originals[attachmentID] = ImportOriginal(attachmentID, ref.name, mime) { output -> zip.copyTo(path, output) }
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
                reasoningMillis = reasoningMillis(m)), (ancestor?.depth ?: 0) + 1)
        }
        if (nodes.isEmpty()) return listOf(ChatSession(stable("chat||$id|empty"), title, updatedAt = updated, pinned = pinned))
        val explicit = if (s.isNull("current_message_id")) null else Wire.integer(s.get("current_message_id"))
        val current = explicit ?: nodes.keys.max()
        if (current !in nodes) Wire.fail("import_invalid")
        var chosen = current
        var depth = nodes.getValue(current).depth
        var endpoints = 1
        for ((key, node) in nodes) {
            if (key == current || key in hasChildren) continue
            endpoints++
            // Same tie-break as the former sorted endpoint list (current first, then lowest ID).
            if (explicit == null && (node.depth > depth || node.depth == depth && chosen != current && key < chosen)) {
                chosen = key; depth = node.depth
            }
        }
        if (endpoints > 1) warnings.add("该聊天含 ${endpoints - 1} 个历史编辑分支，已按主线导入为一个会话；分支内容未展开。")
        val messages = ArrayList<ChatMessage>(depth)
        var next: Long? = chosen
        while (next != null) {
            val node = nodes.getValue(next) // Parent ID strictly decreases and was seen before insertion.
            messages.add(node.message); next = node.parent
        }
        messages.reverse()
        return listOf(ChatSession(stable("chat||$id"), title.take(100), messages, updated, pinned = pinned))
    }

    private fun metadata(m: JSONObject, source: String): List<Attachment> = listOf(Attachment(
        stable("metadata|$source"), "导入消息元数据.json", "application/json", text = m.toString(), localOnly = true))

    private fun reasoningMillis(m: JSONObject): Long = Wire.long(m, "reasoningMillis", 0).also {
        if (it < 0) Wire.fail("import_invalid")
    }

    private fun role(m: JSONObject): String = Wire.string(m, "role").lowercase(Locale.ROOT).also {
        if (it !in setOf("user", "assistant", "system")) Wire.fail("archive_role")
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
    private fun sources(m: JSONObject, warnings: MutableSet<String>): List<WebSource> = Wire.list(m, "sources").mapNotNull { value ->
        val s = Wire.obj(value)
        val url = Wire.string(s, "url")
        if (Wire.safeLink(url)) WebSource(Wire.string(s, "title"), url) else {
            warnings.add("不安全的引用链接已排除。")
            null
        }
    }
    private fun safeMime(raw: String): String = if (raw.lowercase(Locale.ROOT) in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "text/plain", "text/markdown", "text/csv", "application/json", "application/pdf")) raw.lowercase(Locale.ROOT) else "application/octet-stream"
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
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

    private fun digest(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        var start = 0
        while (start < text.length) {
            var end = start + minOf(8192, text.length - start)
            if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
            md.update(text.substring(start, end).toByteArray(Charsets.UTF_8)); start = end
        }
        return hex(md.digest())
    }
}
