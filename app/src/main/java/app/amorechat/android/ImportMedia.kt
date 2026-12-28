package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.text.Normalizer

/** Lazy, exact export_path reference. The picker file stays alive until Storage finishes staging. */
internal class ImportOriginal(val attachmentId: String, val name: String, val mime: String,
                             private val write: (OutputStream) -> Unit) {
    fun copyTo(output: OutputStream) = write(output)
}
internal data class ImportPlan(val preview: ImportPreview, val originals: List<ImportOriginal>)

/** Pure helpers. Never interpret URL/basename as an export_path or perform external reads. */
internal object ImportMedia {
    // Extraction is optional: this only bounds text embedded in a message, never original-file preservation.
    const val INLINE_TEXT_BYTES = 8L * 1024 * 1024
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
    fun references(fragment: JSONObject, chatId: String): List<Reference> {
        val result = mutableListOf<Reference>()
        fun walk(value: Any, depth: Int) {
            if (depth > 64) Wire.fail("import_invalid")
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
        return result.ifEmpty { listOf(Reference("导入附件", "application/octet-stream", null)) }
    }
}
