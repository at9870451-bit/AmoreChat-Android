package app.amorechat.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Process-wide theme state shared by Compose and plain Kotlin call sites.
 * Reads are synchronous (the value is a Compose snapshot state), writes always
 * happen on the main thread, and every network failure keeps the cached theme.
 */
object ThemeManager {
    var config by mutableStateOf(ThemeConfig())
        private set
    var gallery by mutableStateOf<List<ThemeSummary>>(emptyList())
        private set
    var appliedName by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    private const val PREFS = "standalone.theme"
    private const val KEY_CONFIG = "config"
    private const val KEY_NAME = "name"
    private var appContext: Context? = null
    private var tokenProvider: () -> String? = { null }

    fun bind(context: Context, token: () -> String?) {
        appContext = context.applicationContext
        tokenProvider = token
        loadCache()
    }

    private fun loadCache() {
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
        appliedName = prefs.getString(KEY_NAME, null)
        val raw = prefs.getString(KEY_CONFIG, null) ?: return
        runCatching { config = ThemeCodec.parseObject(JSONObject(raw)) }
    }

    private fun persist() {
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
        prefs.edit().putString(KEY_CONFIG, config.toJson().toString()).putString(KEY_NAME, appliedName).apply()
    }

    // ---------------------------------------------------------------- tokens

    fun color(hex: String?, fallback: Color): Color = parseThemeColor(hex) ?: fallback

    val inputBg: Color? get() = config.inputBar.bg?.let { parseThemeColor(it) }
    val inputFg: Color? get() = config.inputBar.fg?.let { parseThemeColor(it) }
    val inputPlaceholder: Color? get() = config.inputBar.placeholder?.let { parseThemeColor(it) }
    val inputBorder: Color? get() = config.inputBar.borderColor?.let { parseThemeColor(it) }
    val inputCaret: Color? get() = config.inputBar.caret?.let { parseThemeColor(it) }
    val inputRadius: Float get() = config.inputBar.radius ?: 29f
    val inputBorderWidth: Float get() = config.inputBar.borderWidth ?: 0.7f
    val inputFontSize: Float get() = config.inputBar.fontSize ?: 16.5f
    val inputAlpha: Float get() = config.inputBar.alpha ?: 1f
    val userBubbleBg: Color? get() = config.userBubble.bg?.let { parseThemeColor(it) }
    val assistantBubbleBg: Color? get() = config.assistantBubble.bg?.let { parseThemeColor(it) }
    val accent: Color get() = parseThemeColor(config.accent) ?: Color(0xFF3363D6)

    // ---------------------------------------------------------------- remote

    suspend fun refreshFromServer(baseUrl: String) = withContext(Dispatchers.IO) {
        busy = true
        try {
            val token = tokenProvider()
            gallery = runCatching { fetchSummaries(baseUrl) }.getOrElse { gallery }
            if (token != null) {
                val payload = runCatching { get(baseUrl + "/api/v1/user/theme", token) }.getOrNull()
                val cfg = payload?.optJSONObject("config")
                if (cfg != null) {
                    val parsed = ThemeCodec.parseObject(cfg)
                    withContext(Dispatchers.Main) {
                        config = parsed
                        appliedName = payload.optString("themeName").takeIf { it.isNotBlank() && it != "null" }
                        persist()
                    }
                }
            }
            lastError = null
        } catch (e: Exception) {
            lastError = e.message
        } finally {
            withContext(Dispatchers.Main) { busy = false }
        }
    }

    suspend fun applyTheme(baseUrl: String, id: Long, name: String?) = withContext(Dispatchers.IO) {
        val token = tokenProvider() ?: return@withContext
        runCatching { post(baseUrl + "/api/v1/user/theme", token, JSONObject().put("themeId", id)) }
        withContext(Dispatchers.Main) { appliedName = name }
        refreshFromServer(baseUrl)
    }

    suspend fun applyCustom(baseUrl: String, cfg: ThemeConfig) = withContext(Dispatchers.IO) {
        withContext(Dispatchers.Main) { config = cfg; persist() }
        val token = tokenProvider() ?: return@withContext
        runCatching {
            post(baseUrl + "/api/v1/user/theme/custom", token, JSONObject().put("config", cfg.toJson()))
        }
    }

    fun resetToDefault() {
        config = ThemeConfig()
        appliedName = null
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
    }

    private fun fetchSummaries(baseUrl: String): List<ThemeSummary> {
        val conn = URL(baseUrl + "/api/v1/themes").openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        tokenProvider()?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        return conn.inputStream.bufferedReader().use { reader ->
            ThemeCodec.summaries(org.json.JSONArray(reader.readText()))
        }.also { conn.disconnect() }
    }

    private fun get(url: String, token: String): JSONObject? = request(url, token, null)

    private fun post(url: String, token: String, body: JSONObject): JSONObject? = request(url, token, body)

    private fun request(url: String, token: String, body: JSONObject?): JSONObject? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        return text.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
    }
}

/** Serialises the same protocol v1 shape the server stores. */
fun ThemeConfig.toJson(): JSONObject = JSONObject().apply {
    put("schema_version", schemaVersion)
    themeId?.let { put("theme_id", it) }
    themeName?.let { put("theme_name", it) }
    put("background", JSONObject().put("type", "color").put("color", background ?: "#FFFFFF"))
    put("user_bubble", JSONObject().apply {
        userBubble.bg?.let { put("bg", it) }
        userBubble.fg?.let { put("fg", it) }
        userBubble.radius?.let { put("radius", it) }
    })
    put("assistant_bubble", JSONObject().apply {
        assistantBubble.bg?.let { put("bg", it) }
        assistantBubble.fg?.let { put("fg", it) }
        assistantBubble.radius?.let { put("radius", it) }
    })
    put("input_bar", JSONObject().apply {
        inputBar.bg?.let { put("bg", it) }
        inputBar.fg?.let { put("fg", it) }
        inputBar.placeholder?.let { put("placeholder", it) }
        inputBar.borderColor?.let { put("borderColor", it) }
        inputBar.radius?.let { put("radius", it) }
        inputBar.borderWidth?.let { put("borderWidth", it) }
        inputBar.alpha?.let { put("alpha", it) }
        inputBar.blur?.let { put("blur", it) }
        inputBar.fontSize?.let { put("fontSize", it) }
        inputBar.caret?.let { put("caret", it) }
        inputBar.imageUrl?.let { put("imageUrl", it) }
    })
    accent?.let { put("buttons", JSONObject().put("primaryBg", it)) }
}