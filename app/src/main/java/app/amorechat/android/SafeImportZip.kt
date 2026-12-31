package app.amorechat.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Inflater

/** Single-disk STORE/DEFLATE archive. The caller owns the file for the lifetime of this index. */
internal class SafeImportZip private constructor(private val source: ArchiveSource, private val check: () -> Unit = {}) {
    private val entries = inspect(source, check)

    companion object {
        fun map(file: File, check: () -> Unit = {}): SafeImportZip = SafeImportZip(FileSource(file), check)
    }

    // No mmap, second archive-sized array or temporary file for an existing in-memory caller.
    constructor(bytes: ByteArray) : this(MemorySource(bytes))

    val paths: Set<String> get() = entries.keys
    fun hasOriginal(path: String): Boolean = path in entries && originalPath.matches(path)
    fun original(path: String): ByteArray? = if (hasOriginal(path)) read(path) else null

    /** Used by JSON parsers, and by the legacy original() adapter. */
    fun read(path: String): ByteArray {
        val entry = entries[path] ?: badZip()
        if (entry.size > Int.MAX_VALUE) Wire.fail("import_limit") // JVM array indexing.
        val output = object : ByteArrayOutputStream(entry.size.toInt()) { fun result(): ByteArray = buf }
        copyTo(path, output)
        return output.result()
    }

    /** Leaves the destination open. The caller can stage and commit the file after CRC verification. */
    fun copyTo(path: String, output: OutputStream) {
        val entry = entries[path] ?: badZip()
        // Both sources support seeking directly to a prevalidated payload; opening a new
        // ZipFile for every text member reparses a large central directory O(n²) times.
        source.open(entry.dataOffset).use { input -> PayloadReader(check).use { it.verify(input, entry, output) } }

    }
}

private sealed interface ArchiveSource {
    val length: Long
    fun open(offset: Long): InputStream
    fun block(offset: Long, size: Int): ByteArray = open(offset).use { input ->
        ByteArray(size).also(DataInputStream(input)::readFully)
    }
}

private class FileSource(val file: File) : ArchiveSource {
    override val length: Long get() = file.length()
    override fun open(offset: Long): InputStream {
        val input = file.inputStream()
        try {
            input.channel.position(offset)
            return input
        } catch (failure: Throwable) {
            input.close()
            throw failure
        }
    }
}

private class MemorySource(private val bytes: ByteArray) : ArchiveSource {
    override val length: Long get() = bytes.size.toLong()
    override fun open(offset: Long): InputStream {
        if (offset !in 0..length) badZip()
        return ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt())
    }
}

private const val BLOCK_SIZE = 64 * 1024
private const val UINT32 = 0xffff_ffffL
private const val UINT16 = 0xffffL
private val originalPath = Regex("chat_sessions/[^/]+_files/.+")
private fun badZip(): Nothing = Wire.fail("import_zip")

private class Member(
    val name: String, val path: String, val flags: Int, val method: Int, val crc: Long,
    val size: Long, val compressed: Long, val offset: Long
) {
    var dataOffset: Long = 0
}

private fun ByteArray.u16(i: Int): Int = (this[i].toInt() and 255) or ((this[i + 1].toInt() and 255) shl 8)
private fun ByteArray.u32(i: Int): Long = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
private fun ByteArray.u64(i: Int): Long {
    val high = u32(i + 4)
    if (high > Int.MAX_VALUE) badZip() // Unsigned ZIP64 value cannot be a JVM file offset/length.
    return u32(i) or (high shl 32)
}

private fun endOf(start: Long, length: Long, limit: Long): Long {
    if (start < 0 || start > limit || length < 0 || length > limit - start) badZip()
    return start + length
}

private data class Directory(val offset: Long, val size: Long, val count: Long)

private fun directory(source: ArchiveSource): Directory {
    val length = source.length
    if (length < 22) badZip()
    val tailSize = minOf(length, 22L + UINT16).toInt()
    val base = length - tailSize
    val tail = source.block(base, tailSize)
    val i = (tail.size - 22 downTo 0).firstOrNull {
        tail.u32(it) == 0x06054b50L && tail.u16(it + 20) == tail.size - it - 22
    } ?: badZip()
    val end = base + i
    val disk = tail.u16(i + 4).toLong()
    val centralDisk = tail.u16(i + 6).toLong()
    val onDisk = tail.u16(i + 8).toLong()
    val count = tail.u16(i + 10).toLong()
    val size = tail.u32(i + 12)
    val offset = tail.u32(i + 16)
    // Exactly 65,535 entries is also a valid classic archive without a locator.
    if (offset <= end && size == end - offset && disk == 0L && centralDisk == 0L && onDisk == count) {
        return Directory(offset, size, count)
    }
    val locator = end - 20
    if (locator < 0) badZip()
    val loc = source.block(locator, 20)
    if (loc.u32(0) != 0x07064b50L || loc.u32(4) != 0L || loc.u32(16) != 1L) badZip()
    val record = loc.u64(8)
    endOf(record, 56, locator)
    val z = source.block(record, 56)
    if (z.u32(0) != 0x06064b50L || z.u64(4) != locator - record - 12 || z.u32(16) != 0L || z.u32(20) != 0L) badZip()
    val total = z.u64(32)
    val centralSize = z.u64(40)
    val centralOffset = z.u64(48)
    fun agrees(old: Long, marker: Long, actual: Long) = old == marker || old == actual
    if (z.u64(24) != total || endOf(centralOffset, centralSize, record) != record ||
        !agrees(disk, UINT16, 0) || !agrees(centralDisk, UINT16, 0) || !agrees(onDisk, UINT16, total) ||
        !agrees(count, UINT16, total) || !agrees(size, UINT32, centralSize) || !agrees(offset, UINT32, centralOffset)) badZip()
    return Directory(centralOffset, centralSize, total)
}

/** ZIP64 extra values are packed in sentinel order, including the optional four-byte disk number. */
private class Fields(var size: Long, var compressed: Long, var offset: Long = 0, var disk: Long = 0) {
    fun resolve(extra: ByteArray) {
        val needed = size == UINT32 || compressed == UINT32 || offset == UINT32 || disk == UINT16
        var found = false
        var p = 0
        while (p < extra.size) {
            if (extra.size - p < 4) badZip()
            val id = extra.u16(p)
            val length = extra.u16(p + 2)
            p += 4
            val end = p + length
            if (end > extra.size) badZip()
            if (id == 1) {
                if (found) badZip()
                found = true
                fun next64(): Long {
                    if (end - p < 8) badZip()
                    val value = extra.u64(p)
                    p += 8
                    return value
                }
                if (size == UINT32) size = next64()
                if (compressed == UINT32) compressed = next64()
                if (offset == UINT32) offset = next64()
                if (disk == UINT16) {
                    if (end - p < 4) badZip()
                    disk = extra.u32(p)
                    p += 4
                }
                if (p != end) badZip()
            }
            p = end
        }
        if (needed && !found) badZip()
    }
}

private fun inspect(source: ArchiveSource, check: () -> Unit): Map<String, Member> = Wire.safe("import_zip") {
    val dir = directory(source)
    // One nonempty name and one fixed header per record. Never preallocate from untrusted counts.
    if (dir.count > dir.size / 47 || dir.count > Int.MAX_VALUE) badZip()
    val members = ArrayList<Member>()
    val names = HashMap<String, Boolean>()
    DataInputStream(source.open(dir.offset).buffered(BLOCK_SIZE)).use { input ->
        val header = ByteArray(46)
        var used = 0L
        var count = 0L
        while (count < dir.count) {
            check()
            used = endOf(used, 46, dir.size)
            input.readFully(header)
            val nameSize = header.u16(28)
            val extraSize = header.u16(30)
            val comment = header.u16(32)
            used = endOf(used, (nameSize + extraSize + comment).toLong(), dir.size)
            if (header.u32(0) != 0x02014b50L || nameSize == 0) badZip()
            val flags = header.u16(8)
            val method = header.u16(10)
            if (flags and 0x080e.inv() != 0 || (method != 0 && method != 8)) badZip()
            val nameBytes = ByteArray(nameSize).also(input::readFully)
            if (flags and 0x800 == 0 && nameBytes.any { it < 0 }) badZip()
            val name = Wire.utf8(nameBytes)
            val path = Normalizer.normalize(name, Normalizer.Form.NFC)
            val isFile = !path.endsWith('/')
            val bare = path.removeSuffix("/")
            if (bare.split('/').any { it.isEmpty() || it == "." || it == ".." || it.endsWith('.') || it.endsWith(' ') } ||
                path.any { it == '\\' || it == ':' || it == '%' || it.code < 32 || it.code == 127 || Character.getType(it) == Character.FORMAT.toInt() }) badZip()
            if (names.put(bare.lowercase(Locale.ROOT) + "/", isFile) != null) badZip()
            val fields = Fields(header.u32(24), header.u32(20), header.u32(42), header.u16(34).toLong())
            fields.resolve(ByteArray(extraSize).also(input::readFully))
            if (input.skipBytes(comment) != comment) badZip()
            if (fields.disk != 0L || fields.offset >= dir.offset || (method == 0 && fields.compressed != fields.size)) badZip()
            // For long streams a ratio over 1,000:1 is exceptional even for DEFLATE. Compare without multiplication.
            if (fields.size > 1024 * 1024 && (fields.size - 1) / 1000 >= fields.compressed) badZip()
            val attr = header.u32(38)
            val type = ((attr ushr 16) and 0xf000).toInt()
            if (type != 0 && type != 0x8000 && type != 0x4000 ||
                isFile && (type == 0x4000 || attr and 0x10L != 0L) || !isFile && (fields.size != 0L || type == 0x8000)) badZip()
            members.add(Member(name, path, flags, method, header.u32(16), fields.size, fields.compressed, fields.offset))
            count++
        }
        if (used != dir.size) badZip()
    }
    // With a trailing slash on every key, descendants immediately follow their parent in sorted order.
    var previousFile: String? = null
    for (key in names.keys.sorted()) {
        if (previousFile?.let(key::startsWith) == true) badZip()
        previousFile = key.takeIf { names.getValue(it) }
    }
    members.sortBy { it.offset }
    if ((members.firstOrNull()?.offset ?: dir.offset) != 0L) badZip() // No self-extracting prefix.
    DataInputStream(source.open(0).buffered(BLOCK_SIZE)).use { input ->
        PayloadReader(check).use { payload ->
            val header = ByteArray(30)
            for ((i, entry) in members.withIndex()) {
                check()
                val boundary = if (i == members.lastIndex) dir.offset else members[i + 1].offset
                verifyLocal(input, entry, boundary, header, payload)
            }
        }
    }
    members.filterNot { it.path.endsWith('/') }.associateBy { it.path }
}

private fun verifyLocal(input: DataInputStream, e: Member, boundary: Long, h: ByteArray, payload: PayloadReader) {
    val headerEnd = endOf(e.offset, 30, boundary)
    input.readFully(h)
    val nameSize = h.u16(26)
    val extraSize = h.u16(28)
    e.dataOffset = endOf(headerEnd, (nameSize + extraSize).toLong(), boundary)
    val finish = endOf(e.dataOffset, e.compressed, boundary)
    if (h.u32(0) != 0x04034b50L || h.u16(6) != e.flags || h.u16(8) != e.method ||
        !ByteArray(nameSize).also(input::readFully).contentEquals(e.name.toByteArray(Charsets.UTF_8))) badZip()
    val fields = Fields(h.u32(22), h.u32(18))
    fields.resolve(ByteArray(extraSize).also(input::readFully))
    val descriptor = e.flags and 8 != 0
    fun matches(local: Long, actual: Long) = local == actual || (descriptor && local == 0L)
    if (!matches(h.u32(14), e.crc) || !matches(fields.size, e.size) || !matches(fields.compressed, e.compressed)) badZip()
    val length = boundary - finish
    if (descriptor) {
        if (length != 12L && length != 16L && length != 20L && length != 24L) badZip()
    } else if (length != 0L) badZip()
    payload.verify(input, e, null)
    if (descriptor) {
        val d = ByteArray(length.toInt()).also(input::readFully)
        val start = if (length == 16L || length == 24L) 4 else 0
        if (start == 4 && d.u32(0) != 0x08074b50L || d.u32(start) != e.crc) badZip()
        val wide = length >= 20
        val compressed = if (wide) d.u64(start + 4) else d.u32(start + 4)
        val expanded = if (wide) d.u64(start + 12) else d.u32(start + 8)
        if (compressed != e.compressed || expanded != e.size) badZip()
    }
}

/** ZipFile doesn't expose how many compressed bytes the inflater actually consumed. During the
 * structural pass verify exact exhaustion too; never trust a padded compressed size for the ratio. */
private class PayloadReader(private val check: () -> Unit) : java.io.Closeable {
    private val source = ByteArray(BLOCK_SIZE)
    private val plain = ByteArray(BLOCK_SIZE)
    private val inflater = Inflater(true)
    private val crc = CRC32()
    // fix38：CRC32 下沉 amore_core C++（slicing-by-8），失败回退 java.util.zip.CRC32。
    private var crcState = -1
    private var crcNative = true

    fun verify(input: InputStream, e: Member, output: OutputStream?) {
        var remaining = e.compressed
        var written = 0L
        crc.reset()
        crcState = -1
        crcNative = AmoreCore.available
        fun take(): Int {
            val n = input.read(source, 0, minOf(remaining, source.size.toLong()).toInt())
            if (n <= 0) badZip()
            remaining -= n
            return n
        }
        fun emit(bytes: ByteArray, n: Int) {
            check()
            if (n > e.size - written) badZip()
            written += n
            if (crcNative) {
                val next = AmoreCore.crc32(bytes, 0, n, crcState)
                if (next == null) {
                    // 中途失败不能只喂后半段给回退实现：整段重算不可得，
                    // 故 native 不可用时从一开始就走回退（见 verify 入口探测）。
                    crcNative = false
                    crc.update(bytes, 0, n)
                } else crcState = next
            } else crc.update(bytes, 0, n)
            output?.write(bytes, 0, n)
        }
        if (e.method == 0) {
            while (remaining > 0) emit(source, take())
        } else {
            inflater.reset()
            while (!inflater.finished()) {
                if (inflater.needsInput() && remaining > 0) inflater.setInput(source, 0, take())
                val n = inflater.inflate(plain)
                if (n > 0) emit(plain, n)
                else if (!inflater.finished() && !(inflater.needsInput() && remaining > 0)) badZip()
            }
            if (remaining != 0L || inflater.bytesRead != e.compressed) badZip()
        }
        val crcValue = if (crcNative) crcState.inv().toLong() and 0xFFFF_FFFFL else crc.value
        if (written != e.size || crcValue != e.crc) badZip()
    }

    override fun close() = inflater.end()
}
