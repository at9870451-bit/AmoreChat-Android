package app.amorechat.android

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

/** Optional, explicit per-turn section. Default is the entire text, not a byte quota. */
internal data class ZipSection(val number: Long, val of: Long) {
    companion object {
        fun parse(question: String): ZipSection? {
            val line = question.lineSequence().firstOrNull()?.trim() ?: return null
            if (!line.startsWith("@zip ")) return null
            val m = Regex("@zip\\s+(\\d+)/(\\d+)").matchEntire(line)
            val i = m?.groupValues?.get(1)?.toLongOrNull() ?: throw AppFailure("attachment", "ZIP 分段格式为 @zip 序号/总段数。")
            val n = m.groupValues[2].toLongOrNull() ?: throw AppFailure("attachment", "ZIP 分段总数无效。")
            if (n <= 0 || i !in 1..n) throw AppFailure("attachment", "ZIP 分段格式为 @zip 序号/总段数，例如 @zip 2/4。")
            return ZipSection(i, n)
        }
    }
}

private data class ZipSlot(val token: String, val file: File, val section: ZipSection?) {
    fun emit(sink: BufferedSink?, job: Job?): Long {
        var emitted = 0L
        RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            fun boundary(k: Long, n: Long): Long {
                var p = (length / n) * k + minOf(k, length % n)
                input.seek(p)
                while (p < length) { if ((input.read() and 0xc0) != 0x80) break; p++ }
                return p
            }
            val start = section?.let { boundary(it.number - 1, it.of) } ?: 0L
            val end = section?.let { boundary(it.number, it.of) } ?: length
            input.seek(start); var left = end - start
            val buf = ByteArray(64 * 1024)
            while (left > 0) {
                job?.ensureActive()
                val got = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                if (got < 1) throw IOException("ZIP 文本读取中断")
                // fix38：整块 JSON 转义下沉 amore_core C++（线格式逐字节不变），
                // 失败回退原逐字节循环。
                val escapedChunk = AmoreCore.jsonEscape(buf, 0, got)
                if (escapedChunk != null) {
                    sink?.write(escapedChunk)
                    emitted = Math.addExact(emitted, escapedChunk.size.toLong())
                    left -= got
                    continue
                }
                var run = 0
                for (i in 0 until got) {
                    val b = buf[i].toInt() and 255
                    if (b >= 32 && b != 34 && b != 92) continue
                    if (i > run) sink?.write(buf, run, i - run)
                    val escaped = when (b) { 34 -> "\\\""; 92 -> "\\\\"; 10 -> "\\n"; 13 -> "\\r"; 9 -> "\\t"; else -> "\\u00" + b.toString(16).padStart(2, '0') }
                    sink?.writeUtf8(escaped); emitted = Math.addExact(emitted, escaped.length.toLong() - 1); run = i + 1
                }
                if (got > run) sink?.write(buf, run, got - run)
                emitted = Math.addExact(emitted, got.toLong()); left -= got
            }
        }
        return emitted
    }
}

/** Keeps model flags/role coalescing from the existing encoder. ZIP bytes are never encoded or uploaded;
 * the random placeholders are spliced only at their unique JSON-string positions. */
internal suspend fun wireChatBody(request: ChatRequest, media: File, persona: String,
                                  miniAppInstruction: String = ""): RequestBody {
    val key = "__amore_zip_${UUID.randomUUID()}_"
    val slots = mutableMapOf<String, ZipSlot>(); val job = currentCoroutineContext()[Job]
    val json = chatBody(request, media, persona, miniAppInstruction = miniAppInstruction) { file, section ->
        val token = "$key${slots.size}__"; slots[token] = ZipSlot(token, file, section); token
    }.toString()
    val mime = "application/json; charset=utf-8".toMediaType()
    if (slots.isEmpty()) return json.toRequestBody(mime)
    val matches = Regex("${Regex.escape(key)}[0-9]+__").findAll(json).toList()
    check(matches.map { it.value }.toSet() == slots.keys && matches.size == slots.size)
    val length = matches.fold(json.toByteArray(Charsets.UTF_8).size.toLong()) { n, m ->
        Math.addExact(n - m.value.length, slots.getValue(m.value).emit(null, job))
    }
    return object : RequestBody() {
        override fun contentType() = mime
        override fun contentLength() = length
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            var i = 0
            for (m in matches) {
                job?.ensureActive(); sink.writeUtf8(json, i, m.range.first)
                slots.getValue(m.value).emit(sink, job); i = m.range.last + 1
            }
            sink.writeUtf8(json, i, json.length)
        }
    }
}
