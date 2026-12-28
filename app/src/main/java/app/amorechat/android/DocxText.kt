package app.amorechat.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Node

/** XML text extraction from a user-selected DOCX; no external parser or converter. */
internal object DocxText {
    const val MAX_XML = 16 * 1024 * 1024

    fun extract(bytes: ByteArray): String = bytes.inputStream().buffered().use(::extract)

    fun extract(file: java.io.File): String = file.inputStream().buffered().use(::extract)

    private fun extract(input: java.io.InputStream): String {
        var xml: ByteArray? = null
        ZipInputStream(input).use { zip ->
            var entries = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > 4096) Wire.fail("attachment_limit")
                if (entry.name.trimStart('/').equals("word/document.xml", ignoreCase = true)) {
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
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(decode(source).toByteArray()))
        val result = StringBuilder()
        fun walk(node: Node) {
            var child = node.firstChild
            while (child != null) {
                if (child.nodeType == Node.ELEMENT_NODE) {
                    when (child.localName ?: child.nodeName.substringAfter(':')) {
                        "t" -> result.append(child.textContent)
                        "tab" -> result.append('\t')
                        "br", "cr" -> result.append('\n')
                        "p" -> { walk(child); if (result.isNotEmpty() && result.last() != '\n') result.append('\n') }
                        else -> walk(child)
                    }
                } else if (child.nodeType == Node.TEXT_NODE && node.localName == "t") {
                    result.append(child.nodeValue)
                }
                child = child.nextSibling
            }
        }
        walk(document.documentElement)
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
