package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.StandardOpenOption
import java.text.Normalizer
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * ZIP32 stored/deflate subset. A picked archive is memory-mapped, so a 1 GiB
 * history does not become a 1 GiB heap ByteArray. JSON entries are decoded to
 * heap for parsing; attachment originals stay mapped until Storage asks for them.
 */
internal class SafeImportZip private constructor(private val b: ByteBuffer) {
    constructor(bytes: ByteArray) : this(ByteBuffer.wrap(bytes))

    companion object {
        const val MAX_BYTES = 1024 * 1024 * 1024
        const val MAX_ENTRY = 1_024 * 1024 * 1024
        const val MAX_EXPANDED = 4_000_000_000L
        const val MAX_ENTRIES = 65_535

        fun map(file: File): SafeImportZip {
            if (file.length() !in 22..MAX_BYTES.toLong()) Wire.fail("import_limit")
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
                return SafeImportZip(mapped)
            }
        }
    }

    private data class Entry(val path: String, val name: ByteArray, val flags: Int, val method: Int,
        val crc: Long, val compressed: Int, val expanded: Int, val offset: Int, var start: Int = 0)
    val files: Map<String, ByteArray>
    private val originals: Map<String, Entry>
    fun hasOriginal(path: String): Boolean = originals.containsKey(path)
    fun original(path: String): ByteArray? {
        val entry = originals[path] ?: return null
        if (entry.expanded > MAX_ENTRY) Wire.fail("import_limit")
        return decode(entry, true)
    }

    private fun bad(): Nothing = Wire.fail("import_zip")
    private fun u16(p: Int): Int {
        if (p < 0 || p > b.capacity() - 2) bad()
        return (b.get(p).toInt() and 255) or ((b.get(p + 1).toInt() and 255) shl 8)
    }
    private fun u32(p: Int): Long = u16(p).toLong() or (u16(p + 2).toLong() shl 16)
    private fun size(p: Int, max: Int): Int = u32(p).also { if (it > max) bad() }.toInt()
    private fun slice(start: Int, end: Int): ByteArray {
        if (start < 0 || end < start || end > b.capacity()) bad()
        val value = ByteArray(end - start)
        for (i in value.indices) value[i] = b.get(start + i)
        return value
    }

    init {
        val total = b.capacity()
        if (total !in 22..MAX_BYTES) bad()
        val end = (total - 22 downTo maxOf(0, total - 22 - 65_535)).firstOrNull {
            u32(it) == 0x06054b50L && it + 22 + u16(it + 20) == total
        } ?: bad()
        val count = u16(end + 10)
        if (count !in 1..MAX_ENTRIES || u16(end + 4) != 0 || u16(end + 6) != 0 || u16(end + 8) != count) bad()
        val centralSize = size(end + 12, end)
        val central = size(end + 16, end)
        if (centralSize != end - central) bad()
        var cursor = central
        var expanded = 0L
        val entries = mutableListOf<Entry>()
        val paths = HashSet<String>()
        repeat(count) {
            if (cursor > end - 46 || u32(cursor) != 0x02014b50L) bad()
            val flags = u16(cursor + 8)
            val method = u16(cursor + 10)
            if (flags and 0x080e.inv() != 0 || method !in setOf(0, 8) || u16(cursor + 34) != 0) bad()
            val compressed = size(cursor + 20, total)
            val length = size(cursor + 24, MAX_ENTRY)
            val offset = size(cursor + 42, central)
            expanded += length
            if (expanded > MAX_EXPANDED || offset >= central || (method == 0 && compressed != length)) bad()
            val nameSize = u16(cursor + 28)
            val extraSize = u16(cursor + 30)
            val commentSize = u16(cursor + 32)
            val next = cursor + 46 + nameSize + extraSize + commentSize
            if (nameSize !in 1..1024 || next > end) bad()
            val name = slice(cursor + 46, cursor + 46 + nameSize)
            if (flags and 0x800 == 0 && name.any { (it.toInt() and 255) > 127 }) bad()
            val path = Normalizer.normalize(String(name, StandardCharsets.UTF_8), Normalizer.Form.NFC)
            val parts = path.removeSuffix("/").split('/')
            if (path.startsWith('/') || path.any { it == '\\' || it == ':' || it == '%' || it.code < 32 || it.code == 127 || Character.getType(it) == Character.FORMAT.toInt() } ||
                parts.any { it.isEmpty() || it == "." || it == ".." || it.endsWith('.') || it.endsWith(' ') } ||
                !paths.add(path.removeSuffix("/").lowercase(Locale.ROOT))) bad()
            extra(cursor + 46 + nameSize, extraSize)
            val fileType = (u32(cursor + 38) ushr 16).toInt() and 0xf000
            if (fileType !in setOf(0, 0x8000, 0x4000) || (fileType == 0x4000 && !path.endsWith('/')) ||
                (path.endsWith('/') && (length != 0 || fileType == 0x8000))) bad()
            entries.add(Entry(path, name, flags, method, u32(cursor + 16), compressed, length, offset))
            cursor = next
        }
        if (cursor != end) bad()
        val filePaths = entries.filter { !it.path.endsWith('/') }.mapTo(HashSet()) { it.path.lowercase(Locale.ROOT) }
        for (e in entries) {
            val parts = e.path.removeSuffix("/").split('/')
            for (depth in 1 until parts.size) if (parts.take(depth).joinToString("/").lowercase(Locale.ROOT) in filePaths) bad()
        }
        entries.sortBy { it.offset }
        if (entries.first().offset != 0) bad() // No executable/self-extracting prefix.
        for ((index, e) in entries.withIndex()) {
            val boundary = if (index == entries.lastIndex) central else entries[index + 1].offset
            val p = e.offset
            if (p > boundary - 30 || u32(p) != 0x04034b50L || u16(p + 6) != e.flags || u16(p + 8) != e.method || u16(p + 26) != e.name.size) bad()
            val extras = u16(p + 28)
            val start = p + 30 + e.name.size + extras
            if (start > boundary || e.compressed > boundary - start || !slice(p + 30, p + 30 + e.name.size).contentEquals(e.name)) bad()
            extra(p + 30 + e.name.size, extras)
            e.start = start
            val finish = start + e.compressed
            if (e.flags and 8 == 0) {
                if (u32(p + 14) != e.crc || u32(p + 18) != e.compressed.toLong() || u32(p + 22) != e.expanded.toLong() || finish != boundary) bad()
            } else {
                if (boundary - finish < 12) bad()
                val marker = if (u32(finish) == 0x08074b50L) 4 else 0
                if (boundary - finish != marker + 12 || u32(finish + marker) != e.crc ||
                    u32(finish + marker + 4) != e.compressed.toLong() || u32(finish + marker + 8) != e.expanded.toLong()) bad()
            }
        }
        val result = linkedMapOf<String, ByteArray>()
        for (e in entries) {
            val keep = e.path != "user.json" && (e.path == "manifest.json" || e.path == "chat_session_index.json" ||
                e.path.endsWith("conversations.json") || e.path.matches(Regex("chat_sessions/[^/]+\\.json")))
            val data = decode(e, keep)
            if (!e.path.endsWith('/')) result[e.path] = data
        }
        files = result
        originals = entries.filter { it.path.matches(Regex("chat_sessions/[^/]+_files/.+")) && !it.path.endsWith('/') }
            .associateBy { it.path }
    }

    private fun extra(start: Int, count: Int) {
        if (start < 0 || count > b.capacity() - start) bad()
        var p = start
        while (p < start + count) {
            if (p > start + count - 4 || u16(p) == 1) bad() // ZIP64 rejected.
            p += 4 + u16(p + 2)
            if (p > start + count) bad()
        }
    }

    private fun decode(e: Entry, keep: Boolean): ByteArray {
        val crc = CRC32()
        val output = if (keep) ByteArrayOutputStream(minOf(e.expanded, 64 * 1024)) else null
        var count = 0
        fun emit(bytes: ByteArray, offset: Int, length: Int) {
            if (length > e.expanded - count) bad()
            count += length
            crc.update(bytes, offset, length)
            output?.write(bytes, offset, length)
        }
        if (e.method == 0) {
            var p = e.start
            val chunk = ByteArray(16 * 1024)
            while (p < e.start + e.compressed) {
                val n = minOf(chunk.size, e.start + e.compressed - p)
                for (i in 0 until n) chunk[i] = b.get(p + i)
                emit(chunk, 0, n)
                p += n
            }
        } else {
            val inflater = Inflater(true)
            try {
                val compressedBytes = ByteArray(e.compressed)
                for (i in compressedBytes.indices) compressedBytes[i] = b.get(e.start + i)
                inflater.setInput(compressedBytes)
                val buffer = ByteArray(16 * 1024)
                while (!inflater.finished()) {
                    val length = inflater.inflate(buffer)
                    if (length > 0) emit(buffer, 0, length)
                    else if (!inflater.finished()) bad()
                }
                if (inflater.remaining != 0) bad()
            } finally { inflater.end() }
        }
        if (count != e.expanded || crc.value != e.crc) bad()
        return output?.toByteArray() ?: ByteArray(0)
    }
}
