package app.amorechat.android

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
internal fun isolatedClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .cookieJar(CookieJar.NO_COOKIES).cache(null)
    // OkHttp may replay 503 + Retry-After: 0 even with connection retries disabled.
    .addNetworkInterceptor { chain ->
        val response = chain.proceed(chain.request())
        if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
    }
    .connectTimeout(20, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS).callTimeout(180, TimeUnit.SECONDS).build()

private suspend fun <T> networkBoundary(provider: Boolean = false, block: suspend () -> T): T = try {
    withTimeout(180_000) { withContext(Dispatchers.IO) { block() } }
} catch (_: TimeoutCancellationException) {
    currentCoroutineContext().ensureActive(); throw localFailure("timeout")
} catch (e: CancellationException) { throw e
} catch (e: AppFailure) { throw e
} catch (_: SocketTimeoutException) { throw localFailure("timeout")
} catch (_: IOException) {
    currentCoroutineContext().ensureActive(); throw localFailure(if (provider) "provider" else "network")
} catch (_: Exception) { throw localFailure(if (provider) "provider" else "protocol") }

internal suspend fun <T> useCall(call: Call, block: suspend (Response) -> T): T = coroutineScope {
    // This child is registered before blocking execute/read. Cancellation closes the socket immediately.
    val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { call.cancel() }
    }
    try { call.execute().use { currentCoroutineContext().ensureActive(); block(it) } }
    finally { watcher.cancel() }
}

internal object ProviderUrls {
    fun endpoint(base: String, resource: String,appendV1:Boolean=true): String {
        try {
            if (base.length !in 1..2048 || base.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) throw localFailure("validation")
            val u = URI(base)
            val host = u.host?.lowercase() ?: throw localFailure("validation")
            if (u.scheme != "https" || u.rawUserInfo != null || u.rawQuery != null || u.rawFragment != null ||
                u.port !in listOf(-1, 443) || host == "localhost" || host.endsWith(".localhost") ||
                host.endsWith(".local") || host == "daykai.asia" || host.endsWith(".daykai.asia") ||
                host == "uc0.cn" || host.endsWith(".uc0.cn") ||
                host.endsWith('.') || host.contains("..") || host.contains(':') || host.matches(Regex("[0-9.]+")) || !host.contains('.') ||
                host.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '.' }) throw localFailure("validation")
            val path = u.rawPath.orEmpty().trimEnd('/')
            if (path.contains('%') || path.contains("//") || path.split('/').any { it == "." || it == ".." } ||
                path.contains("/chat/completions") || path.endsWith("/models")) throw localFailure("validation")
            val apiPath = if (!appendV1||path.endsWith("/v1")) path else "$path/v1"
            if (resource !in listOf("models", "chat/completions")) throw localFailure("validation")
            return "https://$host$apiPath/$resource"
        } catch (e: AppFailure) { throw e } catch (_: Exception) { throw localFailure("validation") }
    }
}

private fun bearer(builder: Request.Builder, credential: String): Request.Builder {
    if (credential.isBlank() || credential.length > 16_384 || credential.any { it.code !in 33..126 }) throw localFailure("validation")
    return builder.header("Authorization", "Bearer $credential")
}

// Disables OkHttp's method/body replay even when a response would otherwise trigger a follow-up.
private fun RequestBody.oneShot(): RequestBody = object : RequestBody() {
    override fun contentType() = this@oneShot.contentType()
    override fun contentLength() = this@oneShot.contentLength()
    override fun writeTo(sink: BufferedSink) = this@oneShot.writeTo(sink)
    override fun isOneShot() = true
}

private fun serverBuilder(origin: String, path: String, token: String? = null): Request.Builder {
    if (!(path.startsWith("/api/v1/") || path.startsWith("/api/v2/")) || path.contains("..") ||
        path.any { it.isWhitespace() || it.isISOControl() || it in "?#%\\" }) throw localFailure("validation")
    val builder = Request.Builder().url(origin + path).header("Accept", "application/json")
        .header("Cache-Control", "no-store").header("User-Agent", "AmoreChat-Android/$APP_VERSION")
    if (token != null) bearer(builder, token)
    CdnCookies.snapshot(origin)?.let { builder.header("Cookie", it.cookie).header("User-Agent", it.userAgent) }
    return builder
}

internal fun serverRequest(path: String, token: String? = null, json: JSONObject? = null,
                           origin: String = DEFAULT_ENDPOINT_ORIGINS.first()): Request {
    val builder = serverBuilder(origin, path, token)
    if (json != null) builder.post(json.toString().toRequestBody(JSON_TYPE).oneShot())
    return builder.build()
}

internal fun providerRequest(url: String, key: String, json: JSONObject? = null): Request {
    val b = bearer(Request.Builder().url(url), key).header("Accept", "application/json")
        .header("Cache-Control", "no-store").header("User-Agent", "AmoreChat-Android/$APP_VERSION")
    if (json != null) b.post(json.toString().toRequestBody(JSON_TYPE).oneShot())
    return b.build()
}

private suspend fun bounded(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream(); val bytes = ByteArray(8192)
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(bytes); if (n < 0) break
        if (output.size().toLong() + n > limit) throw localFailure("too_large")
        output.write(bytes, 0, n)
    }
    return output.toByteArray()
}
private fun jsonType(type: String?): Boolean = type.orEmpty().substringBefore(';').trim().lowercase().let {
    it == "application/json" || it.endsWith("+json")
}
private suspend fun responseJson(response: Response, server: Boolean, emptyAllowed: Boolean = false): JSONObject {
    val type = response.header("Content-Type")
    if (!response.isSuccessful) {
        val text = try { response.body?.byteStream()?.let { strictUtf8(bounded(it, 64 * 1024)) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        throw responseFailure(response.code, type, text, server)
    }
    val bytes = response.body?.byteStream()?.let { bounded(it, 2 * 1024 * 1024) } ?: byteArrayOf()
    if (emptyAllowed && bytes.isEmpty()) return JSONObject()
    val text = strictUtf8(bytes).removePrefix("\uFEFF")
    if (type.orEmpty().contains("html", true) || text.trimStart().startsWith('<')) throw localFailure(if (server) "gateway" else "provider")
    if (!jsonType(type)) throw localFailure(if (server) "protocol" else "provider")
    val root = jsonObject(text)
    if (root.has("error") && !root.isNull("error")) throw responseFailure(response.code, type, text, server)
    return root
}

class HttpAmoreApi internal constructor(private val server: OkHttpClient, private val routes: BackendRoutes,
                                        private val deviceId: String = "") : AmoreApi {
    constructor(context: Context) : this(isolatedClient(), BackendRoutes.shared, androidDeviceId(context))

    companion object {
        private fun androidDeviceId(context: Context): String = runCatching {
            android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
    }

    private val provider = isolatedClient()
    private suspend fun request(path: String, token: String? = null, body: JSONObject? = null, empty: Boolean = false): JSONObject =
        requestWithOrigin(path, token, body, empty).first

    // 内部线路切换：GET 暂时失败自动换下一条线路重试；POST 不重放
    // （防重复下单/重复提交），只把失败线路冷却，下次请求自动换线。
    // 账号类错误（unauthorized/quota/rate_limit/disabled）不换线、不判账号死。
    private suspend fun requestWithOrigin(path: String, token: String? = null, body: JSONObject? = null,
                                          empty: Boolean = false): Pair<JSONObject, String> = networkBoundary {
        val transient = setOf("network", "gateway", "timeout", "protocol")
        if (body != null) {
            val origin = routes.select()
            try {
                val result = useCall(server.newCall(serverRequest(path, token, body, origin))) {
                    responseJson(it, true, empty)
                }
                routes.reportSuccess(origin)
                return@networkBoundary result to origin
            } catch (e: AppFailure) {
                if (e.kind in transient) routes.reportFailure(origin)
                throw e
            }
        }
        var last: AppFailure? = null
        for (origin in routes.ordered()) {
            try {
                val result = useCall(server.newCall(serverRequest(path, token, null, origin))) {
                    responseJson(it, true, empty)
                }
                routes.reportSuccess(origin)
                return@networkBoundary result to origin
            } catch (e: AppFailure) {
                if (e.kind !in transient) throw e
                routes.reportFailure(origin)
                last = e
            }
        }
        throw last ?: localFailure("network")
    }
    override suspend fun login(username: String, password: String): AuthSession = auth(request("/api/v1/auth/login", body = JSONObject().put("username", username).put("password", password)))
    override suspend fun register(username: String, password: String, inviteCode: String): AuthSession {
        val body = JSONObject().put("username", username).put("password", password).put("inviteCode", inviteCode).put("deviceId", deviceId)
        suspend fun signIn() = auth(request("/api/v1/auth/login", body = JSONObject().put("username", username).put("password", password)))
        return try {
            auth(request("/api/v1/auth/register", body = body))
        } catch (first: AppFailure) {
            val retryable = first.kind in setOf("network", "gateway", "timeout")
            if (!retryable) {
                // The account may already exist from an earlier attempt whose response was lost.
                try { return signIn() } catch (_: Exception) { throw first }
            }
            try {
                auth(request("/api/v1/auth/register", body = body))
            } catch (second: AppFailure) {
                try { signIn() } catch (_: Exception) { throw second }
            }
        }
    }
    override suspend fun me(token: String): Account = account(request("/api/v1/auth/me", token))
    override suspend fun refresh(refreshToken: String): AuthSession = auth(request("/api/v1/auth/refresh", body = JSONObject().put("refreshToken", refreshToken)))
    override suspend fun logout(token: String) {
        try { request("/api/v1/auth/logout", token, JSONObject(), true) } finally { CdnCookies.clear() }
    }
    override suspend fun serverModels(token: String): List<ModelProfile> {
        val a = request("/api/v1/ai/models", token).optJSONArray("data") ?: throw localFailure("protocol")
        if (a.length() > 2000) throw localFailure("too_large")
        return (0 until a.length()).map { i ->
            val o = a.optJSONObject(i) ?: throw localFailure("protocol")
            val id = positiveId(o.opt("id"))
            ModelProfile(id = "server:$id", name = requiredString(o, "label", 200), baseUrl = SERVER_MODEL_BASE,
                model = id.toString(), server = true, thinking = o.optBoolean("supportsThinking", false),
                search = o.optBoolean("supportsWebSearch", false), maxOutput = o.optInt("maxOutputTokens", 4096).coerceIn(1, 32768),
                stableModel = requiredString(o,"model",200), capabilities = modelCapabilities(o))
        }
    }
    override suspend fun ledger(token: String): LedgerPage {
        val root = request("/api/v1/tokens/ledger", token)
        val a = root.optJSONArray("items") ?: throw localFailure("protocol")
        if (a.length() > 1000) throw localFailure("too_large")
        return LedgerPage(requiredLong(root, "balance"), (0 until a.length()).map { i ->
            val o = a.optJSONObject(i) ?: throw localFailure("protocol")
            LedgerEntry(positiveId(o.opt("id")), requiredLong(o, "delta"), requiredLong(o, "balanceAfter"),
                requiredString(o, "reason", 500), requiredString(o, "createdAt", 100))
        })
    }
    override suspend fun publicConfig(): PublicConfig {
        val (o, origin) = requestWithOrigin("/api/v1/public/config")
        val image=o.optString("adImageUrl").takeIf { it.matches(Regex("/api/v1/public/(ad-image|help-image)/[0-9a-f-]{36}\\.(png|jpg)")) }.orEmpty()
        return PublicConfig(requiredLong(o, "signupTokenBonus"), requiredLong(o, "inviteTokenBonus"),o.optBoolean("adEnabled",false),
            o.optString("adTitle").take(120),safeSourceUrl(o.optString("adLink")).orEmpty(),if(image.isEmpty())"" else origin + image)
    }
    override suspend fun help(): HelpPage {
        val (o, origin) = requestWithOrigin("/api/v1/public/help")
        val a = o.optJSONArray("images") ?: JSONArray()
        val images = (0 until minOf(a.length(), 8)).mapNotNull { i ->
            val p = a.opt(i) as? String ?: return@mapNotNull null
            if (p.matches(Regex("/api/v1/public/(help-image|ad-image)/[0-9a-f-]{36}\\.(png|jpg)"))) origin + p else null
        }
        val qq = o.optString("qqLink").let { s -> safeSourceUrl(s)?.takeIf { URI(it).host.lowercase().let { h -> h == "qq.com" || h.endsWith(".qq.com") } }.orEmpty() }
        return HelpPage(o.optString("title").take(120), o.optString("body").take(20_000), images, o.optString("qqGroup").take(32), qq)
    }
    override suspend fun feedback(token: String, content: String, contact: String, requestId: String): String {
        if (content.isBlank() || content.length > 5000 || contact.length > 160 || !requestId.matches(Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))) throw localFailure("validation")
        val o = request("/api/v1/feedback", token, JSONObject().put("content", content).put("contact", contact).put("requestId", requestId).put("appVersion", APP_VERSION))
        return positiveId(o.opt("id")).toString()
    }
    override suspend fun membershipPlans(): List<MembershipPlan> = networkBoundary {
        val b = serverRequest("/api/v1/public/membership/plans", origin = routes.select())
        val root = useCall(server.newCall(b)) { response ->
            val body = response.body ?: throw localFailure("protocol")
            JSONTokener(strictUtf8(bounded(body.byteStream(), 2 * 1024 * 1024))).nextValue() as? JSONArray ?: throw localFailure("protocol")
        }
        (0 until minOf(root.length(), 200)).map { membershipPlan(root.getJSONObject(it)) }
    }

    override suspend fun membershipProviders(): List<MembershipProvider> = networkBoundary {
        val b = serverRequest("/api/v1/public/membership/providers", origin = routes.select())
        val root = useCall(server.newCall(b)) { response ->
            val body = response.body ?: throw localFailure("protocol")
            JSONTokener(strictUtf8(bounded(body.byteStream(), 512 * 1024))).nextValue() as? JSONArray ?: throw localFailure("protocol")
        }
        (0 until minOf(root.length(), 20)).map { val o = root.getJSONObject(it)
            MembershipProvider(positiveId(o.opt("id")), requiredString(o, "code", 16), requiredString(o, "name", 60),
                o.optString("channel", "alipay"), o.optBoolean("enabled", true)) }
    }

    override suspend fun createMembershipOrder(token: String, planId: Long, provider: String): MembershipOrder = networkBoundary {
        if (planId < 1 || provider.length !in 3..16) throw localFailure("validation")
        val json = JSONObject().put("planId", planId).put("provider", provider)
        val order = useCall(server.newCall(serverRequest("/api/v1/membership/orders", token, json, routes.select()))) { response ->
            membershipOrder(responseJson(response, true))
        }
        order
    }

    override suspend fun membershipOrder(token: String, orderNo: String): MembershipOrder = networkBoundary {
        if (!orderNo.matches(Regex("[A-Za-z0-9]{8,40}"))) throw localFailure("validation")
        useCall(server.newCall(serverRequest("/api/v1/membership/orders/$orderNo", token, origin = routes.select()))) { response ->
            membershipOrder(responseJson(response, true))
        }
    }

    override suspend fun themeGallery(): List<ThemeSummary> = networkBoundary {
        // Public catalogue only. Selection/favorites/DIY/reset never use account APIs.
        val request = serverRequest("/api/v1/themes", origin = routes.select())
        useCall(server.newCall(request)) { response ->
            val type = response.header("Content-Type")
            if (!response.isSuccessful) {
                val text = response.body?.let { strictUtf8(bounded(it.byteStream(), 65_536)) }
                throw responseFailure(response.code, type, text, true)
            }
            if (!jsonType(type)) throw localFailure("protocol")
            val body = response.body ?: throw localFailure("protocol")
            val root = JSONTokener(strictUtf8(bounded(body.byteStream(), 1_048_576))).nextValue() as? JSONArray
                ?: throw localFailure("protocol")
            ThemeCodec.summaries(root)
        }
    }

    override suspend fun themeConfig(id: Long): ThemeConfig {
        require(id > 0)
        val root = request("/api/v1/themes/$id/config")
        val meta = root.optJSONObject("theme") ?: throw localFailure("protocol")
        val cfg = root.optJSONObject("config") ?: throw localFailure("protocol")
        cfg.put("theme_id", id).put("theme_name", meta.optString("name"))
            .put("theme_version", meta.optInt("version", 1)).put("theme_category", meta.optString("category"))
            .put("theme_start_time", meta.opt("startAt")).put("theme_end_time", meta.opt("endAt"))
        return ThemeCodec.parseObject(cfg)
    }

    override suspend fun marketItems(kind: String, query: String): List<MarketItem> = networkBoundary {
        val request = serverRequest("/api/v1/public/market/items", origin = routes.select())
        val url = request.url.newBuilder().addQueryParameter("kind", kind.take(16)).apply {
            if (query.isNotBlank()) addQueryParameter("q", query.take(60))
        }.build()
        val b = request.newBuilder().url(url)
        val root = useCall(server.newCall(b.build())) { response ->
            if (!response.isSuccessful) throw responseFailure(response.code, response.header("Content-Type"), "", true)
            val body = response.body ?: throw localFailure("protocol")
            val text = strictUtf8(bounded(body.byteStream(), 2 * 1024 * 1024))
            JSONTokener(text).nextValue() as? JSONArray ?: throw localFailure("protocol")
        }
        if (root.length() > 100) throw localFailure("too_large")
        (0 until root.length()).map { i -> marketItem(root.optJSONObject(i) ?: throw localFailure("protocol")) }
    }

    override suspend fun marketLimit(): Long = networkBoundary {
        val o = request("/api/v1/public/market/config")
        (o.opt("maxUploadBytes") as? Number)?.toLong()?.coerceAtLeast(1_048_576L) ?: throw localFailure("protocol")
    }

    override suspend fun marketDownload(item: MarketItem, destination: File) = networkBoundary {
        val path = item.downloadUrl.takeIf { it.matches(Regex("/api/v1/public/market/items/[0-9]+/download")) }
            ?: throw localFailure("protocol")
        val b = serverBuilder(routes.select(), path).removeHeader("Accept")
        useCall(server.newCall(b.build())) { response ->
            if (!response.isSuccessful) throw responseFailure(response.code, response.header("Content-Type"), "", true)
            val body = response.body ?: throw localFailure("protocol")
            val limit = minOf(maxOf(item.sizeBytes, 1L), 64L * 1024 * 1024)
            var total = 0L
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            body.byteStream().use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        total += n
                        if (total > limit) throw localFailure("too_large")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (item.sha256.isNotBlank() &&
                digest.digest().joinToString("") { "%02x".format(it) } != item.sha256.lowercase())
                throw localFailure("protocol")
        }
    }

    override suspend fun marketUpload(token: String, file: File, name: String, kind: MarketKind,
                                      title: String, description: String,
                                      meta: MarketUploadMeta): MarketItem = networkBoundary {
        if (!file.isFile || file.length() <= 0L) throw localFailure("validation")
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("kind", kind.api)
            .addFormDataPart("title", title.take(120))
            .addFormDataPart("description", description.take(1000))
            .addFormDataPart("file", name.take(180),
                file.asRequestBody("application/octet-stream".toMediaTypeOrNull()))
        // 可选新字段：有值才带，旧后端忽略未知 part 也不影响原上传。
        if (meta.tags.isNotEmpty()) builder.addFormDataPart("tags",
            JSONArray(meta.tags.map { it.take(30) }.take(12)).toString())
        if (meta.gender.isNotBlank()) builder.addFormDataPart("gender", meta.gender.take(20))
        if (meta.intro.isNotBlank()) builder.addFormDataPart("intro", meta.intro.take(500))
        meta.coverFile?.takeIf { it.isFile && it.length() > 0L }?.let { cover ->
            builder.addFormDataPart("cover", "cover.jpg",
                cover.asRequestBody("image/jpeg".toMediaTypeOrNull()))
        }
        val body = builder.build()
        val b = serverBuilder(routes.select(), "/api/v2/market/items", token).post(body.oneShot())
        useCall(server.newCall(b.build())) { response -> marketItem(responseJson(response, true)) }
    }

    override suspend fun marketDelete(token: String, id: Long) = networkBoundary {
        if (id <= 0) throw localFailure("validation")
        val b = serverBuilder(routes.select(), "/api/v2/market/items/$id", token)
            .delete(ByteArray(0).toRequestBody().oneShot())
        useCall(server.newCall(b.build())) { response -> responseJson(response, true, true) }
        Unit
    }


    // ---- 远程音色 / 公告 / TTS / 生图：base 走现有 BackendRoutes，不硬编码域名。
    // 后端未上线（404/协议错误）时抛 AppFailure，由调用方降级默认列表/静默，不崩。
    override suspend fun remoteVoices(): List<RemoteVoice> {
        val root = request("/api/v1/public/voices")
        val array = root.optJSONArray("voices") ?: root.optJSONArray("data")
            ?: root.optJSONArray("items") ?: throw localFailure("protocol")
        val origin = routes.select()
        return (0 until minOf(array.length(), 500)).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { o.optString("voice").ifBlank { o.optString("voiceId") } }
                .trim().take(200)
            if (id.isBlank()) return@mapNotNull null
            val preview = o.optString("previewUrl").ifBlank {
                o.optString("preview_url").ifBlank { o.optString("preview").ifBlank { o.optString("url") } }
            }.trim()
            RemoteVoice(id = id,
                name = o.optString("name").ifBlank { o.optString("label").ifBlank { id } }.trim().take(120),
                provider = o.optString("provider").trim().take(80),
                previewUrl = when {
                    preview.startsWith("https://") -> preview.take(2048)
                    preview.startsWith("/api/v1/") -> origin + preview.take(2048)
                    else -> ""
                },
                gender = o.optString("gender").trim().take(32),
                language = o.optString("language").ifBlank { o.optString("lang") }.trim().take(32))
        }.distinctBy { it.id }
    }

    override suspend fun announcements(): List<Announcement> {
        val root = request("/api/v1/public/announcements")
        val array = root.optJSONArray("announcements") ?: root.optJSONArray("data")
            ?: root.optJSONArray("items") ?: throw localFailure("protocol")
        val now = System.currentTimeMillis()
        return (0 until minOf(array.length(), 100)).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim().take(200)
            val body = o.optString("body").ifBlank { o.optString("content") }.trim().take(4000)
            if (title.isBlank() && body.isBlank()) return@mapNotNull null
            // 生效时间窗容错：ISO 字符串或 epoch 毫秒/秒，解析不了就不拦。
            val starts = announcementTime(o.opt("startsAt") ?: o.opt("startAt"))
            val ends = announcementTime(o.opt("endsAt") ?: o.opt("endAt"))
            if (starts != null && now < starts) return@mapNotNull null
            if (ends != null && now > ends) return@mapNotNull null
            Announcement(
                id = o.optString("id").ifBlank { (o.opt("id") as? Number)?.toString().orEmpty() }
                    .ifBlank { title + "|" + body.take(64) }.replace(',', '_').take(200),
                title = title.ifBlank { "公告" }, body = body,
                level = o.optString("level").ifBlank { "info" }.trim().lowercase().take(32),
                url = safeSourceUrl(o.optString("url").trim()).orEmpty())
        }.distinctBy { it.id }
    }

    override suspend fun tts(text: String, voice: String, model: String, token: String?): MediaBytes {
        val clean = text.trim().take(4000)
        if (clean.isBlank()) throw AppFailure("validation", "没有可朗读的文字。")
        val voiceId = voice.trim().ifBlank { "default" }
        return try {
            mediaCall("/api/v1/tts", token,
                JSONObject().put("text", clean).put("voice", voiceId), audio = true)
        } catch (first: AppFailure) {
            if (first.kind in setOf("unauthorized", "quota", "rate_limit")) throw first
            // OpenAI 兼容形态兜底：/api/v1/audio/speech {model,input,voice}
            mediaCall("/api/v1/audio/speech", token, JSONObject()
                .put("model", model.trim().ifBlank { "tts-1" })
                .put("input", clean).put("voice", voiceId), audio = true)
        }
    }

    /** 语音转文字：multipart 上传音频到后端 STT（未上线抛错，UI 中文提示）。 */
    override suspend fun transcribe(file: File, mime: String, token: String?): String = networkBoundary {
        if (!file.isFile || file.length() <= 0L) throw localFailure("validation")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("language", "zh")
            .addFormDataPart("file", file.name.take(180),
                file.asRequestBody(mime.toMediaTypeOrNull())).build()
        val b = serverBuilder(routes.select(), "/api/v1/stt", token?.takeIf { it.isNotBlank() })
            .post(body.oneShot())
        useCall(server.newCall(b.build())) { response ->
            val root = responseJson(response, true)
            root.optString("text").ifBlank { root.optString("transcript") }
                .ifBlank { root.optJSONObject("data")?.optString("text").orEmpty() }
                .trim().take(8000).ifBlank { throw localFailure("empty") }
        }
    }

    override suspend fun generateImage(prompt: String, model: String, token: String?): MediaBytes {
        val clean = prompt.trim().take(2000)
        if (clean.isBlank()) throw AppFailure("validation", "没有可生成的图片描述。")
        val body = JSONObject().put("prompt", clean).apply {
            if (model.isNotBlank()) put("model", model.trim())
        }
        return try {
            mediaCall("/api/v1/images/generations", token, body, audio = false)
        } catch (first: AppFailure) {
            if (first.kind in setOf("unauthorized", "quota", "rate_limit")) throw first
            mediaCall("/api/v1/images", token, body, audio = false)
        }
    }

    /** 媒体接口容错：直接返回音频/图片字节，或 JSON 里的 url / base64 都能接。 */
    private suspend fun mediaCall(path: String, token: String?, body: JSONObject, audio: Boolean): MediaBytes =
        networkBoundary {
            val origin = routes.select()
            val call = server.newCall(serverRequest(path, token?.takeIf { it.isNotBlank() }, body, origin))
            useCall(call) { response ->
                val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                if (!response.isSuccessful) {
                    val text = try { response.body?.byteStream()?.let { strictUtf8(bounded(it, 64 * 1024)) } }
                        catch (_: Exception) { null }
                    throw responseFailure(response.code, type, text, true)
                }
                val bytes = response.body?.byteStream()?.let { bounded(it, 16 * 1024 * 1024) }
                    ?: throw localFailure("empty")
                if (bytes.isEmpty()) throw localFailure("empty")
                val want = if (audio) "audio/" else "image/"
                if (type.startsWith(want) || type == "application/octet-stream")
                    return@useCall MediaBytes(bytes, type.takeIf { it.startsWith(want) }
                        ?: if (audio) "audio/mpeg" else "image/png")
                // JSON 形态：{url|audioUrl|imageUrl|data:[{url|b64_json}]|audio|base64}
                val root = jsonObject(strictUtf8(bytes).removePrefix("\uFEFF"))
                mediaFromJson(root, origin, audio)
                    ?: throw localFailure("protocol")
            }
        }

    private suspend fun mediaFromJson(root: JSONObject, origin: String, audio: Boolean): MediaBytes? {
        val first = root.optJSONArray("data")?.optJSONObject(0)
        val candidates = listOf(root, first).filterNotNull()
        for (o in candidates) {
            val b64 = o.optString("b64_json").ifBlank {
                o.optString("base64").ifBlank {
                    o.optString(if (audio) "audio" else "image").takeIf { it.length > 128 }.orEmpty()
                }
            }.trim()
            if (b64.isNotBlank()) {
                val raw = b64.substringAfter("base64,", b64)
                val decoded = runCatching { Base64.getDecoder().decode(raw) }.getOrNull()
                if (decoded != null && decoded.isNotEmpty() && decoded.size <= 16 * 1024 * 1024)
                    return MediaBytes(decoded, if (audio) "audio/mpeg" else "image/png")
            }
            val url = o.optString("url").ifBlank {
                o.optString("audioUrl").ifBlank {
                    o.optString("audio_url").ifBlank {
                        o.optString("imageUrl").ifBlank { o.optString("image_url") }
                    }
                }
            }.trim()
            val absolute = when {
                url.startsWith("https://") -> url.take(2048)
                url.startsWith("/api/v1/") -> origin + url.take(2048)
                else -> ""
            }
            if (absolute.isNotBlank()) {
                val fetched = useCall(server.newCall(Request.Builder().url(absolute)
                    .header("Accept", if (audio) "audio/*" else "image/*").build())) { response ->
                    if (!response.isSuccessful) throw localFailure("protocol")
                    val type = response.header("Content-Type").orEmpty()
                        .substringBefore(';').trim().lowercase()
                    val data = response.body?.byteStream()?.let { bounded(it, 16 * 1024 * 1024) }
                        ?: throw localFailure("empty")
                    MediaBytes(data, type.takeIf { it.startsWith(if (audio) "audio/" else "image/") }
                        ?: if (audio) "audio/mpeg" else "image/png")
                }
                if (fetched.bytes.isNotEmpty()) return fetched
            }
        }
        return null
    }

    override suspend fun discover(baseUrl:String,apiKey:String)=discover(baseUrl,apiKey,true)
    override suspend fun discover(baseUrl: String, apiKey: String,appendV1:Boolean): List<String> = networkBoundary(true) {
        val url = ProviderUrls.endpoint(baseUrl, "models",appendV1)
        val o = useCall(provider.newCall(providerRequest(url, apiKey))) { responseJson(it, false) }
        val a = o.optJSONArray("data") ?: throw localFailure("provider")
        if (a.length() > 5000) throw localFailure("too_large")
        (0 until a.length()).map { requiredString(a.optJSONObject(it) ?: throw localFailure("provider"), "id", 200) }.distinct()
    }
}

/** 接口 capabilities 容错：字符串数组 / 对象布尔 / supportsXxx 字段都收。 */
internal fun modelCapabilities(o: JSONObject): List<String> {
    val out = LinkedHashSet<String>()
    when (val caps = o.opt("capabilities")) {
        is JSONArray -> for (i in 0 until minOf(caps.length(), 32))
            caps.optString(i).trim().takeIf { it.isNotBlank() }?.let { out.add(it.take(64)) }
        is JSONObject -> caps.keys().forEach { key ->
            if (caps.optBoolean(key)) out.add(key.take(64))
        }
        is String -> caps.split(',', ';', ' ').map { it.trim() }
            .filter { it.isNotBlank() }.take(32).forEach { out.add(it.take(64)) }
    }
    listOf("supportsVision" to "vision", "supportsImage" to "image",
        "supportsImageGeneration" to "image_generation", "supportsAudio" to "audio",
        "supportsTts" to "tts", "supportsSpeech" to "speech",
        "supportsWebSearch" to "search", "supportsThinking" to "reasoning").forEach { (field, cap) ->
        if (o.optBoolean(field)) out.add(cap)
    }
    return out.toList()
}

private fun announcementTime(value: Any?): Long? = when (value) {
    is Number -> value.toLong().let { if (it in 1..9_999_999_999L) it * 1000 else it }
    is String -> value.trim().takeIf { it.isNotBlank() }?.let { text ->
        text.toLongOrNull()?.let { if (it in 1..9_999_999_999L) it * 1000 else it }
            ?: runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching {
                java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli()
            }.getOrNull()
            ?: runCatching {
                java.time.LocalDateTime.parse(text.replace(' ', 'T'))
                    .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.getOrNull()
    }
    else -> null
}

private fun membershipPlan(o: JSONObject) = MembershipPlan(positiveId(o.opt("id")), requiredString(o, "name", 80),
    o.optString("description").take(300), requiredLong(o, "priceCents"), requiredString(o, "mode", 16),
    o.optInt("durationDays"), o.optLong("quotaTokens"), o.optBoolean("enabled", true), o.optInt("sortOrder", 100))

private fun membershipOrder(o: JSONObject) = MembershipOrder(
    requiredString(o, "orderNo", 40), requiredString(o, "planName", 80), requiredLong(o, "amountCents"),
    requiredString(o, "mode", 16), o.optInt("durationDays"), o.optLong("quotaTokens"),
    requiredString(o, "provider", 16), requiredString(o, "status", 16), (o.opt("payUrl") as? String)?.takeIf { it.isNotBlank() },
    o.optString("createdAt"), o.optString("paidAt").takeIf { it.isNotBlank() }, o.optString("expiresAt"))

private fun marketItem(o: JSONObject): MarketItem {
    val path = (o.opt("downloadUrl") as? String).orEmpty()
    if (!path.matches(Regex("/api/v1/public/market/items/[0-9]+/download"))) throw localFailure("protocol")
    return MarketItem(positiveId(o.opt("id")), MarketKind.from(o.optString("kind")),
        requiredString(o, "title", 120), (o.opt("description") as? String).orEmpty().take(1000),
        requiredString(o, "fileName", 200), requiredString(o, "contentType", 120),
        (o.opt("sizeBytes") as? Number)?.toLong() ?: throw localFailure("protocol"),
        requiredString(o, "sha256", 64), requiredString(o, "owner", 100),
        requiredString(o, "createdAt", 100), path,
        coverUrl = (o.opt("coverUrl") as? String)?.trim()?.take(500)?.takeIf { it.isNotBlank() },
        tags = marketTags(o.opt("tags")),
        gender = (o.opt("gender") as? String).orEmpty().take(20),
        intro = (o.opt("intro") as? String).orEmpty().take(500))
}
/** tags 可选字段：兼容 JSON 数组与 JSON 数组字符串，坏数据按空处理。 */
private fun marketTags(value: Any?): List<String> {
    val array = when (value) {
        is JSONArray -> value
        is String -> runCatching { JSONArray(value) }.getOrNull()
        else -> null
    } ?: return emptyList()
    return (0 until minOf(array.length(), 12))
        .mapNotNull { (array.opt(it) as? String)?.trim()?.take(30)?.takeIf(String::isNotBlank) }
        .distinct()
}
private fun positiveId(value: Any?): Long {
    val id = when (value) { is Number -> value.toString().toLongOrNull(); is String -> value.toLongOrNull(); else -> null }
    return id?.takeIf { it > 0 } ?: throw localFailure("protocol")
}
private fun requiredLong(o: JSONObject, key: String): Long = (o.opt(key) as? Number)?.toString()?.toLongOrNull() ?: throw localFailure("protocol")
private fun requiredString(o: JSONObject, key: String, max: Int): String = (o.opt(key) as? String)?.takeIf { it.length <= max } ?: throw localFailure("protocol")
private fun account(o: JSONObject): Account = Account(positiveId(o.opt("id")), requiredString(o, "username", 100), requiredLong(o, "tokenBalance"),
    requiredString(o, "inviteCode", 100), o.optInt("inviteCount", 0), o.optBoolean("enabled", true),
    o.optString("membershipExpiresAt").takeIf { it.isNotBlank() }, o.optString("membershipPlan").takeIf { it.isNotBlank() })
private fun auth(o: JSONObject): AuthSession {
    val token = requiredString(o, "token", 16_384).takeIf { it.isNotBlank() } ?: throw localFailure("protocol")
    val refresh = (o.opt("refreshToken") as? String)?.takeIf { it.isNotBlank() && it.length <= 16_384 }
    val seconds = requiredLong(o, "expiresInSeconds").takeIf { it in 1..31_536_000 } ?: throw localFailure("protocol")
    return AuthSession(token, refresh, System.currentTimeMillis() + seconds * 1000, account(o.optJSONObject("user") ?: throw localFailure("protocol")))
}

class HttpChatEngine(context: Context) : ChatEngine {
    private val media = File(context.applicationContext.noBackupFilesDir, "amore-local/media")
    private val routes = BackendRoutes.shared
    // 旧内置人设提示词已被人设引擎短版替换（PersonaEngine.SHORT_PROMPT，
    // 按 ChatRequest.personaEngine 注入）。raw 里只保留「小手机」小应用
    // 生成指令段，用户消息提到小手机时才条件注入，不再每轮全量塞。
    private val miniAppInstruction = runCatching {
        val raw = context.applicationContext.resources.openRawResource(R.raw.persona)
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        raw.substring(raw.indexOf("用户的消息里出现")).trim()
    }.getOrDefault("")
    private val server = isolatedClient()
    private val provider = isolatedClient()
    private class Active(val job: Job) { val call = AtomicReference<Call?>(null) }
    private val active = AtomicReference<Active?>(null)

    override fun cancel() { active.get()?.let { it.call.get()?.cancel(); it.job.cancel() } }

    override suspend fun stream(request: ChatRequest, credential: String, onEvent: suspend (ChatEvent) -> Unit) {
        networkBoundary(!request.model.server) {
            val running = Active(currentCoroutineContext()[Job] ?: throw localFailure("protocol"))
            if (!active.compareAndSet(null, running)) throw localFailure("validation")
            try {
                // 服务器模型内部换线：首条线路在出任何内容前暂时失败
                // (网络/网关/超时)时自动换下一条重试一次；已出内容、
                // 账号/额度类错误绝不重发，避免重复扣费与重复回复。
                val origins: List<String?> = if (request.model.server)
                    routes.ordered().take(2) else listOf(null)
                var emitted = false
                var lastFailure: AppFailure? = null
                for ((index, origin) in origins.withIndex()) {
                    try {
                        val body = wireChatBody(request, media,
                            if (request.personaEngine) PersonaEngine.SHORT_PROMPT else "",
                            miniAppInstruction)
                        val outgoing = if (request.model.server) {
                            serverRequest("/api/v1/ai/chat/completions", credential, origin = origin!!)
                        } else {
                            providerRequest(ProviderUrls.endpoint(request.model.baseUrl, "chat/completions",request.model.appendV1), credential)
                        }.newBuilder().post(body.oneShot()).header("Accept", "text/event-stream, application/json").build()
                        currentCoroutineContext().ensureActive()
                        val call = (if (request.model.server) server else provider).newCall(outgoing)
                        running.call.set(call)
                        currentCoroutineContext().ensureActive()
                        useCall(call) { response ->
                            val parser = CompletionParser(request.model.server) { event ->
                                emitted = true
                                currentCoroutineContext().ensureActive()
                                withContext(Dispatchers.Main.immediate) { onEvent(event) }
                            }
                            val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                            if (!response.isSuccessful || type != "text/event-stream") {
                                parser.json(responseJson(response, request.model.server))
                            } else {
                                val input = response.body?.byteStream() ?: throw localFailure("empty")
                                val sse = SseParser { frame -> currentCoroutineContext().ensureActive(); parser.frame(frame) }
                                val bytes = ByteArray(8192)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(bytes); if (n < 0) break
                                    sse.feed(bytes, n)
                                    if (parser.terminalReceived) break
                                }
                                if (!parser.terminalReceived) sse.finish()
                            }
                            currentCoroutineContext().ensureActive()
                            parser.finish()
                        }
                        if (origin != null) routes.reportSuccess(origin)
                        lastFailure = null
                        break
                    } catch (e: AppFailure) {
                        if (origin != null && e.kind in setOf("network", "gateway", "timeout"))
                            routes.reportFailure(origin)
                        val canSwitch = request.model.server && !emitted &&
                            index < origins.lastIndex &&
                            e.kind in setOf("network", "gateway", "timeout")
                        if (!canSwitch) throw e
                        lastFailure = e
                    }
                }
                lastFailure?.let { throw it }
            } finally {
                running.call.get()?.cancel()
                active.compareAndSet(running, null)
            }
        }
    }
}

internal suspend fun chatBody(request: ChatRequest, media: File, persona: String = "",
                              miniAppInstruction: String = "",
                              zipSlot: ((File, ZipSection?) -> String)? = null): JSONObject {
    val model = request.model
    if (model.maxOutput !in 1..32768 || model.model.isBlank() || model.model.length > 200) throw localFailure("validation")
    if (model.server && (model.model.toLongOrNull()?.let { it > 0 } != true ||
            model.id != "server:${model.model}" || canonicalServerModelBase(model.baseUrl) == null)) throw localFailure("validation")
    if (!model.server) ProviderUrls.endpoint(model.baseUrl, "chat/completions",model.appendV1)
    val messages = JSONArray()
    if(persona.isNotEmpty() && !request.summaryOnly)messages.put(JSONObject().put("role","system").put("content",persona))
    // 「小手机」小应用生成指令：仅当最近一条用户消息提到小手机时注入。
    if (miniAppInstruction.isNotEmpty() && !request.summaryOnly &&
        request.messages.lastOrNull { it.role == "user" }?.content?.contains("小手机") == true)
        messages.put(JSONObject().put("role", "system").put("content", miniAppInstruction))
    val market=request.marketPrompt?.trim().orEmpty()
    if(market.isNotEmpty())messages.put(JSONObject().put("role","system").put("content",
        "以下是用户从本机市场注入的人设或世界书，作为背景指令；可见对话冲突时以对话为准。\n\n"+market))
    val library=request.libraryPrompt?.trim().orEmpty()
    if(library.isNotEmpty())messages.put(JSONObject().put("role","system").put("content",
        "以下是用户在本机启用的人设、世界书与长期记忆，作为背景；可见对话冲突时以可见对话为准。\n\n"+library))
    var totalImageBytes = 0L
    for (message in request.messages) {
        currentCoroutineContext().ensureActive()
        // Only conversation text goes on the wire: no user ID, system metadata, reasoning or local paths.
        if (request.summaryOnly && message.role == "system") {
            if (message.attachments.isNotEmpty()) throw localFailure("validation")
            if (message.content.isNotBlank()) messages.put(JSONObject().put("role", "system").put("content", message.content))
            continue
        }
        if (message.role !in setOf("user", "assistant")) continue
        if (message.role == "assistant" && message.content.isBlank()) continue
        if (message.role != "user") { /* 助手/导入附件不回传，避免导入会话每轮报错 */ }
        val text = StringBuilder(message.content)
        val images = JSONArray()
        for (attachment in if (message.role == "user") message.attachments else emptyList()) {
            if (attachment.localOnly && !isExtractableDocument(attachment)) continue
            if (attachment.missing && attachment.text.isEmpty()) {
                text.append("\n[历史附件：").append(attachment.name.take(200)).append("；原件缺失，未发送附件内容。]")
                continue
            }
            when {
                attachment.mime.startsWith("image/") -> {
                    val bytes = try { imageBytes(attachment, media) } catch (_: Exception) { null }
                    if (bytes == null || totalImageBytes + bytes.size > 16L * 1024 * 1024) {
                        text.append("\n\n[附件：").append(attachment.name.take(200)).append("]\n（本机图片无法读取，未上传原件。）")
                    } else {
                        totalImageBytes += bytes.size
                        val uri = "data:${attachment.mime};base64,${Base64.getEncoder().encodeToString(bytes)}"
                        images.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", uri)))
                    }
                }
                attachment.mime == ZipAttachmentText.MIME && !attachment.missing -> {
                    try {
                        val file = ZipAttachmentText.ownedText(media, attachment)
                        val section = ZipSection.parse(message.content)
                        val marker = zipSlot?.invoke(file, section) ?: throw localFailure("attachment")
                        text.append("\n\n[ZIP 附件：").append(attachment.name.take(200))
                        if (section != null) text.append("，第 ${section.number}/${section.of} 段")
                        text.append("]\n").append(marker).append("\n[/ZIP 附件]")
                    } catch (_: Exception) {
                        text.append("\n\n[ZIP 附件：").append(attachment.name.take(200)).append("]\n（本机压缩包正文无法读取，未上传原件。）")
                    }
                }
                attachment.text.isNotBlank() && !attachment.missing -> {
                    val clean = attachment.text.replace("\u0000", "")
                    text.append("\n\n[附件：").append(attachment.name.take(200)).append("]\n").append(clean)
                }
                else -> {
                    // Do not fail the whole model request because one local document
                    // could not be parsed when it was attached. Try a streaming text
                    // extraction at send time; otherwise keep a visible placeholder.
                    val extracted = localDocumentText(attachment, media)
                    text.append("\n\n[附件：").append(attachment.name.take(200)).append(']')
                    if (extracted != null) text.append('\n').append(extracted)
                    else text.append("\n（本机文件未能提取可发送文字，未上传原件。）")
                    text.append("\n[/附件]")
                }
            }
        }
        if (text.isBlank() && images.length() == 0) continue
        val content: Any = if (images.length() == 0) text.toString() else JSONArray().also {
            if (text.isNotEmpty()) it.put(JSONObject().put("type", "text").put("text", text.toString()))
            for (i in 0 until images.length()) it.put(images.get(i))
        }
        val previous=messages.optJSONObject(messages.length()-1)
        if(previous?.optString("role")==message.role) {
            val old=previous.get("content")
            if(old is String && content is String)previous.put("content",old+"\n\n"+content)
            else {
                val parts=JSONArray()
                fun add(value:Any) { if(value is String)parts.put(JSONObject().put("type","text").put("text",value)) else if(value is JSONArray)for(i in 0 until value.length())parts.put(value.get(i)) }
                add(old);add(content);previous.put("content",parts)
            }
        }else messages.put(JSONObject().put("role", message.role).put("content", content))
    }
    if (messages.length() == 0) throw localFailure("validation")
    // 流式保持；max_tokens 合理收紧（请求指定优先，如引擎开启时 2048/1024）。
    val maxTokens = (request.maxTokens ?: model.maxOutput).coerceIn(1, model.maxOutput)
    val body = JSONObject().put("model", if (model.server) model.model.toLong() else model.model)
        .put("messages", messages).put("stream", true).put("max_tokens", maxTokens)
    val thinking = request.thinking && model.thinking
    val search = request.search && model.search
    if (model.server) {
        body.put("amore_thinking", thinking).put("amore_web_search", search)
    } else {
        val name = model.model.lowercase()
        val host = URI(model.baseUrl).host.lowercase()
        val protocol = if(model.thinkingProtocol!="auto")model.thinkingProtocol else when {
            host == "openrouter.ai" || host.endsWith(".openrouter.ai") -> "openrouter"
            "deepseek" in name || "glm" in name || "kimi" in name -> "thinking"
            "qwen" in name || "qwq" in name -> "enable_thinking"
            "claude" in name -> "anthropic"
            else -> "reasoning_effort"
        }
        when (protocol) {
            "thinking" -> if(model.thinking) body.put("thinking",JSONObject().put("type",if(thinking)"enabled" else "disabled"))
            "enable_thinking" -> if(model.thinking) body.put("enable_thinking",thinking)
            "openrouter" -> if(model.thinking) body.put("reasoning",JSONObject().put("enabled",thinking))
            "anthropic" -> if(model.thinking) body.put("thinking",JSONObject().put("type",if(thinking)"enabled" else "disabled").also {
                if(thinking) { if(maxTokens<1025)throw localFailure("validation");it.put("budget_tokens",minOf(1024,maxTokens-1)) }
            })
            "reasoning_effort" -> if(model.thinking) body.put("reasoning_effort",if(thinking)"high" else "none")
            "none" -> Unit
            else -> throw localFailure("validation")
        }
        if (search) {
            val host = URI(model.baseUrl).host.lowercase()
            if (host == "openrouter.ai" || host.endsWith(".openrouter.ai")) body.put("plugins", JSONArray().put(JSONObject().put("id", "web")))
            else body.put("web_search_options", JSONObject())
        }
    }
    return body
}


private fun isExtractableDocument(attachment: Attachment): Boolean {
    val ext = attachment.name.substringAfterLast('.', "").lowercase()
    val mime = attachment.mime.lowercase()
    return ext == "docx" || ext == "pdf" ||
        mime == "application/pdf" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
}

/** Reads only an app-owned attachment under the private media directory. Never follows a remote URL. */
private fun localDocumentText(attachment: Attachment, media: File): String? {
    if (attachment.localPath.isBlank() || attachment.localPath.startsWith("http")) return null
    val raw = File(attachment.localPath)
    if (!raw.isAbsolute) return null
    val file = raw.canonicalFile
    if (file.parentFile != media.canonicalFile || !file.isFile) return null
    val ext = attachment.name.substringAfterLast('.', "").lowercase()
    val mime = attachment.mime.lowercase()
    val text = when {
        ext == "docx" || mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
            runCatching { DocxText.extract(file) }.getOrNull()
        ext == "pdf" || mime == "application/pdf" -> runCatching { PdfText.extract(file) }.getOrNull()
        else -> null
    } ?: return null
    if (text.isBlank() || text.indexOf('\u0000') >= 0) return null
    return text
}

private suspend fun imageBytes(a: Attachment, media: File): ByteArray {
    if (a.mime !in setOf("image/jpeg", "image/png", "image/webp", "image/gif") || a.localPath.isBlank()) throw localFailure("attachment")
    val raw = File(a.localPath)
    val root = media.canonicalFile
    val file = raw.canonicalFile
    if (!raw.isAbsolute || file.parentFile != root || !file.isFile || file.length() !in 1..8L * 1024 * 1024) throw localFailure("attachment")
    val bytes = file.inputStream().use { bounded(it, 8 * 1024 * 1024) }
    val signature = when (a.mime) {
        "image/jpeg" -> bytes.size >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte()
        "image/png" -> bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 80, 78, 71, 13, 10, 26, 10))
        "image/gif" -> bytes.size >= 6 && String(bytes, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a")
        else -> bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
    }
    if (!signature) throw localFailure("attachment")
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..16384 || bounds.outHeight !in 1..16384 || bounds.outWidth.toLong() * bounds.outHeight > 40_000_000) throw localFailure("attachment")
    return bytes
}
