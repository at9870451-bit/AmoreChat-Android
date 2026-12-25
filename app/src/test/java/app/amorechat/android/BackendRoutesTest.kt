package app.amorechat.android

import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackendRoutesTest {
    private fun reply(request: Request, code: Int, body: String) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("Fixture").header("Content-Type", "application/json")
        .body(body.toResponseBody("application/json".toMediaType())).build()

    @Test fun primaryIsPreferredAndHealthIsAnonymous() = runBlocking {
        val requests = mutableListOf<Request>()
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            reply(request, 200, """{"status":"ok"}""")
        }.build()
        val routes = BackendRoutes(probe)
        assertEquals(BACKEND_ORIGIN, routes.select())
        assertEquals(BACKEND_ORIGIN, routes.select())
        val health = requests.single()
        assertEquals("$BACKEND_ORIGIN$BACKEND_HEALTH_PATH", health.url.toString())
        assertEquals("GET", health.method)
        assertNull(health.body)
        assertNull(health.header("Authorization"))
        assertNull(health.header("Cookie"))
    }

    @Test fun tlsMismatchSelectsBackupBeforePostingAndRealFailureNeverReplays() = runBlocking {
        val probes = mutableListOf<Request>()
        val sent = mutableListOf<Request>()
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            probes += request
            if (request.url.host == BACKEND_ORIGIN.removePrefix("https://")) throw SSLPeerUnverifiedException("Fixture mismatch")
            reply(request, 200, """{"status":"ok"}""")
        }.build()
        val server = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            sent += request
            reply(request, 503, "{}")
        }.build()
        val api = HttpAmoreApi(server, BackendRoutes(probe))
        try {
            api.createMembershipOrder("SYNTHETIC_TOKEN", 1, "test")
            fail("Expected failure")
        } catch (_: AppFailure) { }
        assertEquals(listOf("$BACKEND_ORIGIN$BACKEND_HEALTH_PATH", "$BACKUP_BACKEND_ORIGIN$BACKEND_HEALTH_PATH"), probes.map { it.url.toString() })
        assertTrue(probes.all { it.method == "GET" && it.header("Cookie") == null && it.header("Authorization") == null })
        val actual = sent.single()
        assertEquals("$BACKUP_BACKEND_ORIGIN/api/v1/membership/orders", actual.url.toString())
        assertEquals("POST", actual.method)
        assertEquals("Bearer SYNTHETIC_TOKEN", actual.header("Authorization"))
        assertTrue(actual.body!!.isOneShot())
    }

    @Test fun healthRequiresValidResponseAndRechecksPrimaryAfterUsingBackup() = runBlocking {
        var now = 0L
        var primaryReady = false
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            when {
                request.url.host == BACKUP_BACKEND_ORIGIN.removePrefix("https://") || primaryReady -> reply(request, 200, """{"status":"ok"}""")
                else -> reply(request, 200, "<html>challenge</html>")
            }
        }.build()
        val routes = BackendRoutes(probe, clock = { now })
        assertEquals(BACKUP_BACKEND_ORIGIN, routes.select())
        primaryReady = true
        now += 16_000
        assertEquals(BACKEND_ORIGIN, routes.select())
    }

    @Test fun apiOriginIsUsedWhenPrimaryAndBackupAreBlocked() = runBlocking {
        val probed = mutableListOf<String>()
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            probed += request.url.host
            if (request.url.host == API_BACKEND_ORIGIN.removePrefix("https://")) reply(request, 200, """{"status":"ok"}""")
            else reply(request, 403, "<html>blocked</html>")
        }.build()
        val routes = BackendRoutes(probe)
        assertEquals(API_BACKEND_ORIGIN, routes.select())
        assertEquals("api.daykai.asia", API_BACKEND_ORIGIN.removePrefix("https://"))
        assertEquals(DEFAULT_ENDPOINT_ORIGINS.map { it.removePrefix("https://") }, probed)
        assertEquals(SERVER_MODEL_BASE, canonicalServerModelBase("$API_BACKEND_ORIGIN/api/v1/ai/"))
    }

    @Test fun hotUpdateReplacesOriginsAndRejectsUnsafeUrls() = runBlocking {
        val responses = mutableMapOf(
            "$BACKEND_ORIGIN$BACKEND_ENDPOINTS_PATH" to """{"version":2,"enabled":true,"urls":["https://www.daykai.asia","http://evil.example","https://user:pw@evil.example","https://a.com:8443","https://ww.uc0.cn"]}""",
            "$BACKEND_ORIGIN$BACKEND_HEALTH_PATH" to """{"status":"ok"}""",
            "https://www.daykai.asia$BACKEND_HEALTH_PATH" to """{"status":"ok"}"""
        )
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            reply(request, 200, responses[request.url.toString()] ?: """{"status":"ok"}""")
        }.build()
        val routes = BackendRoutes(probe)
        routes.refreshEndpoints()
        assertEquals("https://www.daykai.asia", routes.select())
        assertEquals(listOf("https://www.daykai.asia", "https://ww.uc0.cn"),
            listOf(validEndpointOrigin("https://www.daykai.asia"), validEndpointOrigin("https://ww.uc0.cn")))
        assertNull(validEndpointOrigin("http://evil.example"))
        assertNull(validEndpointOrigin("https://user:pw@evil.example"))
        assertNull(validEndpointOrigin("https://a.com:8443"))
        assertNull(validEndpointOrigin("https://www.daykai.asia/path"))
    }

    @Test fun retryAfterAndRedirectsDoNotRepeatPost() {
        MockWebServer().use { fixture ->
            fixture.start()
            val request = serverRequest("/api/v1/ai/chat/completions", "SYNTHETIC_TOKEN", JSONObject())
                .newBuilder().url(fixture.url("/chat")).build()
            val client = isolatedClient()
            fixture.enqueue(MockResponse().setResponseCode(503).addHeader("Retry-After", "0"))
            fixture.enqueue(MockResponse().setResponseCode(307).addHeader("Location", fixture.url("/other")))
            fixture.enqueue(MockResponse().setResponseCode(200))
            client.newCall(request).execute().use { assertEquals(503, it.code) }
            assertEquals(1, fixture.requestCount)
            client.newCall(request).execute().use { assertEquals(307, it.code) }
            assertEquals(2, fixture.requestCount)
        }
    }
}
