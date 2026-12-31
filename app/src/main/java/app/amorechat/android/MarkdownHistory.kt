package app.amorechat.android

import java.util.Locale

internal object MarkdownHistory {
    fun matches(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("md", "markdown")
    private val lines = Regex("[^\\r\\n]*(?:\\r\\n|\\n|\\r|$)")
    private val marker = Regex("^(?:#{1,6}\\s+)?(?:\\*\\*|__)?(user|human|you|用户|我|提问|问题|assistant|ai|chatgpt|deepseek|助手|回答)(?:[:：]?(?:\\*\\*|__)[:：]?|[:：]|(?=\\s*$))\\s*(.*)$", RegexOption.IGNORE_CASE)

    fun session(source: String, filename: String, id: String, messageId: (Int) -> String): ChatSession {
        // fix39：导入切分下沉 C++，失败回退原实现。
        AmoreCoreJson.markdownImport(source, filename)?.let { root ->
            if (root.has("error")) Wire.fail("import_unsupported")
            val turns = root.getJSONArray("turns")
            val now = System.currentTimeMillis()
            return ChatSession(id, root.getString("title"),
                List(turns.length()) { n ->
                    val turn = turns.getJSONObject(n)
                    ChatMessage(id = messageId(n), role = turn.getString("role"),
                        content = turn.getString("content"), createdAt = now)
                }, updatedAt = now)
        }
        return sessionFallback(source, filename, id, messageId)
    }

    private fun sessionFallback(source: String, filename: String, id: String, messageId: (Int) -> String): ChatSession {
        val text = source.removePrefix("\uFEFF")
        if (text.isBlank() || '\u0000' in text) Wire.fail("import_unsupported")
        val turns = mutableListOf<Pair<String, String>>()
        var role: String? = null
        var title = filename.substringBeforeLast('.', filename).ifBlank { "Markdown 聊天记录" }
        val body = StringBuilder()
        fun finish() {
            val part = body.toString().trim('\r', '\n')
            if (part.isNotBlank()) {
                if (role == null && part.startsWith("# ") && part.none { it == '\r' || it == '\n' }) title = part.drop(2).trim()
                else turns.add((role ?: "user") to part)
            }
            body.setLength(0)
        }
        var fence = ' '; var fenceLength = 0
        for (match in lines.findAll(text)) {
            val line = match.value.trimEnd('\n', '\r'); val trimmed = line.trimStart(' ')
            val ending = match.value.substring(line.length)
            val first = trimmed.firstOrNull()
            if (line.length - trimmed.length < 4 && (first == '`' || first == '~')) {
                val run = trimmed.takeWhile { it == first }.length
                if (fenceLength == 0 && run >= 3) { fence = first; fenceLength = run }
                else if (first == fence && run >= fenceLength && trimmed.drop(run).isBlank()) fenceLength = 0
            } else if (fenceLength == 0 && line.length - trimmed.length < 4 &&
                (trimmed.startsWith('#') || trimmed.startsWith("**") || trimmed.startsWith("__") || ':' in trimmed || '：' in trimmed)) {
                val speaker = marker.matchEntire(trimmed)
                if (speaker != null) {
                    finish()
                    role = if (speaker.groupValues[1].lowercase(Locale.ROOT) in setOf("user", "human", "you", "用户", "我", "提问", "问题")) "user" else "assistant"
                    val inline = speaker.groupValues[2]
                    if (inline.isNotEmpty()) body.append(inline).append(ending)
                    continue
                }
            }
            body.append(match.value)
        }
        if (role == null) turns.add("user" to text) else finish()
        if (turns.isEmpty()) Wire.fail("import_unsupported")
        val now = System.currentTimeMillis()
        return ChatSession(id, title.take(100), turns.mapIndexed { n, (who, content) ->
            ChatMessage(id = messageId(n), role = who, content = content, createdAt = now)
        }, updatedAt = now)
    }
}
