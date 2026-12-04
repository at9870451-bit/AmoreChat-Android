package app.amorechat.android

import java.io.File

/** Converts a downloaded public document into model context. Files remain the source of truth. */
internal object MarketDocuments {
    fun text(file: File, name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "txt", "text", "md", "markdown", "json" -> {
                if (file.length() > 16L * 1024 * 1024) throw AppFailure("too_large", "文本超过 16 MiB，无法注入。")
                val value = Wire.utf8(file.readBytes()).removePrefix("\uFEFF")
                if (value.any { it.code < 32 && it !in "\r\n\t" }) throw AppFailure("attachment_invalid", "文件不是有效 UTF-8 文本。")
                if (ext == "json") ContextJson.readable(value) else value
            }
            "docx" -> DocxText.extract(file.readBytes())
            "pdf" -> PdfText.extract(file.readBytes())
            else -> throw AppFailure("attachment_invalid", "该文件可保存到本地，但暂不能注入为上下文。")
        }
    }
}
