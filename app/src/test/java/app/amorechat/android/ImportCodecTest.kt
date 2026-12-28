package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportCodecTest {
    @get:Rule val temporary = TemporaryFolder()
    private val whenText = "2026-01-01T00:00:00Z"
    private fun message(id: Long, parent: Long?, role: String, type: String, text: String, status: String = "FINISHED") =
        JSONObject().put("id", id).put("parent_id", parent ?: JSONObject.NULL).put("role", role).put("status", status)
            .put("inserted_at", whenText).put("fragments", JSONArray().put(JSONObject().put("type", type).put("content", text)))
    private fun session(branch: Boolean = false): JSONObject {
        val messages = JSONArray().put(message(1, null, "USER", "REQUEST", "问题"))
            .put(message(2, 1, "ASSISTANT", "RESPONSE", "部分回复", "WIP"))
        if (branch) messages.put(message(3, 1, "ASSISTANT", "RESPONSE", "另一个分支"))
        return JSONObject().put("id", "synthetic-session").put("title", "合成 DeepSeek")
            .put("inserted_at", whenText).put("updated_at", whenText).put("current_message_id", 2)
            .put("messages", messages)
    }
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip -> entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
        } }
        return output.toByteArray()
    }
    private fun official(s: JSONObject, vararg media: Pair<String, ByteArray>): ByteArray = zip(
        "manifest.json" to """{"export_format_version":3}""".toByteArray(),
        "chat_session_index.json" to JSONArray().put(JSONObject().put("id", "synthetic-session")
            .put("inserted_at", whenText).put("updated_at", whenText).put("message_count", s.getJSONArray("messages").length())).toString().toByteArray(),
        "chat_sessions/synthetic-session.json" to s.toString().toByteArray(),
        "user.json" to """{"token":"SYNTHETIC_ACCOUNT_NEVER_IMPORT"}""".toByteArray(), *media)

    @Test fun ownExportRebuildsMessagesAndIsIdempotent() {
        val a = Archive(listOf(ChatSession("s", messages = listOf(ChatMessage("m", "user", "合成消息", createdAt = 1,
            attachments = listOf(Attachment("a", "photo.jpg", "image/jpeg", "/synthetic/private.jpg", "说明")))))))
        val bytes = ArchiveCodec.encode(a, portable = true)
        val preview = ImportCodec.prepare(bytes, "export.json")
        assertEquals("m", preview.sessions.single().messages.single().id)
        assertEquals("", preview.sessions.single().messages.single().attachments.single().localPath)
        assertTrue(preview.sessions.single().messages.single().attachments.single().missing)
        val second = ImportCodec.prepare(bytes, "another-name.json", preview.sessions)
        assertTrue(second.sessions.isEmpty())
        assertEquals(1, second.duplicates)
    }
    @Test fun iosSwiftReferenceDatesStatusesAndMissingImages() {
        val json = """[{"id":"00000000-0000-4000-8000-000000000001","title":"iOS合成","isPinned":true,"draft":"草稿","updatedAt":0,"draftAttachments":[],"messages":[{"id":"00000000-0000-4000-8000-000000000002","role":"assistant","content":"部分","reasoning":"思考","createdAt":1.5,"status":"streaming","attachments":[{"id":"a","name":"photo.jpg","localURL":"file:///private/never-read.jpg","type":"image/jpeg"}]}]}]"""
        val s = ImportCodec.prepare(json.toByteArray(), "sessions.json").sessions.single()
        assertEquals(978307200000L, s.updatedAt)
        assertEquals(978307201500L, s.messages.single().createdAt)
        assertEquals("failed", s.messages.single().status)
        assertEquals(ArchiveCodec.INTERRUPTED, s.messages.single().failure)
        val image = s.messages.single().attachments.single { !it.localOnly }
        assertEquals("", image.localPath)
        assertTrue(image.missing)
        assertTrue(s.messages.single().attachments.single { it.localOnly }.text.contains("localURL"))
    }
    @Test fun officialLongChatAndBranchesStayOneDeterministicConversation() {
        val bytes = official(session(branch = true))
        val preview = ImportCodec.prepare(bytes, "synthetic.zip")
        assertEquals(1, preview.sessions.size)
        val only = preview.sessions.single()
        assertEquals(listOf("user", "assistant"), only.messages.map { it.role })
        assertEquals("failed", only.messages.last().status)
        assertEquals(ArchiveCodec.INTERRUPTED, only.messages.last().failure)
        assertTrue(only.title == "合成 DeepSeek")
        assertTrue(preview.warnings.any { it.contains("历史编辑分支") })
        assertEquals(preview, ImportCodec.prepare(bytes, "renamed.zip"))
        assertEquals(1, ImportCodec.prepare(bytes, "synthetic.zip", preview.sessions).duplicates)
        assertFalse(preview.toString().contains("SYNTHETIC_ACCOUNT_NEVER_IMPORT"))
    }
    @Test fun unknownToolAndRiskFragmentsNeverBecomeContext() {
        val s = session()
        val fragments = s.getJSONArray("messages").getJSONObject(1).getJSONArray("fragments")
        for (type in listOf("TOOL", "RISK", "TEMPLATE", "FUTURE")) fragments.put(JSONObject().put("type", type).put("content", "SYNTHETIC_NON_CONTEXT"))
        fragments.put(JSONObject().put("type", "FILE").put("url", "https://example.invalid/never-fetch"))
        val preview = ImportCodec.prepare(official(s), "test.zip")
        val message = preview.sessions.single().messages.last()
        assertEquals("部分回复", message.content)
        assertFalse(message.reasoning.contains("SYNTHETIC_NON_CONTEXT"))
        val metadata = message.attachments.single { it.localOnly }
        assertEquals("application/json", metadata.mime)
        assertEquals(s.getJSONArray("messages").getJSONObject(1).toString(), metadata.text)
        assertTrue(message.attachments.single { !it.localOnly }.missing)
        assertTrue(preview.warnings.isNotEmpty())
    }
    @Test fun roleMismatchesAndInvalidParentAndHugeIDFailClosed() {
        val badRole = session().also { it.getJSONArray("messages").getJSONObject(1).put("role", "tool") }
        invalid(official(badRole))
        val badParent = session().also { it.getJSONArray("messages").getJSONObject(1).put("parent_id", 999) }
        invalid(official(badParent))
        val mismatch = session().also { it.getJSONArray("messages").getJSONObject(1).getJSONArray("fragments").getJSONObject(0).put("type", "REQUEST") }
        invalid(official(mismatch))
        val huge = session().toString().replace("\"id\":1", "\"id\":9223372036854775808")
        invalid(huge.toByteArray(), "messages.json")
    }
    @Test fun flatConversationsZipSkipsSystemAndToolsWithoutFetchingLinks() {
        val conversations = """[{"id":"flat","title":"合成","messages":[{"role":"system","content":"SYNTHETIC_NON_CONTEXT"},{"role":"user","content":"问题"},{"role":"tool","content":"SYNTHETIC_NON_CONTEXT"},{"role":"assistant","content":"回复","status":"TIMEOUT"}]}]"""
        val preview = ImportCodec.prepare(zip("conversations.json" to conversations.toByteArray()), "flat.zip")
        assertEquals(listOf("user", "assistant"), preview.sessions.single().messages.map { it.role })
        assertEquals("failed", preview.sessions.single().messages.last().status)
        assertFalse(preview.toString().contains("SYNTHETIC_NON_CONTEXT"))
    }
    @Test fun officialMediaUsesExactExportPathAndSharedBranchesKeepStableAttachmentIds() {
        val s = session(branch = true)
        val path = "chat_sessions/synthetic-session_files/original.txt"
        s.getJSONArray("messages").getJSONObject(0).getJSONArray("fragments").put(JSONObject()
            .put("type", "FILE").put("file", JSONObject().put("name", "original.txt").put("mime_type", "text/plain").put("export_path", path)))
        val original = "合成原件 UTF-8".toByteArray()
        val bytes = official(s, path to original)
        val plan = ImportCodec.plan(bytes, "fixture.zip")
        assertEquals(1, plan.originals.size)
        val staged = File(temporary.root, "verified-original.txt")
        staged.outputStream().use { plan.originals.single().copyTo(it) }
        assertArrayEquals(original, staged.readBytes())
        val ids = plan.preview.sessions.map { it.messages.first().attachments.single { a -> !a.localOnly }.id }
        assertEquals(1, ids.distinct().size)
        assertEquals(plan.originals.single().attachmentId, ids.first())
        assertTrue(ImportCodec.plan(bytes, "renamed.zip", plan.preview.sessions).originals.isEmpty())
        assertTrue(ImportCodec.plan(official(s, path.replace("original", "other") to original), "missing.zip").originals.isEmpty())
    }
    @Test fun exportPathsRejectTraversalForeignSessionAndNetworkEvenWhenEntryMissing() {
        for (path in listOf("../secret", "/private/x", "https://example.invalid/x", "chat_sessions/foreign_files/a.png", "chat_sessions/synthetic-session_files/%2e%2e/a")) {
            val s = session()
            s.getJSONArray("messages").getJSONObject(0).getJSONArray("fragments").put(JSONObject()
                .put("type", "IMAGE").put("export_path", path))
            invalid(official(s))
        }
    }

    private fun invalid(bytes: ByteArray, name: String = "synthetic.zip") {
        try { ImportCodec.prepare(bytes, name); fail("expected AppFailure") }
        catch (e: AppFailure) { assertNull(e.cause); assertFalse(e.message.contains("synthetic-session")) }
    }

    @Test fun markdownFileImportsAsSession() {
        val mdContent = "# 标题\n\n这是一个Markdown文件。\n\n- 项目1\n- 项目2"
        val preview = ImportCodec.prepare(mdContent.toByteArray(), "test.md")
        assertEquals(1, preview.sessions.size)
        val session = preview.sessions.single()
        assertEquals(1, session.messages.size)
        assertEquals("user", session.messages.single().role)
        assertEquals(mdContent, session.messages.single().content)
        assertTrue(session.title.contains("test"))
        assertTrue(preview.warnings.any { it.contains("Markdown") })
    }

    @Test fun markdownKeepsRolesAndDoesNotSplitFencedCode() {
        val md = "\uFEFF# 导出对话\r\n\r\n## 用户\r\n第一条\r\n```\r\n助手：这是代码\r\n```\r\n\r\n**Assistant:** 第二条\r\n- 保留 Markdown\r\n"
        val file = File(temporary.root, "opaque-picker-id").apply { writeText(md) }
        val preview = ImportCodec.planFile(file, "选择文件.MARKDOWN").preview
        val session = preview.sessions.single()
        assertEquals("导出对话", session.title)
        assertEquals(listOf("user", "assistant"), session.messages.map { it.role })
        assertEquals("第一条\r\n```\r\n助手：这是代码\r\n```", session.messages.first().content)
        assertEquals("第二条\r\n- 保留 Markdown", session.messages.last().content)
        assertEquals(1, ImportCodec.planFile(file, "重命名.md", preview.sessions).preview.duplicates)
    }

    @Test fun ordinaryZipBelongsInComposerNotHistory() {
        val regularZip = zip("readme.txt" to "Synthetic attachment".toByteArray())
        try {
            ImportCodec.prepare(regularZip, "regular.zip")
            fail("A ZIP containing ordinary files is not a conversation export")
        } catch (e: AppFailure) {
            assertEquals("import_attachment_zip", e.kind)
        }
    }
}
