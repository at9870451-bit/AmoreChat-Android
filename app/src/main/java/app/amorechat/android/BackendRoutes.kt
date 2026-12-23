package app.amorechat.android

import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val BACKEND_HEALTH_PATH = "/api/v1/public/health"
private const val SERVER_MODEL_PATH = "/api/v1/ai"

internal enum class BackendOrigin(val url: String) {
    PRIMARY(BACKEND_ORIGIN), BACKUP(BACKUP_BACKEND_ORIGIN), API(API_BACKEND_ORIGIN);

    val host: String get() = url.removePrefix("https://")
    val healthUrl: String get() = url + BACKEND_HEALTH_PATH

    companion object {
        fun ofUrl(raw: String): BackendOrigin? {
            if (raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            val uri = try { URI(raw) } catch (_: Exception) { return null }
            if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443)) return null
            return entries.firstOrNull { uri.host.equals(it.host, ignoreCase = true) }
        }
    }
}

internal const val SERVER_MODEL_BASE = BACKEND_ORIGIN + SERVER_MODEL_PATH

/** Recognize previous built-in profiles as data only. The transport never uses their URL. */
internal fun canonicalServerModelBase(raw: String): String? = when (raw.removeSuffix("/")) {
    SERVER_MODEL_BASE, BACKUP_BACKEND_ORIGIN + SERVER_MODEL_PATH,
    API_BACKEND_ORIGIN + SERVER_MODEL_PATH,
    "http://www.daykai.asia" + SERVER_MODEL_PATH -> SERVER_MODEL_BASE
    else -> null
}

/** Only anonymous health GETs may fall back. Actual calls are built after an origin is selected. */
internal class BackendRoutes(
    private val probeClient: OkHttpClient = isolatedClient().newBuilder()
        .callTimeout(4, TimeUnit.SECONDS).connectTimeout(3, TimeUnit.SECONDS).build(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    companion object { val shared by lazy { BackendRoutes() } }

    private val lock = Mutex()
    private var choice: Pair<BackendOrigin, Long>? = null

    suspend fun select(): BackendOrigin = withContext(Dispatchers.IO) {
        lock.withLock {
            val now = clock()
            choice?.takeIf { now < it.second }?.let { return@withLock it.first }
            val origin = BackendOrigin.entries.firstOrNull { healthy(it) } ?: throw localFailure("network")
            // Recheck the primary soon when the backup was needed.
            choice = origin to (clock() + if (origin == BackendOrigin.PRIMARY) 60_000L else 15_000L)
            origin
        }
    }

    private suspend fun healthy(origin: BackendOrigin): Boolean {
        val request = Request.Builder().url(origin.healthUrl).get()
            .header("Accept", "application/json").header("Cache-Control", "no-store")
            .header("User-Agent", "AmoreChat-Android/$APP_VERSION").build()
        return try {
            useCall(probeClient.newCall(request)) { response ->
                if (response.code != 200 || response.request.url != request.url ||
                    response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase() != "application/json") return@useCall false
                val body = response.body ?: return@useCall false
                if (body.contentLength() > 4096) return@useCall false
                val bytes = BackgroundRefresh.readBounded(body.byteStream(), 4096)
                (Wire.parse(bytes, 4096) as? org.json.JSONObject)?.opt("status") == "ok"
            }
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: AppFailure) {
            false
        }
    }
}
