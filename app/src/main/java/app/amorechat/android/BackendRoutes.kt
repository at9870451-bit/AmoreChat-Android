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
internal const val BACKEND_ENDPOINTS_PATH = "/api/v1/public/endpoints"
internal const val ENDPOINT_CACHE_KEY = "dynamic_endpoints_v1"
private const val SERVER_MODEL_PATH = "/api/v1/ai"

private val ALLOWED_ENDPOINT_HOSTS = setOf("ww.uc0.cn", "www.daykai.asia", "api.daykai.asia")

/** Validate an HTTPS origin delivered by the server's hot-update endpoint. */
internal fun validEndpointOrigin(raw: String): String? {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty() || trimmed.length > 200 || trimmed.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val uri = try { URI(trimmed) } catch (_: Exception) { return null }
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443) ||
        uri.host.isNullOrEmpty() || uri.rawPath.isNotEmpty() || uri.rawQuery != null || uri.fragment != null) return null
    if (uri.host.lowercase() !in ALLOWED_ENDPOINT_HOSTS) return null
    return trimmed.lowercase()
}

internal val DEFAULT_ENDPOINT_ORIGINS: List<String> = listOf(
    BACKEND_ORIGIN, BACKUP_BACKEND_ORIGIN, API_BACKEND_ORIGIN
).mapNotNull(::validEndpointOrigin)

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
        .callTimeout(3, TimeUnit.SECONDS).connectTimeout(2, TimeUnit.SECONDS).build(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val cache: EndpointCache? = null,
) {
    companion object {
        val shared by lazy {
            val app = AppHolder.application
            BackendRoutes(cache = app?.let(::EndpointCache))
        }
    }

    private val lock = Mutex()
    private var choice: Pair<String, Long>? = null
    private var origins: List<String> = cache?.load().orEmpty().ifEmpty { DEFAULT_ENDPOINT_ORIGINS }
    // 失败线路冷却：探活/实际请求暂时失败的线路短时间内不再优先选，
    // 避免每次请求都先撞死线路；冷却到期自动恢复参选（主线路优先）。
    private val cooldownUntil = mutableMapOf<String, Long>()
    @Volatile private var probing = false

    /** 实际请求暂时失败时调用：清当前选择并冷却该线路，下次自动换线。 */
    suspend fun reportFailure(origin: String) {
        lock.withLock {
            cooldownUntil[origin] = clock() + 10_000L
            if (choice?.first == origin) choice = null
        }
    }

    /** 实际请求成功时调用：该线路记为当前选择并清除冷却。 */
    suspend fun reportSuccess(origin: String) {
        lock.withLock {
            cooldownUntil.remove(origin)
            val ttl = if (origin == origins.firstOrNull()) 300_000L else 15_000L
            choice = origin to (clock() + ttl)
        }
    }

    /** 全部候选线路（当前选择优先、冷却中的靠后），供 GET 逐线兜底。 */
    suspend fun ordered(): List<String> = lock.withLock {
        val now = clock()
        val all = (origins + DEFAULT_ENDPOINT_ORIGINS).distinct()
        val head = choice?.first?.takeIf { it in all }
        val rest = all.filter { it != head }
            .sortedBy { if ((cooldownUntil[it] ?: 0L) > now) 1 else 0 }
        listOfNotNull(head) + rest
    }

    suspend fun refreshEndpoints() {
        val list = fetchEndpoints() ?: return
        lock.withLock {
            origins = list
            choice = null
            cooldownUntil.clear()
            cache?.save(list)
        }
    }

    private suspend fun fetchEndpoints(): List<String>? {
        val candidates = (origins + DEFAULT_ENDPOINT_ORIGINS).distinct().take(6)
        for (origin in candidates) {
            val url = origin + BACKEND_ENDPOINTS_PATH
            val request = Request.Builder().url(url).get()
                .header("Accept", "application/json").header("Cache-Control", "no-store")
                .header("User-Agent", "AmoreChat-Android/$APP_VERSION").build()
            val parsed = try {
                useCall(probeClient.newCall(request)) { response ->
                    if (response.code != 200 || response.request.url.toString() != url ||
                        response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase() != "application/json") return@useCall null
                    val body = response.body ?: return@useCall null
                    val bytes = BackgroundRefresh.readBounded(body.byteStream(), 16_384)
                    val root = Wire.parse(bytes, 16_384) as? org.json.JSONObject ?: return@useCall null
                    if (root.optBoolean("enabled", true).not()) return@useCall emptyList()
                    val arr = root.optJSONArray("urls") ?: return@useCall null
                    val result = LinkedHashSet<String>()
                    for (i in 0 until arr.length()) {
                        arr.optString(i)?.let(::validEndpointOrigin)?.let { result.add(it) }
                    }
                    result.toList().take(16).ifEmpty { null }
                }
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive(); null
            } catch (_: Exception) { null }
            if (!parsed.isNullOrEmpty()) return parsed
        }
        return null
    }

    suspend fun select(): String = withContext(Dispatchers.IO) {
        // 探活不占锁：并发请求不被串行探活堵住。已有新鲜选择直接用；
        // 正在探活时先用旧选择（或第一候选），探活结果随后更新选择。
        val snapshot = lock.withLock {
            val now = clock()
            choice?.takeIf { now < it.second }?.let { return@withContext it.first }
            if (probing) return@withContext choice?.first ?: origins.firstOrNull()
                ?: DEFAULT_ENDPOINT_ORIGINS.first()
            probing = true
            Triple(origins, choice?.first, cooldownUntil.toMap())
        }
        val (candidates, stale, cooldown) = snapshot
        try {
            val now = clock()
            val orderedCandidates = candidates
                .sortedBy { if ((cooldown[it] ?: 0L) > now) 1 else 0 }
            val origin = orderedCandidates.firstOrNull { healthy(it) }
            if (origin == null) {
                // 健康检查全失败不等于 API 不可用（CDN 挑战/健康端点故障）：
                // 先用旧选择或第一候选发真实请求，失败再由调用方换线，
                // 不因探活把账号/请求直接判死。
                return@withContext stale ?: candidates.firstOrNull()
                    ?: DEFAULT_ENDPOINT_ORIGINS.first()
            }
            lock.withLock {
                cooldownUntil.remove(origin)
                // 主线路选择缓存 5 分钟减少探活；用备用时 15 秒后复查主线路。
                choice = origin to (clock() +
                    if (origin == candidates.firstOrNull()) 300_000L else 15_000L)
            }
            origin
        } finally {
            probing = false // 直接复位：取消时也不能把 probing 卡死
        }
    }

    private suspend fun healthy(origin: String): Boolean {
        val request = Request.Builder().url(origin + BACKEND_HEALTH_PATH).get()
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

internal class EndpointCache(private val context: android.content.Context) {
    private val prefs = context.getSharedPreferences("amorechat_endpoints", android.content.Context.MODE_PRIVATE)
    fun load(): List<String> = runCatching {
        val raw = prefs.getString(ENDPOINT_CACHE_KEY, null) ?: return@runCatching emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it)?.let(::validEndpointOrigin) }.distinct().take(16)
    }.getOrDefault(emptyList())

    fun save(origins: List<String>) {
        val arr = org.json.JSONArray()
        origins.forEach { arr.put(it) }
        prefs.edit().putString(ENDPOINT_CACHE_KEY, arr.toString()).apply()
    }
}

internal object AppHolder {
    @Volatile var application: android.app.Application? = null
}
