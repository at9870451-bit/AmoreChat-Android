package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** XML text extraction from a user-selected DOCX; no external parser or converter. */
internal object DocxText {
    const val MAX_XML = 16 * 1024 * 1024

    fun extract(bytes: ByteArray): String {
        var xml: ByteArray? = null
        ZipInputStream(bytes.inputStream().buffered()).use { zip ->
            var entries = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > 4096) Wire.fail("attachment_limit")
                if (entry.name == "word/document.xml") {
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > MAX_XML) Wire.fail("attachment_limit")
                        out.write(buffer, 0, n)
                    }
                    xml = out.toByteArray()
                    break
                }
                zip.closeEntry()
            }
        }
        val source = xml ?: Wire.fail("attachment_invalid")
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(StringReader(decode(source)))
        val result = StringBuilder()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name.substringAfter(':')) {
                    "t" -> inText = true
                    "tab" -> result.append('\t')
                    "br", "cr" -> result.append('\n')
                }
                XmlPullParser.TEXT -> if (inText) result.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name.substringAfter(':')) {
                    "t" -> inText = false
                    "p" -> if (result.isNotEmpty() && result.last() != '\n') result.append('\n')
                }
            }
            event = parser.next()
        }
        val value = result.toString().trim()
        if (value.isEmpty()) Wire.fail("attachment_invalid")
        return value
    }

    private fun decode(bytes: ByteArray): String {
        val text = Wire.utf8(bytes).removePrefix("\uFEFF")
        if (text.any { it.code < 32 && it !in "\r\n\t" }) Wire.fail("attachment_invalid")
        return text
    }
}
