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
        assertEquals(BackendOrigin.PRIMARY, routes.select())
        assertEquals(BackendOrigin.PRIMARY, routes.select())
        val health = requests.single()
        assertEquals(BackendOrigin.PRIMARY.healthUrl, health.url.toString())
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
            if (request.url.host == BackendOrigin.PRIMARY.host) throw SSLPeerUnverifiedException("Fixture mismatch")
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
        assertEquals(listOf(BackendOrigin.PRIMARY.healthUrl, BackendOrigin.BACKUP.healthUrl), probes.map { it.url.toString() })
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
                request.url.host == BackendOrigin.BACKUP.host || primaryReady -> reply(request, 200, """{"status":"ok"}""")
                else -> reply(request, 200, "<html>challenge</html>")
            }
        }.build()
        val routes = BackendRoutes(probe) { now }
        assertEquals(BackendOrigin.BACKUP, routes.select())
        primaryReady = true
        now += 16_000
        assertEquals(BackendOrigin.PRIMARY, routes.select())
    }

    @Test fun apiOriginIsUsedWhenPrimaryAndBackupAreBlocked() = runBlocking {
        val probed = mutableListOf<String>()
        val probe = isolatedClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            probed += request.url.host
            if (request.url.host == BackendOrigin.API.host) reply(request, 200, """{"status":"ok"}""")
            else reply(request, 403, "<html>blocked</html>")
        }.build()
        val routes = BackendRoutes(probe)
        assertEquals(BackendOrigin.API, routes.select())
        assertEquals("api.daykai.asia", BackendOrigin.API.host)
        assertEquals(BackendOrigin.entries.map { it.host }, probed)
        assertEquals(BackendOrigin.API, BackendOrigin.ofUrl("https://api.daykai.asia"))
        assertEquals("$API_BACKEND_ORIGIN/api/v1/ai", canonicalServerModelBase("$API_BACKEND_ORIGIN/api/v1/ai/"))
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
