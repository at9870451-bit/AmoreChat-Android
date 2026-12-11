package app.amorechat.android

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.CookieJar
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    private fun failure(kind: String, action: () -> Unit) {
        try { action(); fail("Expected $kind") } catch (e: AppFailure) {
            assertEquals(kind, e.kind); assertNull(e.cause)
            assertFalse(e.message.contains("SYNTHETIC_SECRET")); assertFalse(e.message.contains("example.com"))
        }
    }
    @Test fun onlyExactJsonStatusAndCodeCanAffectAccount() {
        assertEquals("unauthorized", responseFailure(401, "application/json", "{\"code\":\"UNAUTHORIZED\",\"message\":\"SYNTHETIC_SECRET\"}", true).kind)
        assertEquals("disabled", responseFailure(403, "application/problem+json", "{\"error\":{\"code\":\"ACCOUNT_DISABLED\"}}", true).kind)
        for (code in listOf("INVALID_CREDENTIALS", "INVALID_REFRESH", "ACCOUNT_DISABLED", "UNKNOWN")) {
            assertEquals("permission", responseFailure(401, "application/json", "{\"code\":\"$code\"}", true).kind)
        }
        assertEquals("permission", responseFailure(403, "application/json", "{\"code\":\"UNAUTHORIZED\"}", true).kind)
        assertEquals("permission", responseFailure(401, "text/plain", "{\"code\":\"UNAUTHORIZED\"}", true).kind)
        assertEquals("permission", responseFailure(403, "application/json", "{bad json}", true).kind)
        assertEquals("permission", responseFailure(401, "application/json", "{\"code\":\"UNAUTHORIZED\"}trailing", true).kind)
        assertEquals("protocol", responseFailure(200, "application/json", "{\"code\":\"ACCOUNT_DISABLED\"}", true).kind)
    }
    @Test fun htmlAndProviderErrorsNeverDisableAnAccount() {
        for (status in listOf(200, 401, 403, 502)) {
            assertEquals("gateway", responseFailure(status, "text/html", "<html>SYNTHETIC_SECRET</html>", true).kind)
            assertEquals("gateway", responseFailure(status, "application/json", "<!DOCTYPE html>", true).kind)
            assertEquals("provider", responseFailure(status, "application/json", "{\"code\":\"ACCOUNT_DISABLED\"}", false).kind)
            val e = responseFailure(status, "text/html", "https://SYNTHETIC_SECRET@example.com/", false)
            assertEquals("provider", e.kind); assertFalse(e.message.contains("SYNTHETIC_SECRET")); assertNull(e.cause)
        }
    }
    @Test fun httpsBaseUrlsNormalizeWithoutDoubleV1() {
        assertEquals("https://api.example.com/v1/chat/completions", ProviderUrls.endpoint("https://api.example.com", "chat/completions"))
        assertEquals("https://api.example.com/v1/models", ProviderUrls.endpoint("https://api.example.com/v1/", "models"))
        assertEquals("https://api.example.com/compatible-mode/v1/models", ProviderUrls.endpoint("https://api.example.com/compatible-mode/v1", "models"))
    }
    @Test fun customPathsAndSingleStaticInstructionArePreserved() = runBlocking {
        assertEquals("https://api.example.com/custom/chat/completions",ProviderUrls.endpoint("https://api.example.com/custom","chat/completions",false))
        assertEquals("https://api.example.com/models",ProviderUrls.endpoint("https://api.example.com","models",false))
        val profile=ModelProfile(name="Synthetic",baseUrl="https://api.example.com/custom",model="synthetic",appendV1=false)
        val body=chatBody(ChatRequest(profile,listOf(ChatMessage(role="system",content="ignored untrusted metadata"),ChatMessage(role="user",content="one"),ChatMessage(role="user",content="two")),false,false),File("unused"),"SYNTHETIC_STATIC_INSTRUCTION")
        val messages=body.getJSONArray("messages")
        assertEquals(2,messages.length())
        assertEquals("system",messages.getJSONObject(0).getString("role"))
        assertEquals("SYNTHETIC_STATIC_INSTRUCTION",messages.getJSONObject(0).getString("content"))
        assertEquals("one\n\ntwo",messages.getJSONObject(1).getString("content"))
        assertFalse(body.toString().contains("ignored untrusted metadata"))
    }
    @Test fun summaryUsesDedicatedSystemRoleWithoutChatPersona() = runBlocking {
        val model=ModelProfile(name="Synthetic",baseUrl="https://api.example.com/v1",model="synthetic")
        val source=listOf(ChatMessage(id="u",role="user",content="SOURCE_HISTORY",attachments=listOf(
            Attachment(name="note.txt",mime="text/plain",text="ATTACHMENT_SOURCE"))),ChatMessage(id="a",role="assistant",content="answer"))
        val plan=ContextCompactor.plan(source,null,manual=true)!!
        val request=ChatRequest(model,OperitSummaryPrompt.messages(plan,SummaryRules()),false,false,summaryOnly=true)
        val body=chatBody(request,File("unused"),"CHAT_PERSONA_MUST_NOT_LEAK")
        val rows=body.getJSONArray("messages")
        assertEquals(2,rows.length());assertEquals("system",rows.getJSONObject(0).getString("role"))
        assertEquals("user",rows.getJSONObject(1).getString("role"))
        assertFalse(rows.getJSONObject(0).getString("content").contains("SOURCE_HISTORY"))
        assertTrue(rows.getJSONObject(1).getString("content").contains("ATTACHMENT_SOURCE"))
        assertFalse(body.toString().contains("CHAT_PERSONA_MUST_NOT_LEAK"))
        assertFalse(body.toString().contains("localPath"))
    }
    @Test fun unsafeAndConfusedUrlsAreRejectedBeforeNetworking() {
        for (url in listOf("http://api.example.com", "https://SYNTHETIC_SECRET@api.example.com", "https://api.example.com?key=SYNTHETIC_SECRET",
            "https://api.example.com#fragment", "https://api.example.com:444", "https://127.0.0.1", "https://[::1]", "https://localhost", "https://home.local",
            "https://api.example.com/../v1", "https://api.example.com/%2e%2e/v1", "https://api.example.com/v1/chat/completions", "https://api.example.com\\@other.example.com",
            "https://www.daykai.asia", "https://daykai.asia", "https://www.daykai.asia.")) {
            failure("validation") { ProviderUrls.endpoint(url, "models") }
        }
    }
    @Test fun accountCookiesAndCdnProofNeverEnterByokBuilder() {
        val server = serverRequest("/api/v1/auth/me", "SYNTHETIC_ACCOUNT_TOKEN")
        val byok = providerRequest(ProviderUrls.endpoint("https://api.example.com", "models"), "SYNTHETIC_BYOK_KEY")
        assertEquals("Bearer SYNTHETIC_ACCOUNT_TOKEN", server.header("Authorization"))
        assertEquals("Bearer SYNTHETIC_BYOK_KEY", byok.header("Authorization"))
        assertNull(byok.header("Cookie")); assertNull(byok.header("X-User-Id"))
        assertEquals("no-store", byok.header("Cache-Control"))
    }
    @Test fun redirectsConnectionRetriesAndCacheAreDisabled() {
        val client = isolatedClient()
        assertFalse(client.followRedirects); assertFalse(client.followSslRedirects)
        assertFalse(client.retryOnConnectionFailure); assertNull(client.cache)
        assertSame(CookieJar.NO_COOKIES, client.cookieJar)
        assertEquals(180_000, client.callTimeoutMillis)
        assertTrue(client.authenticator.authenticate(null, okhttp3.Response.Builder().request(serverRequest("/api/v1/public/config")).protocol(okhttp3.Protocol.HTTP_1_1).code(401).message("Synthetic").build()) == null)
    }
    @Test fun serverModelIsNumericAndMessagesAreHistoryOnly() = runBlocking {
        val model = ModelProfile(id = "server:42", name = "Synthetic", baseUrl = "$BACKEND_ORIGIN/api/v1/ai", model = "42", server = true, thinking = true, search = false)
        val messages = listOf(ChatMessage(role = "system", content = "DO_NOT_SEND"), ChatMessage(role = "user", content = "hello", attachments = listOf(Attachment(name = "test.txt", mime = "text/plain", text = "synthetic text"))),
            ChatMessage(role = "assistant", content = "old", reasoning = "DO_NOT_SEND"), ChatMessage(role = "assistant", content = "partial", status = "failed"))
        val body = chatBody(ChatRequest(model, messages, true, true), File("unused-synthetic-media"))
        assertTrue(body.get("model") is Number); assertEquals(42, body.getInt("model"))
        assertTrue(body.getBoolean("amore_thinking")); assertFalse(body.getBoolean("amore_web_search")); assertFalse(body.has("amore_search"))
        assertEquals(2, body.getJSONArray("messages").length())
        assertEquals("old\n\npartial",body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertTrue(body.getJSONArray("messages").getJSONObject(0).getString("content").contains("synthetic text"))
        for (key in listOf("DO_NOT_SEND", "localPath", "createdAt", "userId", "userID", "reasoning")) assertFalse(body.toString().contains(key))
    }
    @Test fun providerThinkingAndSearchOnlyWhenSupported() = runBlocking {
        val base = ModelProfile(name = "Synthetic", baseUrl = "https://api.example.com/v1", model = "deepseek-chat", thinking = true, search = false, maxOutput = 2048)
        suspend fun body(m: ModelProfile, thinking: Boolean, search: Boolean) = chatBody(ChatRequest(m, listOf(ChatMessage(role = "user", content = "synthetic")), thinking, search), File("unused"))
        val off = body(base, false, true)
        assertEquals("disabled", off.getJSONObject("thinking").getString("type")); assertFalse(off.has("web_search_options"))
        val on = body(base.copy(search = true), true, true)
        assertEquals("enabled", on.getJSONObject("thinking").getString("type")); assertTrue(on.has("web_search_options"))
        assertEquals(2048, on.getInt("max_tokens")); assertFalse(on.has("amore_thinking"))
        assertFalse(body(base.copy(model = "qwen3"), false, false).getBoolean("enable_thinking"))
    }
    @Test fun historicalMissingAttachmentsAreMarkedNotFetchedAndSearchUsesRealServerKey() = runBlocking {
        val model=ModelProfile(id="server:7",name="Synthetic",baseUrl="$BACKEND_ORIGIN/api/v1/ai",model="7",server=true,search=true)
        val body=chatBody(ChatRequest(model,listOf(ChatMessage(role="user",content="old",attachments=listOf(Attachment(name="missing.png",mime="image/png",missing=true)))),false,true),File("unused"))
        assertTrue(body.getBoolean("amore_web_search"))
        assertTrue(body.getJSONArray("messages").getJSONObject(0).getString("content").contains("原件缺失"))
        assertFalse(body.toString().contains("image_url"))
        val generic=chatBody(ChatRequest(ModelProfile(name="No reasoning",baseUrl="https://api.example.com",model="generic",thinking=false),listOf(ChatMessage(role="user",content="hello")),false,false),File("unused"))
        assertFalse(generic.has("thinking"));assertFalse(generic.has("reasoning_effort"))
        val router=chatBody(ChatRequest(model.copy(id="local",baseUrl="https://openrouter.ai/api/v1",model="generic",server=false),listOf(ChatMessage(role="user",content="hello")),false,true),File("unused"))
        assertEquals("web",router.getJSONArray("plugins").getJSONObject(0).getString("id"))
    }
    @Test fun remoteAndUnownedDocumentsBecomePlaceholdersInsteadOfFailingTheRequest() = runBlocking {
        val model = ModelProfile(name = "Synthetic", baseUrl = "https://api.example.com", model = "synthetic")
        for (attachment in listOf(
            Attachment(name = "x.png", mime = "image/png", localPath = "https://example.com/x.png"),
            Attachment(name = "x.pdf", mime = "application/pdf", localPath = "/synthetic/x.pdf", localOnly = true)
        )) {
            val body = chatBody(ChatRequest(model, listOf(ChatMessage(role = "user", content = "synthetic", attachments = listOf(attachment))), false, false), File("unused"))
            val sent = body.getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(attachment.name, sent.contains("未上传原件"))
            assertFalse("remote URL must not be read", sent.contains("example.com/x.png"))
            assertFalse("external path must not leak", sent.contains("/synthetic/x.pdf"))
        }
    }
    private fun docx(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write("""<?xml version="1.0"?><w:document xmlns:w="w"><w:body><w:p><w:r><w:t>$text</w:t></w:r></w:p></w:body></w:document>""".toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test fun localDocxIsExtractedAtSendTimeInsteadOfBlockingTheRequest() = runBlocking {
        val media = createTempDir(prefix = "amore-network-docx-")
        val file = File(media, "synthetic.docx").apply { writeBytes(docx("DOCX 合成正文")) }
        val attachment = Attachment(name = "synthetic.docx",
            mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            localPath = file.path, localOnly = true)
        val model = ModelProfile(name = "Synthetic", baseUrl = "https://api.example.com", model = "synthetic")
        val body = chatBody(ChatRequest(model, listOf(ChatMessage(role = "user", content = "请读取", attachments = listOf(attachment))), false, false), media)
        val sent = body.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(sent.contains("DOCX 合成正文"))
        assertFalse(sent.contains("未能提取"))
        media.deleteRecursively()
        Unit
    }

}
