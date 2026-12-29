package app.amorechat.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import android.util.AtomicFile
import android.webkit.CookieManager
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

private const val SECRET_LIMIT = 1024 * 1024
private const val ATTACHMENT_LIMIT = 64 * 1024 * 1024
private const val TEXT_LIMIT = ATTACHMENT_LIMIT
private const val FOLDER_LIMIT = 64 * 1024 * 1024
private val pendingImports = java.util.IdentityHashMap<ImportPreview, Set<String>>()
private val ownedMediaName = Regex("(?:voice-|image-)?[0-9a-fA-F-]{36}\\.[a-z0-9]{1,10}")
private val diskLock = Any() // One process-wide lock also serializes separately constructed repositories.
private val blockedArchives = HashSet<String>()
private val validatedArchives = HashSet<String>()

private inline fun <T> storageBoundary(kind: String, block: () -> T): T = try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: AppFailure) { throw e }
    catch (_: Exception) { throw AppFailure(kind, when (kind) {
        "secret_unavailable" -> "本机加密凭据不可用；未删除原文件，请重新连接账号或重新配置密钥。"
        "attachment_invalid" -> "附件无法安全读取或超过限制；未上传任何内容。"
        else -> "本机存储不可用，原文件未主动删除；请释放空间后重试。"
    }) }

private fun privateDirectory(file: File): File {
    if (!file.isDirectory && !file.mkdirs()) throw java.io.IOException()
    Os.chmod(file.path, 448) // 0700; noBackupFilesDir is already application-private.
    return file
}

private fun readBounded(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream(minOf(limit, 64 * 1024))
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) throw java.io.IOException()
        if (count > limit - total) throw AppFailure("file_limit", "文件超过本机安全大小限制；未导入。")
        total += count
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun readAtomic(file: File, limit: Int): ByteArray? {
    if (!file.exists() && !File(file.path + ".bak").exists()) return null
    return AtomicFile(file).openRead().use { readBounded(it, limit) }
}

private fun readArchive(file: File): Archive? {
    if (!file.exists() && !File(file.path + ".bak").exists()) return null
    return AtomicFile(file).openRead().use { ArchiveCodec.decode(it) }
}

private fun writeAtomic(file: File, bytes: ByteArray) = writeAtomic(file) { it.write(bytes) }

private inline fun writeAtomic(file: File, write: (java.io.OutputStream) -> Unit) {
    privateDirectory(file.parentFile!!)
    val atomic = AtomicFile(file)
    val output = atomic.startWrite()
    try {
        Os.fchmod(output.fd, 384) // 0600, including the temporary file before writing any bytes.
        write(output)
        output.fd.sync()
        atomic.finishWrite(output)
        Os.chmod(file.path, 384)
    } catch (e: Exception) {
        atomic.failWrite(output)
        throw e
    }
}

/** Synchronous contract; work is dispatched to IO, never SharedPreferences or backup storage. */
class AndroidSecretStore(context: Context) : SecretStore {
    private val context = context.applicationContext
    private fun <T> io(block: () -> T): T = runBlocking(Dispatchers.IO) {
        synchronized(diskLock) { storageBoundary("secret_unavailable", block) }
    }
    private fun file() = File(privateDirectory(File(context.noBackupFilesDir, "amore-secrets")), "credentials.aesgcm")
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) throw java.security.KeyStoreException()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    private fun read(): JSONObject {
        val envelope = readAtomic(file(), SECRET_LIMIT + 32) ?: return JSONObject().put("version", 1).put("keys", JSONObject())
        if (envelope.size < 32 || !envelope.copyOfRange(0, 4).contentEquals(MAGIC)) throw java.security.GeneralSecurityException()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, envelope.copyOfRange(4, 16)))
        cipher.updateAAD(aad())
        val plain = cipher.doFinal(envelope, 16, envelope.size - 16)
        try {
            val root = Wire.obj(Wire.parse(plain, SECRET_LIMIT))
            if (Wire.long(root, "version", 0) != 1L) throw java.security.GeneralSecurityException()
            return root
        } finally { plain.fill(0) }
    }
    private fun write(root: JSONObject) {
        val plain = root.toString().toByteArray(Charsets.UTF_8)
        try {
            if (plain.size > SECRET_LIMIT) throw java.security.GeneralSecurityException()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true)) // Provider chooses a fresh unpredictable 96-bit IV.
            val iv = cipher.iv
            if (iv.size != 12) throw java.security.GeneralSecurityException()
            cipher.updateAAD(aad())
            writeAtomic(file(), MAGIC + iv + cipher.doFinal(plain))
        } finally { plain.fill(0) }
    }
    private fun aad() = (context.packageName + ":amore-credentials:v1").toByteArray(Charsets.UTF_8)
    override fun loadSession(): AuthSession? = io {
        val root = read()
        if (!root.has("auth") || root.isNull("auth")) null else SecretCodec.decode(Wire.obj(root.get("auth")))
    }
    override fun saveSession(value: AuthSession?) = io {
        val root = read()
        if (value == null) root.remove("auth") else root.put("auth", SecretCodec.encode(value))
        write(root)
    }
    override fun modelKey(id: String): String? = io {
        validateID(id)
        val keys = Wire.objectOrEmpty(read(), "keys")
        if (keys.has(id)) Wire.string(keys, id) else null
    }
    override fun saveModelKey(id: String, key: String?) = io {
        validateID(id)
        if (key != null && key.length > 65536) throw java.security.GeneralSecurityException()
        val root = read()
        val keys = Wire.objectOrEmpty(root, "keys")
        if (key.isNullOrEmpty()) keys.remove(id) else keys.put(id, key)
        if (keys.length() > 4096) throw java.security.GeneralSecurityException()
        root.put("keys", keys)
        write(root)
    }
    /** Clear the app's WebView cookie jar, not an HTTP request; no cookie values are read. */
    override fun clearCdnCookies() {
        fun clear() = storageBoundary("secret_unavailable") { CookieManager.getInstance().apply { removeAllCookies(null); flush() }; Unit }
        if (Looper.myLooper() == Looper.getMainLooper()) clear()
        else runBlocking(Dispatchers.Main) { clear() }
    }
    private fun validateID(id: String) { if (id.isBlank() || id.length > 512 || id.any { it.code < 32 }) throw java.security.GeneralSecurityException() }
    private companion object {
        const val ALIAS = "app.amorechat.android.credentials.v1"
        val MAGIC = byteArrayOf(0x41, 0x43, 0x53, 1)
    }
}

/** Account caches belong only inside the encrypted envelope; there is deliberately no password field. */
internal object SecretCodec {
    fun encode(s: AuthSession): JSONObject {
        if (s.token.isEmpty() || s.token.length > 65536 || (s.refreshToken?.length ?: 0) > 65536) Wire.fail("secret_unavailable")
        val a = s.account
        return JSONObject().put("token", s.token).put("refreshToken", s.refreshToken ?: JSONObject.NULL)
            .put("expiresAt", s.expiresAt).put("renewalRequired", s.renewalRequired).put("refreshPending", s.refreshPending)
            .put("account", JSONObject().put("id", a.id).put("username", a.username).put("balance", a.balance)
                .put("inviteCode", a.inviteCode).put("inviteCount", a.inviteCount).put("enabled", a.enabled))
    }
    fun decode(o: JSONObject): AuthSession {
        val a = Wire.obj(o.get("account"))
        val count = Wire.long(a, "inviteCount", 0)
        if (count !in 0..Int.MAX_VALUE.toLong()) Wire.fail("secret_unavailable")
        val value = AuthSession(Wire.string(o, "token"), if (o.isNull("refreshToken")) null else Wire.string(o, "refreshToken"),
            Wire.long(o, "expiresAt", 0), Account(Wire.long(a, "id", 0), Wire.string(a, "username"), Wire.long(a, "balance", 0),
                Wire.string(a, "inviteCode"), count.toInt(), Wire.bool(a, "enabled", true)),
            Wire.bool(o, "renewalRequired", false), Wire.bool(o, "refreshPending", false))
        encode(value)
        return value
    }
}

/** Local-only. prepareImport is a preview: the caller must explicitly merge and save after consent. */
class LocalArchiveRepository(context: Context) : ArchiveRepository {
    private val context = context.applicationContext
    private fun root() = privateDirectory(File(context.noBackupFilesDir, "amore-local"))
    private fun archiveFile() = File(root(), "archive.json")
    private fun media() = privateDirectory(File(root(), "media"))

    override suspend fun load(): Archive = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("archive_io") {
                val file = archiveFile()
                try {
                    val archive = readArchive(file) ?: Archive()
                    blockedArchives.remove(file.path); validatedArchives.add(file.path)
                    owned(archive)
                } catch (e: Exception) {
                    blockedArchives.add(file.path) // Never replace unreadable history with an empty snapshot.
                    if (e is CancellationException) throw e
                    throw AppFailure("archive_recovery_required", "本机归档无法读取；原文件已保留且已阻止覆盖，请重试或从备份恢复。")
                }
            }
        }
    }
    override suspend fun save(archive: Archive): Unit = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("archive_io") {
                val file = archiveFile()
                if (file.path in blockedArchives) throw AppFailure("archive_recovery_required", "归档仍需恢复，已阻止覆盖原文件。")
                // Even callers that have not loaded first cannot overwrite a
                // damaged archive; once validated in this process, later saves
                // skip the full re-read/decode of the previous archive.
                if (file.path !in validatedArchives) {
                    try { readArchive(file); validatedArchives.add(file.path) }
                    catch (e: Exception) {
                        if (e is CancellationException) throw e
                        blockedArchives.add(file.path)
                        throw AppFailure("archive_recovery_required", "原归档无法读取，已阻止覆盖；请先恢复。")
                    }
                }
                val snapshot = owned(archive)
                writeAtomic(file) { ArchiveCodec.encodeTo(snapshot, it) }
                // A successful merge transfers preview files to durable archive ownership.
                val committed = referenced(snapshot)
                pendingImports.keys.toList().forEach { preview ->
                    if (pendingImports.getValue(preview).all { it in committed }) pendingImports.remove(preview)
                }
            }
        }
    }
    override suspend fun prepareImport(bytes: ByteArray, name: String, existing: List<ChatSession>): ImportPreview =
        preparePlan { ImportCodec.plan(bytes, name, existing) }

    override suspend fun prepareImportFile(file: File, name: String, existing: List<ChatSession>): ImportPreview =
        preparePlan { ImportCodec.planFile(file, name, existing) }

    private suspend fun preparePlan(createPlan: () -> ImportPlan): ImportPreview =
        withContext(Dispatchers.IO) {
            synchronized(diskLock) {
                storageBoundary("attachment_invalid") {
                    val plan = createPlan()
                    val created = linkedSetOf<String>()
                    try {
                        val warnings = plan.preview.warnings.toMutableSet()
                        val files = plan.originals.associate { original ->
                            original.attachmentId to imported(original, created, warnings)
                        }
                        val preview = plan.preview.copy(sessions = plan.preview.sessions.map { s ->
                            s.copy(messages = s.messages.map { m -> m.copy(attachments = m.attachments.map { a -> files[a.id] ?: a }) })
                        }, warnings = warnings.toList())
                        if (created.isNotEmpty()) pendingImports[preview] = created
                        preview
                    } catch (e: Exception) {
                        created.forEach { File(it).delete() }
                        throw e
                    }
                }
            }
        }
    override suspend fun export(archive: Archive): ByteArray = withContext(Dispatchers.IO) {
        ArchiveCodec.encode(archive, portable = true)
    }

    private fun referenced(archive: Archive): Set<String> = buildSet {
        archive.sessions.forEach { s ->
            (s.draftAttachments+s.messages.flatMap { m -> m.attachments + m.otherReplyVersions.flatMap { it.attachments } }).forEach { a ->
                if (a.localPath.isNotEmpty()) {
                    val original = File(a.localPath)
                    add(original.canonicalPath)
                    if (a.mime == ZipAttachmentText.MIME && !a.localOnly) add(ZipAttachmentText.sidecar(original).canonicalPath)
                }
            }
        }
        if (archive.preferences.avatarPath.isNotEmpty()) add(File(archive.preferences.avatarPath).canonicalPath)
    }
    private fun durableReferences(): Set<String> = readArchive(archiveFile())?.let(::referenced) ?: emptySet()

    /** Identity-bound lease: cancelling one preview cannot delete any pre-existing/shared image. */
    override suspend fun discardImport(preview: ImportPreview): Unit = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("archive_io") {
                val created = pendingImports[preview] ?: return@storageBoundary
                val keep = durableReferences()
                created.filterNot { it in keep }.forEach { path ->
                    val file = File(path)
                    if (file.canonicalFile.parentFile == media().canonicalFile && ownedMediaName.matches(file.name)) file.delete()
                }
                pendingImports.remove(preview)
                Unit
            }
        }
    }
    override suspend fun prune(archive: Archive): Unit = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("archive_io") {
                val keep = referenced(archive) + pendingImports.values.flatten()
                val mediaDir = media().canonicalFile
                mediaDir.listFiles()?.forEach { file ->
                    if (ownedMediaName.matches(file.name) && file.canonicalFile.parentFile == mediaDir &&
                        file.canonicalPath !in keep && file.lastModified() < System.currentTimeMillis() - 24L * 60 * 60 * 1000) file.delete()
                }
                Unit
            }
        }
    }

    /** No imported absolute/file/content/network URI is ever treated as an owned media file. */
    private fun owned(archive: Archive): Archive {
        val directory = media().canonicalFile
        fun path(raw: String): String {
            if (raw.isEmpty()) return ""
            val f = File(raw)
            return if (ownedMediaName.matches(f.name) &&
                f.canonicalFile.parentFile == directory && f.isFile) f.canonicalPath else ""
        }
        fun sanitizeAttachment(a: Attachment): Attachment {
            val own = path(a.localPath)
            return a.copy(localPath = own, missing = (a.missing && own.isEmpty()) ||
                (own.isEmpty() && (a.localPath.isNotEmpty() || (!a.localOnly && a.text.isEmpty()))))
        }
        return archive.copy(sessions = archive.sessions.map { s ->
            s.copy(draftAttachments=s.draftAttachments.map { a ->
                val own=path(a.localPath)
                a.copy(localPath=own,missing=a.missing||(own.isEmpty()&&a.localPath.isNotEmpty()))
            }, messages = s.messages.map { m ->
                m.copy(attachments = m.attachments.map(::sanitizeAttachment),
                    otherReplyVersions = m.otherReplyVersions.map { v -> v.copy(attachments = v.attachments.map(::sanitizeAttachment)) })
            })
        }, preferences = archive.preferences.copy(avatarPath = path(archive.preferences.avatarPath)))
    }

    override suspend fun attachment(uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        storageBoundary("attachment_invalid") { storeLocalFile(uri) { job?.ensureActive() } }
    }

    /** Local selection has no app-side byte ceiling: stream to private cache first.
     *  Small supported files keep text/image extraction; oversized files stay as local
     *  attachments instead of being rejected. */
    private fun storeLocalFile(uri: Uri, check: () -> Unit = {}): Attachment {
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) invalidAttachment()
        val resolver = context.contentResolver
        var name = "附件"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && !cursor.isNull(index)) name = cursor.getString(index)
            }
        }
        name = name.filter { it.code >= 32 && it != '/' && it != '\\' }.take(240).ifBlank { "附件" }
        val declared = resolver.getType(uri)?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val temp = File.createTempFile("amore-local-", ".part", context.cacheDir)
        try {
            var total = 0L
            resolver.openInputStream(uri)?.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        check()
                        total += n; output.write(buffer, 0, n)
                    }
                }
            } ?: invalidAttachment()
            if (total <= 0) invalidAttachment()
            val archiveType = ZipAttachmentText.isZip(name, declared) ||
                (declared in setOf("", "application/octet-stream") && !name.contains('.') && temp.inputStream().use {
                    it.read() == 0x50 && it.read() == 0x4b && it.read() == 3 && it.read() == 4
                })
            if (archiveType) {
                val id = newId()
                val original = File(media(), "$id.zip")
                val text = ZipAttachmentText.sidecar(original)
                try {
                    ZipAttachmentText.extract(SafeImportZip.map(temp, check), text, check)
                    check()
                    java.nio.file.Files.move(temp.toPath(), original.toPath())
                    return Attachment(id, name, ZipAttachmentText.MIME, original.path)
                } catch (failure: Throwable) {
                    original.delete(); text.delete(); throw failure
                }
            }
            if (total <= ATTACHMENT_LIMIT) {
                val bytes = temp.readBytes()
                temp.delete()
                return storePicked(Picked(name, declared, bytes))
            }
            val ext = name.substringAfterLast('.', "").lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
            val id = newId()
            val target = File(media(), "$id.$ext")
            if (!temp.renameTo(target)) {
                temp.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                temp.delete()
            }
            // A large DOCX often contains images that push the archive over the
            // local attachment budget. Extract its text by streaming the XML part
            // instead of blocking the whole model request at send time.
            if (ext == "docx" || declared == "application/vnd.openxmlformats-officedocument.wordprocessingml.document") {
                val text = runCatching { DocxText.extract(target) }.getOrNull()?.takeIf { it.isNotBlank() }
                if (text != null) return Attachment(id, name,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document", target.path, text)
            }
            return Attachment(id, name, declared.ifBlank { "application/octet-stream" },
                target.path, localOnly = true)
        } finally { temp.delete() }
    }
    private fun storePicked(picked: Picked): Attachment {
                val (name, declared, bytes) = picked
                val id = newId()
                return when {
                    imageSignature(bytes) -> {
                        if (declared.isNotEmpty() && !declared.startsWith("image/") && declared != "application/octet-stream") invalidAttachment()
                        val jpeg = runCatching { jpeg(bytes, 1600) }.getOrNull()
                        if (jpeg != null) {
                            val target = File(media(), "$id.jpg")
                            writeAtomic(target, jpeg)
                            Attachment(id, name.substringBeforeLast('.', name) + ".jpg", "image/jpeg", target.path)
                        } else {
                            val ext = name.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "img"
                            val target = File(media(), "$id.$ext"); writeAtomic(target, bytes)
                            Attachment(id, name, declared.ifBlank { "application/octet-stream" }, target.path, localOnly = true)
                        }
                    }
                    bytes.size >= 5 && bytes.copyOfRange(0, 5).contentEquals(byteArrayOf(37, 80, 68, 70, 45)) -> {
                        if (declared !in setOf("", "application/pdf", "application/octet-stream")) invalidAttachment()
                        val text = runCatching { PdfText.extract(bytes) }.getOrNull()
                        val target = File(media(), "$id.pdf")
                        writeAtomic(target, bytes)
                        Attachment(id, name, "application/pdf", target.path, text.orEmpty(), localOnly = text == null)
                    }
                    else -> {
                        val ext = name.substringAfterLast('.', "").lowercase()
                            .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
                        val docx = ext == "docx" || declared == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                        if (docx) {
                            val text = runCatching { DocxText.extract(bytes) }.getOrNull()
                            val target = File(media(), "$id.docx")
                            writeAtomic(target, bytes)
                            if (text != null) Attachment(id, name, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", target.path, text)
                            else Attachment(id, name, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", target.path, localOnly = true)
                        } else {
                            val plain = declared in setOf("text/plain", "text/markdown", "text/csv", "application/json") ||
                                (declared in setOf("", "application/octet-stream") && ext in setOf("txt", "md", "csv", "json", "log"))
                            if (plain) {
                                if (bytes.size > TEXT_LIMIT) throw AppFailure("attachment_limit", "纯文本附件不能超过 64 MiB。")
                                val text = runCatching { Wire.utf8(bytes).removePrefix("\uFEFF") }
                                    .getOrNull()?.takeIf { value -> value.none { it.code < 32 && it !in "\r\n\t" } }
                                if (text != null) {
                                    val target = File(media(), "$id.txt")
                                    writeAtomic(target, text.toByteArray(Charsets.UTF_8))
                                    Attachment(id, name, "text/plain", target.path, text)
                                } else {
                                    val target = File(media(), "$id.bin"); writeAtomic(target, bytes)
                                    Attachment(id, name, "application/octet-stream", target.path, localOnly = true)
                                }
                            } else {
                                // Any other ordinary document is retained locally and shared, but
                                // never sent to a model unless extraction is explicitly supported.
                                val target = File(media(), "$id.$ext")
                                writeAtomic(target, bytes)
                                Attachment(id, name, declared.ifBlank { "application/octet-stream" }, target.path, localOnly = true)
                            }
                        }
                    }
                }
    }
    private fun imported(original: ImportOriginal, created: MutableSet<String>, warnings: MutableSet<String>): Attachment {
        val dir = media()
        // Never derive a filesystem name from the ZIP entry. Stage on the destination filesystem so
        // a failed CRC, decode, or disk write cannot expose a partial file or overwrite an old one.
        val part = File.createTempFile("import-", ".part", dir)
        try {
            part.outputStream().use { out ->
                Os.fchmod(out.fd, 384)
                original.copyTo(out)
                out.fd.sync()
            }
            val size = part.length()
            val head = ByteArray(minOf(12L, size).toInt())
            part.inputStream().use { java.io.DataInputStream(it).readFully(head) }
            var mime = original.mime
            var text = ""
            var localOnly = false
            val ext = original.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            val extension = when {
                imageSignature(head) -> {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(part.path, bounds)
                    val w = bounds.outWidth; val h = bounds.outHeight
                    if (w !in 1..32768 || h !in 1..32768 || w.toLong() * h > 80_000_000) invalidAttachment()
                    var sample = 1
                    while (maxOf(w, h) / sample > 1600) sample *= 2
                    val decoded = BitmapFactory.decodeFile(part.path, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?: invalidAttachment()
                    decoded.recycle()
                    if (size > 8L * 1024 * 1024 || w > 16384 || h > 16384 || w.toLong() * h > 40_000_000) {
                        localOnly = true; warnings.add("部分图片超出发送解码预算，完整原件仅保留在本机。")
                    }
                    when (head[0]) {
                        0xff.toByte() -> { mime = "image/jpeg"; "jpg" }
                        137.toByte() -> { mime = "image/png"; "png" }
                        71.toByte() -> { mime = "image/gif"; "gif" }
                        else -> { mime = "image/webp"; "webp" }
                    }
                }
                head.size >= 5 && String(head, 0, 5, Charsets.US_ASCII) == "%PDF-" -> {
                    mime = "application/pdf"
                    if (size <= PdfText.MAX_BYTES) {
                        try { text = PdfText.extract(part.readBytes()) }
                        catch (e: AppFailure) { localOnly = true; warnings.add(e.message) }
                    } else { localOnly = true; warnings.add("部分 PDF 超出文字提取预算，完整原件仅保留在本机。") }
                    "pdf"
                }
                else -> {
                    val plain = mime in setOf("text/plain", "text/markdown", "text/csv", "application/json") ||
                        (mime == "application/octet-stream" && ext in setOf("txt", "md", "markdown", "csv", "json", "log"))
                    if (plain && size <= ImportMedia.INLINE_TEXT_BYTES) {
                        try {
                            text = part.inputStream().use { Wire.reader(it).readText() }.removePrefix("\uFEFF")
                            if (text.any { it.code < 32 && it !in "\r\n\t" }) throw java.nio.charset.CharacterCodingException()
                            if (mime == "application/octet-stream") mime = "text/plain"
                        } catch (_: java.nio.charset.CharacterCodingException) {
                            text = ""; localOnly = true
                            warnings.add("部分附件不是有效 UTF-8 文字；仅保留本机原件。")
                        }
                    } else {
                        localOnly = true
                        warnings.add(if (plain) "部分附件较大，完整原件已保留在本机，未嵌入聊天正文。"
                            else "不支持提取的附件仅保留本机原件，不作为 AI 输入。")
                    }
                    if (localOnly) mime = "application/octet-stream" // Never render unverified image/JSON as such.
                    if (plain && !localOnly) "txt" else "bin"
                }
            }
            val target = File(dir, "${newId()}.$extension")
            val path = target.canonicalPath
            java.nio.file.Files.move(part.toPath(), target.toPath()) // Same-directory rename without replacement.
            created.add(path)
            return Attachment(original.attachmentId, original.name, mime, path, text, localOnly = localOnly)
        } finally { part.delete() }
    }

    /** Iterative SAF traversal: at most 64 files, 64 directories, depth 8 and 64 MiB actual bytes. */
    override suspend fun importFolder(uri: Uri): List<Attachment> = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("attachment_invalid") {
                if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) invalidAttachment()
                val resolver = context.contentResolver
                val queue = java.util.ArrayDeque<Pair<String, Int>>()
                queue.add(DocumentsContract.getTreeDocumentId(uri) to 0)
                val visited = HashSet<String>()
                val files = mutableListOf<Attachment>()
                var total = 0L
                var directories = 0
                try {
                    while (queue.isNotEmpty()) {
                        val (id, depth) = queue.removeFirst()
                        if (!visited.add(id) || ++directories > 64 || depth > 8) throw AppFailure("folder_limit", "目录重复、过深或超过 64 个目录；未导入。")
                        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, id)
                        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cursor ->
                            while (cursor.moveToNext()) {
                                val child = cursor.getString(0) ?: invalidAttachment()
                                if (cursor.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR) {
                                    if (queue.size + directories >= 64 || depth >= 8) throw AppFailure("folder_limit", "目录过深或超过 64 个目录；未导入。")
                                    queue.add(child to depth + 1)
                                } else {
                                    if (files.size >= 64) throw AppFailure("folder_limit", "文件夹最多导入 64 个文件；未导入。")
                                    if (!cursor.isNull(2) && cursor.getLong(2) > FOLDER_LIMIT - total) throw AppFailure("folder_limit", "文件夹总大小超过 64 MiB；未导入。")
                                    val picked = picked(DocumentsContract.buildDocumentUriUsingTree(uri, child))
                                    total += picked.bytes.size
                                    if (total > FOLDER_LIMIT) throw AppFailure("folder_limit", "文件夹总大小超过 64 MiB；未导入。")
                                    files.add(storePicked(picked))
                                }
                            }
                        } ?: throw AppFailure("folder_unavailable", "无法读取所选目录；请重新授权后重试。")
                    }
                    files
                } catch (e: Exception) {
                    files.forEach { File(it.localPath).delete() }
                    throw e
                }
            }
        }
    }

    override suspend fun avatar(uri: Uri): String = withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            storageBoundary("attachment_invalid") {
                val (_, declared, bytes) = picked(uri)
                if (!imageSignature(bytes) || (declared.isNotEmpty() && !declared.startsWith("image/") && declared != "application/octet-stream")) invalidAttachment()
                val target = File(media(), "${newId()}.jpg")
                writeAtomic(target, jpeg(bytes, 256))
                target.path
            }
        }
    }

    private data class Picked(val name: String, val mime: String, val bytes: ByteArray)
    private fun picked(uri: Uri): Picked {
        // content:// only: callers must provide a URI from an explicit SAF/photo-picker selection.
        // ContentResolver has no way to prove the selection gesture; the UI owns that consent.
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) invalidAttachment()
        val resolver = context.contentResolver
        var name = "附件"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (size >= 0 && !cursor.isNull(size) && cursor.getLong(size) > ATTACHMENT_LIMIT) invalidAttachment()
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && !cursor.isNull(index)) name = cursor.getString(index)
            }
        }
        name = name.filter { it.code >= 32 && it != '/' && it != '\\' }.take(240).ifBlank { "附件" }
        val mime = resolver.getType(uri)?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val bytes = resolver.openInputStream(uri)?.use { readBounded(it, ATTACHMENT_LIMIT) } ?: invalidAttachment()
        if (bytes.isEmpty()) invalidAttachment()
        return Picked(name, mime, bytes)
    }

    private fun invalidAttachment(): Nothing = throw AppFailure("attachment_invalid", "仅支持安全的图片、文本、PDF、DOCX 及普通文件；未上传任何内容。")
}

private fun imageSignature(b: ByteArray): Boolean {
    fun starts(vararg bytes: Int) = b.size >= bytes.size && bytes.indices.all { (b[it].toInt() and 255) == bytes[it] }
    return starts(0xff, 0xd8, 0xff) || starts(137, 80, 78, 71, 13, 10, 26, 10) ||
        starts(71, 73, 70, 56, 55, 97) || starts(71, 73, 70, 56, 57, 97) ||
        (b.size >= 12 && starts(82, 73, 70, 70) && b.copyOfRange(8, 12).contentEquals(byteArrayOf(87, 69, 66, 80)))
}

private fun jpeg(bytes: ByteArray, maxEdge: Int): ByteArray {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0 || width > 32768 || height > 32768 || width.toLong() * height > 80_000_000) {
        throw AppFailure("attachment_invalid", "图片尺寸无效或超过安全解码上限。")
    }
    var sample = 1
    while (maxOf(width, height) / sample > maxEdge * 2) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    val original = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: throw AppFailure("attachment_invalid", "图片无法解码。")
    var scaled: Bitmap? = null
    try {
        val ratio = minOf(1.0, maxEdge.toDouble() / maxOf(original.width, original.height))
        scaled = if (ratio < 1.0) Bitmap.createScaledBitmap(original,
            maxOf(1, (original.width * ratio).roundToInt()), maxOf(1, (original.height * ratio).roundToInt()), true) else original
        val output = ByteArrayOutputStream()
        if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, output)) throw java.io.IOException()
        return output.toByteArray().also {
            if (it.size > ATTACHMENT_LIMIT) throw AppFailure("attachment_limit", "转换后的图片超过 8 MiB。")
        }
    } finally {
        if (scaled !== original) scaled?.recycle()
        original.recycle()
    }
}
