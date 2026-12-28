package app.amorechat.android

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.Locale

/** The archive and its model-readable UTF-8 text are separate, private files.
 * Entry names are display labels only and never become filesystem paths. */
internal object ZipAttachmentText {
    const val MIME = "application/zip"
    private val extensions = setOf("txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "yaml", "yml", "log")
    fun isZip(name: String, mime: String) = name.endsWith(".zip", true) || mime in setOf(MIME, "application/x-zip-compressed")
    fun sidecar(archive: File) = File(archive.parentFile, archive.nameWithoutExtension + ".ziptext")
    fun ownedText(media: File, item: Attachment): File {
        val dir = media.canonicalFile
        val zip = File(item.localPath)
        val uuid = runCatching { UUID.fromString(item.id).toString() }.getOrNull()
        if (uuid == null || item.mime != MIME || zip.name != "$uuid.zip" || !zip.isFile || zip.canonicalFile.parentFile != dir) Wire.fail("attachment_invalid")
        val text = sidecar(zip)
        if (!text.isFile || text.canonicalFile != File(dir, "$uuid.ziptext")) Wire.fail("attachment_invalid")
        return text
    }

    /** Publishes only when every selected entry and its CRC have been consumed. */
    fun extract(archive: SafeImportZip, destination: File, check: () -> Unit = {}) {
        require(!destination.exists())
        val temp = File.createTempFile(".amore-text-", ".part", destination.parentFile)
        var kept = 0L; var skipped = 0L
        try {
            RandomAccessFile(temp, "rw").use { out ->
                for (path in archive.paths) {
                    check()
                    if (path.substringAfterLast('.', "").lowercase(Locale.ROOT) !in extensions || path.startsWith("__MACOSX/")) { skipped++; continue }
                    val start = out.filePointer
                    out.write("\n\n=== 文件：$path ===\n".toByteArray(Charsets.UTF_8))
                    val validator = Utf8Text()
                    val sink = object : OutputStream() {
                        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            check(); validator.accept(b, off, len)
                            if (validator.valid) out.write(b, off, len)
                        }
                    }
                    archive.copyTo(path, sink)
                    if (!validator.finished) { out.setLength(start); out.seek(start); skipped++ } else kept++
                }
                if (kept == 0L) throw AppFailure("attachment", "ZIP 中没有可读取的 UTF-8 文本文件（支持 MD、TXT、JSON、CSV 等）。")
                out.write("\n\n[ZIP：已读取 $kept 个文本文件；跳过 $skipped 个其他或非 UTF-8 文件。]\n".toByteArray(Charsets.UTF_8))
            }
            check()
            if (!temp.renameTo(destination)) throw java.io.IOException("无法保存 ZIP 文本，请检查本机可用空间。")
        } finally { temp.delete() }
    }

    private class Utf8Text {
        var valid = true; private set
        private var more = 0; private var lo = 128; private var hi = 191
        val finished get() = valid && more == 0
        fun accept(b: ByteArray, at: Int, length: Int) {
            if (!valid) return
            for (p in at until at + length) {
                val c = b[p].toInt() and 255
                if (more != 0) {
                    if (c !in lo..hi) { valid = false; return }; more--; lo = 128; hi = 191
                } else when (c) {
                    9,10,13, in 32..126 -> Unit
                    in 194..223 -> more = 1
                    in 224..239 -> { more = 2; lo = if(c == 224) 160 else 128; hi = if(c == 237) 159 else 191 }
                    in 240..244 -> { more = 3; lo = if(c == 240) 144 else 128; hi = if(c == 244) 143 else 191 }
                    else -> { valid = false; return }
                }
            }
        }
    }
}
