package app.amorechat.android

import android.content.Context
import android.util.AtomicFile
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Authenticator
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Pure policy: no user/account/credential/chat state is accepted by this API. */
internal object BackgroundRefreshPolicy {
    const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_RESPONSE_BYTES = 64 * 1024
    const val PATH = "/api/v1/public/config"
    fun usable(origin: String, fetchedAt: Long, now: Long): Boolean =
        origin == BACKEND_ORIGIN && runCatching { URI(origin).scheme in setOf("http", "https") }.getOrDefault(false) &&
            fetchedAt > 0 && now > 0 && fetchedAt <= now + 300_000 && fetchedAt >= now - MAX_AGE_MS
}

/** Opt-in, best effort, at most one anonymous GET every OS-selected period (minimum 15 min). */
object BackgroundRefresh {
    private const val UNIQUE = "amore.anonymous-public-config.v1"
    private const val PREFS = "anonymous-background-config"
    private val lock = Any()
    private fun cache(context: Context) = AtomicFile(File(context.noBackupFilesDir, "public-config-v1.json"))

    fun configure(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        val manager = WorkManager.getInstance(app)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
        if (!enabled) {
            manager.cancelUniqueWork(UNIQUE)
            return
        }
        val work = PeriodicWorkRequestBuilder<AnonymousPublicConfigWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.MINUTES).build()
        manager.enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    internal fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean("enabled", false)

    fun readCachedConfig(context: Context): PublicConfig? = synchronized(lock) {
        runCatching {
            val file = cache(context)
            if (!file.baseFile.exists() || file.baseFile.length() > BackgroundRefreshPolicy.MAX_RESPONSE_BYTES) return@synchronized null
            val bytes = file.openRead().use { readBounded(it, BackgroundRefreshPolicy.MAX_RESPONSE_BYTES) }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            if (!BackgroundRefreshPolicy.usable(root.getString("origin"), root.getLong("fetchedAt"), System.currentTimeMillis())) return@synchronized null
            parsePublicConfig(root.getJSONObject("config"))
        }.getOrNull()
    }

    internal fun parsePublicConfig(root: JSONObject): PublicConfig {
        fun number(key: String): Long {
            val value = root.opt(key)
            require(value is Byte || value is Short || value is Int || value is Long)
            return (value as Number).toLong().also { require(it >= 0) }
        }
        val image=root.optString("adImageUrl").takeIf { allowsPublicHelpImage(it) }.orEmpty()
        return PublicConfig(signupBonus = number("signupTokenBonus"), inviteBonus = number("inviteTokenBonus"),
            adEnabled=root.optBoolean("adEnabled",false),adTitle=root.optString("adTitle").take(120),
            adLink=safeSourceUrl(root.optString("adLink")).orEmpty(),adImageUrl=image)
    }

    internal fun store(context: Context, value: PublicConfig) = synchronized(lock) {
        // Whitelist public fields. Never persist raw responses, headers, cookies or account state.
        val json = JSONObject().put("origin", BACKEND_ORIGIN).put("fetchedAt", System.currentTimeMillis())
            .put("config", JSONObject().put("signupTokenBonus", value.signupBonus).put("inviteTokenBonus", value.inviteBonus)
                .put("adEnabled",value.adEnabled).put("adTitle",value.adTitle).put("adLink",value.adLink).put("adImageUrl",value.adImageUrl))
        val file = cache(context)
        val out = file.startWrite()
        try {
            out.write(json.toString().toByteArray(Charsets.UTF_8)); file.finishWrite(out)
        } catch (error: Exception) { file.failWrite(out); throw error }
    }

    internal fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(result.size() <= limit - n)
            result.write(buffer, 0, n)
        }
        return result.toByteArray()
    }
}

fun readCachedConfig(context: Context): PublicConfig? = BackgroundRefresh.readCachedConfig(context)

/** Deliberately not HttpAmoreApi: that client may acquire interactive CDN/account state. */
class AnonymousPublicConfigWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!BackgroundRefresh.enabled(applicationContext)) return Result.success()
        val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(18, TimeUnit.SECONDS).connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS).build()
        val call = client.newCall(Request.Builder().url(BACKEND_ORIGIN + BackgroundRefreshPolicy.PATH)
            .get().header("Accept", "application/json").header("Cache-Control", "no-store").build())
        val cancelHandle = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            withTimeout(20_000L) {
                withContext(Dispatchers.IO) {
                    call.execute().use { response ->
                        require(response.code == 200 && response.request.url.toString() == BACKEND_ORIGIN + BackgroundRefreshPolicy.PATH)
                        require(response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase() == "application/json")
                        val body = requireNotNull(response.body)
                        require(body.contentLength() <= BackgroundRefreshPolicy.MAX_RESPONSE_BYTES)
                        val value = BackgroundRefresh.parsePublicConfig(JSONObject(BackgroundRefresh.readBounded(body.byteStream(), BackgroundRefreshPolicy.MAX_RESPONSE_BYTES).toString(Charsets.UTF_8)))
                        if (BackgroundRefresh.enabled(applicationContext) && !isStopped) BackgroundRefresh.store(applicationContext, value)
                    }
                }
            }
        } catch (error: CancellationException) { call.cancel(); throw error
        } catch (_: Exception) {
            // No Result.retry(), logging, account refresh or chat/model request. Next period is independent.
        } finally {
            cancelHandle?.dispose(); call.cancel(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll()
        }
        return Result.success()
    }
}
