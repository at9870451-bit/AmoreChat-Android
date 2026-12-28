package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipAttachmentWireTest {
    @get:Rule val folder = TemporaryFolder()
    private val model = ModelProfile(name="test", model="test", baseUrl="https://api.example.com")
    private fun archive(file: File, vararg members: Pair<String, ByteArray>) {
        ZipOutputStream(file.outputStream()).use { z -> for ((name, data) in members) {
            z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry()
        } }
    }
    private fun stored(vararg members: Pair<String, ByteArray>): Attachment {
        val id = UUID.randomUUID().toString(); val zip=File(folder.root,"$id.zip")
        archive(zip,*members); ZipAttachmentText.extract(SafeImportZip.map(zip),ZipAttachmentText.sidecar(zip))
        return Attachment(id,"材料.zip",ZipAttachmentText.MIME,zip.path)
    }
    private suspend fun text(q: String, a: Attachment): String {
        val request=ChatRequest(model,listOf(ChatMessage(role="user",content=q,attachments=listOf(a))),false,false)
        val wire=wireChatBody(request,folder.root,""); val sink=Buffer();wire.writeTo(sink)
        assertEquals(wire.contentLength(),sink.size)
        val raw=sink.readUtf8();assertFalse(raw.contains(folder.root.path));assertFalse(raw.contains("__amore_zip_"))
        return JSONObject(raw).getJSONArray("messages").getJSONObject(0).getString("content")
    }
    @Test fun archivedTextIsSentFromDiskNotCompressedAndNotTruncated() = runBlocking {
        val sample="行\n\"quote\" \\ tab\t ☃️𠮷";val large=(1..120_000).joinToString("\n") { "$it: 资料" }
        val a=stored("nested/资料.md" to sample.toByteArray(),"long.csv" to large.toByteArray(),
            "x.png" to byteArrayOf(1,2),"bad.txt" to byteArrayOf(0xc3.toByte(),0x28))
        assertEquals("",a.text);assertTrue(File(a.localPath).isFile)
        val t=text("请读附件",a);assertTrue(t.contains(sample));assertTrue(t.contains(large));assertTrue(t.contains("nested/资料.md"));assertFalse(t.contains("x.png"));assertFalse(t.contains("bad.txt"))
    }
    @Test fun sectionsRoundTripAllUtf8WithoutDuplicates()=runBlocking {
        val a=stored("问答.txt" to "𠮷\n\"你好\"\\\t".repeat(128).toByteArray())
        val original=ZipAttachmentText.ownedText(folder.root,a).readText()
        val sections = mutableListOf<String>()
        for (i in 1..13) {
            sections += text("@zip $i/13\n请阅读", a)
                .substringAfter("段]\n").substringBeforeLast("\n[/ZIP 附件]")
        }
        val selected = sections.joinToString("")
        assertEquals(original,selected)
    }
    @Test fun badTextDoesNotPublishPartialFile() {
        val zip=folder.newFile("a.zip"); val output=File(folder.root,"result.ziptext")
        archive(zip,"binary.txt" to byteArrayOf(0,81))
        assertThrows(AppFailure::class.java){ZipAttachmentText.extract(SafeImportZip.map(zip),output)}
        assertFalse(output.exists());assertFalse(folder.root.listFiles()!!.any{it.name.endsWith(".part")})
    }
    @Test fun noImplicitContextCharacterOrHistoryCountDrop()=runBlocking {
        val last="终点".repeat(315_000)
        val messages=(1..209).map { ChatMessage(role=if(it%2==1)"user" else "assistant",content="m$it") }+ChatMessage(role="assistant",content=last)
        val wire=wireChatBody(ChatRequest(model,messages,false,false),folder.root,"");val b=Buffer();wire.writeTo(b)
        val array=JSONObject(b.readUtf8()).getJSONArray("messages");assertEquals(210,array.length());assertEquals(last,array.getJSONObject(209).getString("content"))
    }
}
