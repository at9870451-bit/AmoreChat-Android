package app.amorechat.android

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.Writer
import kotlin.coroutines.cancellation.CancellationException

/** Call on Dispatchers.IO after Application initialises PDFBoxResourceLoader. No OCR/network/logging. */
internal object PdfText {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_CHARS = 2 * 1024 * 1024
    const val MAX_PAGES = 2048

    fun extract(bytes: ByteArray): String {
        if (bytes.size > MAX_BYTES) throw AppFailure("attachment_limit", "PDF 不能超过 8 MiB。")
        return guarded { PDDocument.load(bytes) }
    }

    fun extract(file: java.io.File): String {
        if (file.length() > MAX_BYTES) throw AppFailure("attachment_limit", "PDF 不能超过 8 MiB。")
        return guarded { PDDocument.load(file) }
    }

    private inline fun guarded(load: () -> PDDocument): String = try {
        load().use { document ->
            if (document.isEncrypted) throw AppFailure("pdf_encrypted", "PDF 已加密；请先在本机解密后重新选择。")
            if (document.numberOfPages > MAX_PAGES) throw AppFailure("pdf_limit", "PDF 超过 2048 页，未提取文字。")
            val output = StringBuilder()
            val writer = object : Writer() {
                override fun write(buffer: CharArray, offset: Int, length: Int) {
                    if (length > MAX_CHARS - output.length) throw AppFailure("pdf_limit", "PDF 提取文字超过 2 Mi 字符上限。")
                    output.append(buffer, offset, length)
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
            PDFTextStripper().apply { sortByPosition = true }.writeText(document, writer)
            output.toString().trim().also {
                if (it.isBlank()) throw AppFailure("pdf_no_text", "PDF 没有可提取文字，可能是扫描件；本机未执行 OCR，也未上传原件。")
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AppFailure) {
        throw e
    } catch (_: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
        throw AppFailure("pdf_encrypted", "PDF 需要密码；请先在本机解密后重新选择。")
    } catch (_: Exception) {
        throw AppFailure("pdf_invalid", "PDF 无法解析；可能已损坏或格式不受支持，未上传任何内容。")
    }
}
