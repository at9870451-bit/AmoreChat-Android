package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxTextTest {
    private fun docx(xml: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(xml.toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test fun extractsParagraphsAndTabsWithoutMarkup() {
        val text = DocxText.extract(docx("""<?xml version="1.0"?><w:document xmlns:w="w"><w:body>
            <w:p><w:r><w:t>合成 DOCX 正文</w:t></w:r></w:p>
            <w:p><w:r><w:t>second line</w:t><w:tab/><w:t>tail</w:t></w:r></w:p>
            </w:body></w:document>"""))
        assertTrue(text.contains("合成 DOCX 正文"))
        assertTrue(text.contains("second line\ttail"))
        assertEquals(2, text.lines().filter { it.isNotBlank() }.size)
    }

    @Test fun rejectsMissingDocumentXml() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> zip.putNextEntry(ZipEntry("other.xml")); zip.write(1); zip.closeEntry() }
        assertTrue(runCatching { DocxText.extract(out.toByteArray()) }.isFailure)
    }
}
