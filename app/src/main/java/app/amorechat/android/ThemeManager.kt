package app.amorechat.android

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

data class ThemeSelection(val config: ThemeConfig = ThemeConfig(), val explicit: Boolean = false)

/** Theme changes update Compose presentation without recreating the chat state. */
object ThemeManager {
    var config by mutableStateOf(ThemeConfig())
        private set
    var gallery by mutableStateOf<List<ThemeSummary>>(emptyList())
        private set
    var favorites by mutableStateOf<List<ThemeSummary>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    val appliedName get() = config.themeName

    private var context: Context? = null
    private var owner: Long? = null
    private var bound = false
    private var explicit = false
    private var epoch = 0
    private val operations = Mutex()
    private val prefs get() = context?.getSharedPreferences("standalone.theme", Context.MODE_PRIVATE)
    private val scopeKey get() = owner?.toString() ?: "guest"
    private val presetIds = mapOf(-1L to "christmas", -2L to "spring")
    private var builtIn: List<ThemeSummary> = emptyList()

    internal fun bundled(id: Long): ThemeConfig? {
        val code = presetIds[id] ?: return null
        val app = context ?: return null
        return runCatching { app.assets.open("theme-presets/$code.json").bufferedReader().use { reader ->
            val raw = JSONObject(reader.readText()).put("theme_id", id)
            ThemeCodec.parseObject(raw)
        } }.getOrNull()
    }

    private fun catalog(online: List<ThemeSummary>): List<ThemeSummary> =
        online.filter { remote -> builtIn.none { it.code == remote.code && it.version > remote.version } } +
            builtIn.filter { preset -> online.none { it.code == preset.code && it.version >= preset.version } }

    internal fun bind(context: Context, accountID: Long?) {
        this.context = context.applicationContext
        builtIn = presetIds.entries.mapNotNull { (id, code) -> bundled(id)?.let { cfg ->
            ThemeSummary(id, code, cfg.themeName ?: code, code, cfg.themeVersion ?: 1, cfg.assets.text("preview"), true)
        } }
        selectAccount(accountID)
        gallery = catalog(gallery.filter { it.id > 0 })
    }

    internal fun selectAccount(id: Long?) {
        if (bound && id == owner) return
        bound = true
        owner = id
        epoch++
        config = load("theme.$scopeKey")?.takeIf { it.available() } ?: ThemeConfig()
        explicit = prefs?.getBoolean("explicit.$scopeKey", false) == true
        favorites = emptyList()
        lastError = null
        gallery = catalog(prefs?.getString("gallery", null)?.let { runCatching { ThemeCodec.summaries(JSONArray(it)) }.getOrNull() }.orEmpty())
    }

    internal fun draft(): ThemeConfig? = load("draft.$scopeKey")

    internal fun saveDraft(value: ThemeConfig?) {
        val editor = prefs?.edit() ?: return
        if (value == null) editor.remove("draft.$scopeKey")
        else editor.putString("draft.$scopeKey", value.toJson().toString())
        editor.apply()
    }

    private fun load(key: String): ThemeConfig? = prefs?.getString(key, null)?.let {
        runCatching { ThemeCodec.parseObject(JSONObject(it)) }.getOrNull()
    }

    private fun persist() {
        prefs?.edit()?.putString("theme.$scopeKey", config.toJson().toString())
            ?.putBoolean("explicit.$scopeKey", explicit)?.apply()
    }

    internal fun expire() {
        if (!config.available()) { config = ThemeConfig(); persist() }
    }

    internal suspend fun refresh(api: AmoreApi, personal: (suspend () -> ThemeSelection)?,
                                 saved: (suspend () -> List<ThemeSummary>)?) = run {
        val revision = epoch
        expire()
        val remote = api.themeGallery()
        if (revision != epoch) return@run
        gallery = catalog(remote)
        cacheGallery(remote)
        val selection = personal?.invoke()
        if (revision != epoch) return@run
        val localOverride = explicit && (prefs?.getBoolean("localOnly.$scopeKey", false) == true)
        if (!localOverride && selection?.explicit == true) {
            explicit = true
            config = selection.config.takeIf { it.available() } ?: ThemeConfig()
            persist()
        } else if (!explicit) {
            val now = Instant.now()
            val festival = remote.firstOrNull { it.scheduled(now) }
            if (festival != null) {
                val candidate = api.themeConfig(festival.id)
                if (revision != epoch) return@run
                config = candidate.takeIf { it.available() } ?: ThemeConfig()
            } else config = ThemeConfig()
            persist()
        }
        val list = saved?.invoke().orEmpty()
        if (revision == epoch) favorites = list
    }

    internal suspend fun apply(value: ThemeConfig, localOnly: Boolean = false, upload: suspend () -> Unit) = run {
        val revision = epoch
        require(value.available()) { "主题已过期" }
        upload()
        if (revision != epoch) return@run
        explicit = true
        config = value
        prefs?.edit()?.putBoolean("localOnly.$scopeKey", localOnly)?.apply()
        persist()
    }

    internal suspend fun favorite(theme: ThemeSummary, update: suspend () -> Boolean) = run {
        val revision = epoch
        val selected = update()
        if (revision != epoch) return@run
        favorites = favorites.filterNot { it.id == theme.id } + if (selected) listOf(theme) else emptyList()
    }

    internal fun report(error: String?) { lastError = error }

    private suspend fun run(operation: suspend () -> Unit): Boolean = operations.withLock {
        busy = true
        lastError = null
        try {
            operation()
            true
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) {
            lastError = (failure as? AppFailure)?.message ?: "主题操作未完成，请检查连接或配置。"
            false
        } finally { busy = false }
    }

    private fun cacheGallery(catalog: List<ThemeSummary>) {
        val array = JSONArray()
        for (item in catalog) array.put(JSONObject().put("id", item.id).put("name", item.name)
            .put("code", item.code).put("category", item.category).put("version", item.version)
            .put("official", item.official).put("previewUrl", item.previewUrl)
            .put("startAt", item.startsAt?.toString()).put("endAt", item.endsAt?.toString()))
        prefs?.edit()?.putString("gallery", array.toString())?.apply()
    }
}
