package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** Attachment is decoded from the mapped ZIP only when Storage copies it, so a
 *  large archive does not hold every original in the heap at once. */
internal class ImportOriginal(val attachmentId: String, val name: String, val mime: String,
                              private val loader: () -> ByteArray) {
    val bytes: ByteArray get() = loader()
}
internal data class ImportPlan(val preview: ImportPreview, val originals: List<ImportOriginal>)

/** Pure helpers. Never interpret URL/basename as an export_path or perform external reads. */
internal object ImportMedia {
    const val MAX_BYTES = 8 * 1024 * 1024
    data class Reference(val name: String, val mime: String, val path: String?)

    fun safePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 1024 || path != Normalizer.normalize(path, Normalizer.Form.NFC)) return false
        if (path.any { it == '\\' || it == ':' || it == '%' || it.code < 32 || it.code == 127 || Character.getType(it) == Character.FORMAT.toInt() }) return false
        return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && !it.endsWith('.') && !it.endsWith(' ') }
    }
    fun exportPath(chatId: String, raw: String): String {
        if (!safePath(raw) || !raw.startsWith("chat_sessions/${chatId}_files/")) Wire.fail("import_zip")
        return raw
    }
    fun references(fragment: JSONObject, chatId: String, placeholder: Boolean = true): List<Reference> {
        val result = mutableListOf<Reference>()
        var nodes = 0
        fun walk(value: Any, depth: Int) {
            if (++nodes > 4096 || depth > 16) Wire.fail("import_limit")
            when (value) {
                is JSONObject -> {
                    if (value.has("export_path")) {
                        val path = if (value.isNull("export_path")) null else Wire.string(value, "export_path").takeIf { it.isNotBlank() }?.let { exportPath(chatId, it) }
                        val name = Wire.string(value, "name", Wire.string(value, "file_name", Wire.string(value, "filename", path?.substringAfterLast('/') ?: "导入附件")))
                        val mime = Wire.string(value, "mime", Wire.string(value, "mime_type", Wire.string(value, "content_type")))
                        result.add(Reference(name.filter { it.code >= 32 && it != '/' && it != '\\' }.take(240).ifBlank { "导入附件" }, mime, path))
                    } else value.keys().forEach { walk(value.get(it), depth + 1) }
                }
                is JSONArray -> (0 until value.length()).forEach { walk(value.get(it), depth + 1) }
            }
        }
        walk(fragment, 0)
        if (result.size > 1024) Wire.fail("import_limit")
        return result.ifEmpty { listOf(Reference("导入附件", "application/octet-stream", null)) }
    }
}
