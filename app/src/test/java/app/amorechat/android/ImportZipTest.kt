package app.amorechat.android

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportZipTest {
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
    @Test fun rejectsTooManyEntriesAndOversizedEntryHeaders() {
        bad(zip(*(0..1024).map { "$it.json" }.toTypedArray()))
        val bytes = zip("conversations.json")
        put32(bytes, central(bytes) + 24, SafeImportZip.MAX_ENTRY + 1)
        bad(bytes)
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
}
