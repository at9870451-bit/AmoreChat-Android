package app.amorechat.android

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportZipTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun zip(vararg names: String, data: ByteArray = "[]".toByteArray()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> names.forEach { name -> z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
        return out.toByteArray()
    }
    private fun central(bytes: ByteArray): Int = (0..bytes.size - 4).first { i ->
        bytes[i] == 0x50.toByte() && bytes[i + 1] == 0x4b.toByte() && bytes[i + 2] == 1.toByte() && bytes[i + 3] == 2.toByte()
    }
    private fun put32(b: ByteArray, p: Int, value: Int) { repeat(4) { b[p + it] = (value ushr (it * 8)).toByte() } }
    private fun bad(bytes: ByteArray) {
        try { ImportCodec.prepare(bytes, "synthetic.zip"); fail("expected AppFailure") }
        catch (e: AppFailure) { assertNull(e.cause); assertFalse(e.message.contains("RAW_SYNTHETIC_PATH")) }
    }
    @Test fun rejectsZipSlipAbsoluteDriveUncPercentAndControlPaths() {
        for (path in listOf("../RAW_SYNTHETIC_PATH.json", "/conversations.json", "C:/conversations.json", "a/../conversations.json",
            "a//conversations.json", "a\\conversations.json", "%2e%2e/conversations.json", "a/./conversations.json", "a\u0000.json")) bad(zip(path))
    }
    @Test fun rejectsCaseCollisionAndFileDirectoryCollision() {
        bad(zip("conversations.json", "Conversations.json"))
        bad(zip("a", "a/conversations.json"))
    }
    @Test fun rejectsSymlinksAndEncryptedEntries() {
        val link = zip("conversations.json")
        val c = central(link)
        put32(link, c + 38, 0xa1ff shl 16)
        bad(link)
        val encrypted = zip("conversations.json")
        val d = central(encrypted)
        encrypted[d + 8] = (encrypted[d + 8].toInt() or 1).toByte()
        encrypted[6] = (encrypted[6].toInt() or 1).toByte()
        bad(encrypted)
    }
    @Test fun rejectsCrcDamageTruncationAndLocalCentralMismatch() {
        val crc = zip("conversations.json")
        crc[central(crc) + 16] = (crc[central(crc) + 16].toInt() xor 1).toByte()
        bad(crc)
        val mismatch = zip("conversations.json")
        mismatch[30] = 'x'.code.toByte()
        bad(mismatch)
        val valid = zip("conversations.json")
        bad(valid.copyOf(valid.size - 7))
    }
    @Test fun readsMoreThan65535Members() {
        val file = temporary.newFile()
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            repeat(65_537) { i ->
                val e = ZipEntry("entries/$i.bin").apply {
                    method = ZipEntry.STORED; size = 0; compressedSize = 0; crc = 0
                }
                z.putNextEntry(e); z.closeEntry()
            }
        }
        val archive = SafeImportZip.map(file)
        assertEquals(65_537, archive.paths.size)
        assertArrayEquals(ByteArray(0), archive.read("entries/65536.bin"))
    }

    @Test fun rejectsLyingExpandedSizeAndAbnormalDeflateRatio() {
        val bytes = zip("conversations.json")
        put32(bytes, central(bytes) + 24, 1_000_000_001)
        assertThrows(AppFailure::class.java) { SafeImportZip(bytes) }
        val compressed = zip("compressible.bin", data = ByteArray(4 * 1024 * 1024))
        assertThrows(AppFailure::class.java) { SafeImportZip(compressed) }
    }
    @Test fun checksCrcEvenForUnusedOriginalsAndNeverClaimsTheyWereImported() {
        val valid = zip("conversations.json", "chat_sessions/s_files/unused.png")
        val preview = ImportCodec.prepare(valid, "synthetic.zip")
        assertTrue(preview.sessions.isEmpty())
        assertTrue(preview.warnings.isNotEmpty())
        val corrupted = valid.copyOf()
        val first = central(corrupted)
        val nameSize = (corrupted[first + 28].toInt() and 255) or ((corrupted[first + 29].toInt() and 255) shl 8)
        val second = first + 46 + nameSize
        corrupted[second + 16] = (corrupted[second + 16].toInt() xor 1).toByte()
        bad(corrupted)
    }

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private val original = "chat_sessions/s_files/original.bin"
    private val metadata = "chat_sessions/s.json"
    private val json = "{\"id\":\"s\"}".toByteArray()

    /** Force ZIP64 at any size, independent of ZipOutputStream's choice of 32/64-bit fields.
     * The original is a sparse zero-filled STORE member. The following metadata tests a real 64-bit offset. */
    private fun zip64(file: File, size: Long, crc: Long, descriptor: Boolean = false): Long {
        RandomAccessFile(file, "rw").use { out ->
            fun local(name: String, length: Long, checksum: Long, streaming: Boolean): Long {
                val flags = if (streaming) 8 else 0
                out.write(le(30).putInt(0x04034b50).putShort(45).putShort(flags.toShort()).putShort(0)
                    .putInt(0).putInt(if (streaming) 0 else checksum.toInt()).putInt(-1).putInt(-1)
                    .putShort(name.length.toShort()).putShort(20).array())
                out.writeBytes(name)
                val value = if (streaming) 0L else length
                out.write(le(20).putShort(1).putShort(16).putLong(value).putLong(value).array())
                return out.filePointer
            }
            fun central(name: String, length: Long, checksum: Long, offset: Long, streaming: Boolean) {
                val flags = if (streaming) 8 else 0
                out.write(le(46).putInt(0x02014b50).putShort(45).putShort(45).putShort(flags.toShort()).putShort(0)
                    .putInt(0).putInt(checksum.toInt()).putInt(-1).putInt(-1).putShort(name.length.toShort())
                    .putShort(28).putShort(0).putShort(0).putShort(0).putInt(0).putInt(-1).array())
                out.writeBytes(name)
                out.write(le(28).putShort(1).putShort(24).putLong(length).putLong(length).putLong(offset).array())
            }
            val start = local(original, size, crc, descriptor)
            out.seek(start + size)
            if (descriptor) out.write(le(24).putInt(0x08074b50).putInt(crc.toInt()).putLong(size).putLong(size).array())
            val second = out.filePointer
            val jsonCrc = CRC32().apply { update(json) }.value
            local(metadata, json.size.toLong(), jsonCrc, false)
            out.write(json)
            val directory = out.filePointer
            central(original, size, crc, 0, descriptor)
            central(metadata, json.size.toLong(), jsonCrc, second, false)
            val end = out.filePointer
            out.write(le(56).putInt(0x06064b50).putLong(44).putShort(45).putShort(45).putInt(0).putInt(0)
                .putLong(2).putLong(2).putLong(end - directory).putLong(directory).array())
            out.write(le(20).putInt(0x07064b50).putInt(0).putLong(end).putInt(1).array())
            out.write(le(22).putInt(0x06054b50).putInt(0).putInt(-1).putInt(-1).putInt(-1).putShort(0).array())
            return start
        }
    }

    @Test fun handlesZip64ExtraAnd64BitDataDescriptorFromBothEntryPoints() {
        val file = temporary.newFile()
        val content = ByteArray(4096)
        zip64(file, content.size.toLong(), CRC32().apply { update(content) }.value, descriptor = true)
        for (zip in listOf(SafeImportZip.map(file), SafeImportZip(file.readBytes()))) {
            assertEquals(setOf(original, metadata), zip.paths)
            assertArrayEquals(json, zip.read(metadata))
            assertTrue(zip.hasOriginal(original))
            assertArrayEquals(content, zip.original(original))
        }
    }

    @Test fun acceptsEntryLargerThanFourGiBAndReadsFollowingMetadata() {
        val file = temporary.newFile()
        // crc32 of (2^32 + 17) zero bytes, independently calculated with zlib's crc32_combine64.
        zip64(file, (1L shl 32) + 17, 0x671bcf4dL)
        val zip = SafeImportZip.map(file)
        assertTrue(zip.hasOriginal(original))
        assertArrayEquals(json, zip.read(metadata))
    }

    @Test fun rejectsZip64DiskLocatorSizeOverflowAndCorruptUnusedPayload() {
        val file = temporary.newFile()
        val start = zip64(file, 1, CRC32().apply { update(0) }.value)
        val valid = file.readBytes()
        val record = valid.size - 22 - 20 - 56
        val locator = valid.size - 22 - 20
        fun rejects(change: (ByteArray) -> Unit) {
            val damaged = valid.copyOf().also(change)
            assertThrows(AppFailure::class.java) { SafeImportZip(damaged) }
        }
        rejects { it[start.toInt()] = 1 }
        rejects { it[locator] = 0 }
        rejects { it[locator + 16] = 2 }
        rejects { it[record + 4] = 43 }
        rejects { it[record + 32 + 7] = 0x80.toByte() }
        rejects { it[record + 48 + 7] = 0x80.toByte() }
        rejects { it[central(it) + 46 + original.length + 2] = 7 }
    }

    @Test fun copiesLargeDeflatedOriginalToFileInChunksAndValidatesOutput() {
        val file = temporary.newFile()
        val chunk = ByteArray(32 * 1024)
        val random = Random(243L)
        val expected = CRC32()
        val chunks = 513
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(original))
            repeat(chunks) {
                random.nextBytes(chunk)
                expected.update(chunk)
                zip.write(chunk)
            }
            zip.closeEntry()
        }
        val target = temporary.newFile()
        target.outputStream().use { SafeImportZip.map(file).copyTo(original, it) }
        assertEquals(chunk.size.toLong() * chunks, target.length())
        val actual = CRC32()
        target.inputStream().use { input ->
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                actual.update(chunk, 0, n)
            }
        }
        assertEquals(expected.value, actual.value)
    }
}
