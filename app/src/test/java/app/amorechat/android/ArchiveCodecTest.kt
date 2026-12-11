package app.amorechat.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArchiveCodecTest {
    private fun sample(status: String = "done") = Archive(
        sessions = listOf(ChatSession("s", "合成会话", listOf(ChatMessage("m", "assistant", "合成正文 🌱", "推理",
            Long.MAX_VALUE, status, if (status == "failed") "请求未成功" else "",
            listOf(Attachment("a", "图片.jpg", "image/jpeg", "/private/synthetic.jpg", "附件说明")),
            listOf(WebSource("合成来源", "https://example.invalid/doc")))), Long.MIN_VALUE, "草稿", true)),
        models = listOf(ModelProfile("model", "合成模型", "https://example.invalid/v1", "synthetic", maxOutput = 8192)),
        selectedSessionId = "s", preferences = Preferences(selectedModelId = "model", avatarPath = "/private/avatar.jpg"))

    @Test fun jsonRoundTripAndExactLongs() {
        val archive = sample()
        assertEquals(archive, ArchiveCodec.decode(ArchiveCodec.encode(archive)))
        assertEquals(Long.MAX_VALUE, ArchiveCodec.decode(ArchiveCodec.encode(archive)).sessions[0].messages[0].createdAt)
    }
    @Test fun streamingRecoversAsFailedNeverDone() {
        val restored = ArchiveCodec.decode(ArchiveCodec.encode(sample("streaming"))).sessions[0].messages[0]
        assertEquals("failed", restored.status)
        assertEquals(ArchiveCodec.INTERRUPTED, restored.failure)
        assertEquals("合成正文 🌱", restored.content)
        assertEquals("推理", restored.reasoning)
    }
    @Test fun failedStatusSurvivesRoundTrip() {
        assertEquals(sample("failed"), ArchiveCodec.decode(ArchiveCodec.encode(sample("failed"))))
    }
    @Test fun portableExportNeverIncludesPathsOrCredentialFields() {
        val text = ArchiveCodec.encode(sample(), portable = true).toString(Charsets.UTF_8)
        assertFalse(text.contains("/private/"))
        for (key in listOf("apiKey", "token", "refreshToken", "password", "account")) assertFalse(text.contains("\"$key\""))
        val exported = ArchiveCodec.decode(text.toByteArray())
        assertTrue(exported.sessions[0].messages[0].attachments[0].missing)
        assertEquals("", exported.sessions[0].messages[0].attachments[0].localPath)
        assertEquals("附件说明", exported.sessions[0].messages[0].attachments[0].text)
        assertEquals("", exported.preferences.avatarPath)
        assertTrue(JSONObject(text).has("notice"))
    }
    @Test fun malformedOverlongAndAmbiguousJsonFailsWithoutRawContent() {
        val template = ArchiveCodec.encode(sample()).toString(Charsets.UTF_8)
        for (replacement in listOf("9223372036854775808", "99999999999999999999999999999999999999", "1e40", "NaN")) {
            failure(template.replace(Long.MAX_VALUE.toString(), replacement))
        }
        failure("{\"format\":\"amorechat-android-v1\"}")
        failure("{\"sessions\":[],\"sessions\":[]}")
        failure("{unquoted:'RAW_SYNTHETIC_SECRET'}")
        failure(template + " trailing")
        failure(template.replace("\"role\":\"assistant\"", "\"role\":\"tool\""))
        failure(template.replace("\"status\":\"done\"", "\"status\":\"mystery\""))
        failure(template.replace("https://example.invalid/v1", "https://name:RAW_SYNTHETIC_SECRET@example.invalid/v1"))
    }
    @Test fun strictUtf8AndNestingAreBounded() {
        try { ArchiveCodec.decode(byteArrayOf(0xc3.toByte(), 0x28)); fail() } catch (e: AppFailure) { assertNull(e.cause) }
        failure("[".repeat(70) + "0" + "]".repeat(70))
    }
    @Test fun syntacticallyValidButMissingMessagesIsNotAnEmptyHistory() {
        failure("""{"format":"amorechat-android-v1","models":[],"preferences":{},"sessions":[{"id":"s"}]}""")
    }
    @Test fun expandedFieldsRoundTripAndCompactionExportIsOptIn() {
        val old = sample()
        val cache = CompactionState("摘要", listOf("m"), "not-verified-by-codec", "m")
        val a = old.copy(sessions = old.sessions.map { s -> s.copy(compaction = cache, marketPrompt = "【合成人设】\n背景", messages = s.messages.map { m ->
            m.copy(vote = -1, reasoningMillis = Long.MAX_VALUE, attachments = m.attachments +
                Attachment("meta", "metadata.json", "application/json", text = """{"tool":"合成"}""", localOnly = true))
        }) }, preferences = old.preferences.copy(language = "en", voiceName = "voice", muted = false, backgroundRefresh = true),
            models = old.models.map { it.copy(thinkingProtocol = "openai") })
        assertEquals(a, ArchiveCodec.decode(ArchiveCodec.encode(a)))
        assertNull(ArchiveCodec.decode(ArchiveCodec.encode(a, portable = true)).sessions.single().compaction)
        assertEquals(cache, ArchiveCodec.decode(ArchiveCodec.encode(a, portable = true, includeCompaction = true)).sessions.single().compaction)
        val root = JSONObject(ArchiveCodec.encode(old).toString(Charsets.UTF_8))
        val p = root.getJSONObject("preferences")
        listOf("language", "voiceName", "muted", "backgroundRefresh").forEach { p.remove(it) }
        root.getJSONArray("models").getJSONObject(0).remove("thinkingProtocol")
        assertEquals(old, ArchiveCodec.decode(root.toString().toByteArray()))
    }
    @Test fun summaryProvenanceAndDoubleSettingsRoundTripWithoutChangingOriginals() {
        val old=sample()
        val cache=CompactionState("summary",listOf("m"),"digest","m",listOf("m"),"source-digest","stable-model",123L)
        val model=old.models.single()
        val settings=SummaryPreferences.save("",model,SummarySettings(contextKi=512,threshold=.8))
        val archive=old.copy(sessions=old.sessions.map { it.copy(compaction=cache) },preferences=old.preferences.copy(summaryJson=settings))
        val decoded=ArchiveCodec.decode(ArchiveCodec.encode(archive))
        assertEquals(archive,decoded)
        assertEquals(old.sessions.single().messages,decoded.sessions.single().messages)
        assertEquals(.8,SummaryPreferences.settings(decoded.preferences.summaryJson,model).threshold,0.0)
        val legacy=ArchiveCodec.compaction(cache)
        listOf("sourceIds","sourceDigest","modelId","createdAt").forEach { legacy.remove(it) }
        val recovered=ArchiveCodec.readCompaction(JSONObject().put("compaction",legacy))!!
        assertTrue(recovered.sourceIds.isEmpty());assertEquals("",recovered.sourceDigest)
        assertEquals("summary",recovered.summary)
    }
    @Test fun portableMetadataStripsPathsAndCredentialsWithoutChangingLocalCopy() {
        val raw = """{"export_path":"chat_sessions/s_files/a.png","token":"SYNTHETIC_SECRET","unknown":{"localURL":"file:///private/x","risk":"keep"}}"""
        val a = Archive(listOf(ChatSession("s", messages = listOf(ChatMessage("m", "user", attachments = listOf(
            Attachment("meta", "metadata.json", "application/json", text = raw, localOnly = true)))))))
        assertEquals(raw, ArchiveCodec.decode(ArchiveCodec.encode(a)).sessions.single().messages.single().attachments.single().text)
        val exported = ArchiveCodec.encode(a, portable = true).toString(Charsets.UTF_8)
        assertFalse(exported.contains("SYNTHETIC_SECRET"))
        assertFalse(exported.contains("/private/"))
        assertFalse(exported.contains("export_path"))
        assertTrue(exported.contains("keep"))
    }
    @Test fun iosSessionArrayUsesReferenceDatesAndKeepsCommonFields() {
        val a = Archive(listOf(ChatSession("00000000-0000-4000-8000-000000000001", messages = listOf(
            ChatMessage("00000000-0000-4000-8000-000000000002", "assistant", "合成", createdAt = 978307201500L,
                vote = 1, reasoningMillis = 42)), updatedAt = 978307200000L, pinned = true)))
        val bytes = ArchiveCodec.encodeIos(a)
        val s = ImportCodec.prepare(bytes, "ios.json").sessions.single()
        assertEquals(a.sessions.single().id, s.id)
        assertEquals(a.sessions.single().updatedAt, s.updatedAt)
        assertEquals(a.sessions.single().messages.single().createdAt, s.messages.single().createdAt)
        assertEquals(1, s.messages.single().vote)
        assertEquals(42L, s.messages.single().reasoningMillis)
        assertTrue(s.pinned)
    }

    @Test fun draftsAndSemanticModelIdentityAreDurableAndPortable() {
        val file=Attachment(name="draft.txt",mime="text/plain",localPath="/private/draft.txt",text="full draft")
        val a=Archive(sessions=listOf(ChatSession(id="draft",draft="unsent",draftAttachments=listOf(file))),
            models=listOf(ModelProfile(name="local",baseUrl="https://example.invalid/v1",model="x",thinkingProtocol="openrouter",stableModel="semantic")),
            preferences=Preferences(language="zh-Hant",selectedServerModel="semantic"))
        assertEquals(a,ArchiveCodec.decode(ArchiveCodec.encode(a)))
        val portable=ArchiveCodec.decode(ArchiveCodec.encode(a,portable=true))
        assertEquals("",portable.sessions.single().draftAttachments.single().localPath)
        assertTrue(portable.sessions.single().draftAttachments.single().missing)
        assertEquals("full draft",portable.sessions.single().draftAttachments.single().text)
        assertEquals("semantic",portable.preferences.selectedServerModel)
        assertEquals("semantic",portable.models.single().stableModel)
    }
    private fun failure(json: String) {
        try { ArchiveCodec.decode(json.toByteArray(Charsets.UTF_8)); fail("expected AppFailure") }
        catch (e: AppFailure) {
            assertFalse(e.message.contains("RAW_SYNTHETIC_SECRET"))
            assertNull(e.cause)
        }
    }

    @Test fun replyVersionsSnapshotAndSelectedIndexSurviveLocalSaveAndExport() {
        val old = ChatMessage(role = "assistant", content = "old", reasoning = "reason", status = "failed", failure = "interrupted",
            attachments = listOf(Attachment(name = "file.txt", mime = "text/plain", localPath = "/private/note", text = "text")),
            sources = listOf(WebSource("doc", "https://example.invalid")), vote = -1, reasoningMillis = 412)
        val latest = ChatPolicy.nextReply(old).copy(status = "done", content = "new")
        val selected = ChatPolicy.selectReply(latest, 0)!!
        val session = ChatSession(messages = listOf(ChatMessage(role = "user", content = "q"), selected), isEditSnapshot = true)
        val archive = Archive(listOf(session))
        val restored = ArchiveCodec.decode(ArchiveCodec.encode(archive))
        assertEquals(archive, restored)
        assertEquals(latest, ChatPolicy.selectReply(restored.sessions.single().messages.last(), 1))
        val portable = ArchiveCodec.encode(archive, portable = true)
        assertFalse(portable.toString(Charsets.UTF_8).contains("/private/note"))
        assertEquals(2, ArchiveCodec.decode(portable).sessions.single().messages.last().replyVersionCount)
        val interrupted = ArchiveCodec.decode(ArchiveCodec.encode(Archive(listOf(session.copy(messages = listOf(ChatPolicy.nextReply(latest)))))))
        val reply = interrupted.sessions.single().messages.single()
        assertEquals("failed", reply.status)
        assertEquals(ArchiveCodec.INTERRUPTED, reply.failure)
        assertEquals("old", ChatPolicy.selectReply(reply, 0)!!.content)
    }

    @Test fun oldCachedServerProfilesMigrateBeforeStrictEndpointValidation() {
        val profile = ModelProfile("server:42", "Server", SERVER_MODEL_BASE, "42", server = true, stableModel = "stable")
        val archive = Archive(models = listOf(profile), preferences = Preferences(selectedModelId = profile.id, selectedServerModel = "stable"))
        val json = ArchiveCodec.encode(archive).toString(Charsets.UTF_8)
        for (legacy in listOf("http://www.daykai.asia/api/v1/ai", "https://www.daykai.asia/api/v1/ai/")) {
            val edited = json.replace(SERVER_MODEL_BASE, legacy)
            assertEquals(archive, ArchiveCodec.decode(edited.toByteArray()))
            assertEquals(archive, ArchiveCodec.decode(ArchiveCodec.encode(archive.copy(models = listOf(profile.copy(baseUrl = legacy))))))
        }
        failure(json.replace(SERVER_MODEL_BASE, "http://www.daykai.asia.evil.invalid/api/v1/ai"))
        failure(json.replace(SERVER_MODEL_BASE, "http://www.daykai.asia/api/v1/ai").replace("\"server\":true", "\"server\":false"))
    }
}
