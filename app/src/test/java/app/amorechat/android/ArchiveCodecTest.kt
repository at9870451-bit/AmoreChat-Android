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
    private fun failure(json: String) {
        try { ArchiveCodec.decode(json.toByteArray(Charsets.UTF_8)); fail("expected AppFailure") }
        catch (e: AppFailure) {
            assertFalse(e.message.contains("RAW_SYNTHETIC_SECRET"))
            assertNull(e.cause)
        }
    }
}
