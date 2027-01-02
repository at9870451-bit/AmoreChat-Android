package app.amorechat.android

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.time.Instant
import java.util.UUID
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Cloud is a read-only catalogue; selection, favorites, drafts and images are device-local. */
object ThemeManager {
    internal const val MAX_THEMES = 100
    internal const val MAX_CONFIG_BYTES = 512 * 1024
    internal const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    private const val CATALOG = "catalog"
    private const val SELECTION = "theme"
    private const val FAVORITES = "favorites"
    private const val DRAFT = "draft"

    var config by mutableStateOf(ThemeConfig()); private set
    var gallery by mutableStateOf<List<ThemeSummary>>(emptyList()); private set
    var favorites by mutableStateOf<List<ThemeSummary>>(emptyList()); private set
    var busy by mutableStateOf(false); private set
    var lastError by mutableStateOf<String?>(null); private set
    val appliedName get() = config.themeName

    private var context: Context? = null
    private var initialized = false
    private var refreshed = false
    private var remote = emptyList<ThemeSummary>()
    private var details = emptyMap<Long, ThemeConfig>()
    private var favoriteIDs = emptySet<Long>()
    private var builtIn = emptyList<ThemeSummary>()
    // Pink first: it is the default theme, so it leads the gallery.
    // 十四套角色主题并列可选（蜜桃/御姐/少年/国风/赛博/森系/霸总/阳光/公子/赛博少年/骑士/血族/医生/电竞），默认仍蜜桃。
    private val presets = AmoreStyles.all.associate { it.presetId to it.category } +
        mapOf(-1L to "christmas", -2L to "spring")
    private val prefs get() = context?.getSharedPreferences("standalone.theme", Context.MODE_PRIVATE)
    private val operations = Mutex()

    internal fun boundedObject(raw: String, limit: Int = MAX_CONFIG_BYTES): JSONObject {
        require(raw.toByteArray(Charsets.UTF_8).size <= limit)
        var depth = 0; var quoted = false; var escaped = false
        for (c in raw) {
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{', '[' -> { depth++; require(depth <= 32) }
                '}', ']' -> { depth--; require(depth >= 0) }
            }
        }
        require(!quoted && depth == 0)
        val parser = JSONTokener(raw)
        val result = parser.nextValue() as? JSONObject ?: error("Invalid theme object")
        require(parser.nextClean() == '\u0000')
        return result
    }

    internal fun bundled(id: Long): ThemeConfig? = presets[id]?.let { code -> runCatching {
        val app = requireNotNull(context)
        app.assets.open("theme-presets/$code.json").bufferedReader().use {
            ThemeCodec.parseObject(boundedObject(it.readText()).put("theme_id", id))
        }
    }.getOrNull() }

    internal fun downloaded(id: Long): ThemeConfig? = if (id < 0) bundled(id) else details[id]

    internal fun selectAccount(id: Long?) {
        val app = context ?: return
        if (!initialized) runCatching { bind(app) }
    }

    internal fun setFavorite(theme: ThemeSummary, selected: Boolean) = favorite(theme, selected)

    internal suspend fun apply(value: ThemeConfig): Boolean = applyLocal(value)

    internal fun bind(context: Context) {
        this.context = context.applicationContext
        if (initialized) return
        builtIn = presets.mapNotNull { (id, code) -> bundled(id)?.let { cfg ->
            ThemeSummary(id, code, cfg.themeName ?: code, code, cfg.themeVersion ?: 1, cfg.assets.text("preview"), true)
        } }
        initialized = true
        config = load(SELECTION) ?: ThemeConfig()
        readCatalog()
        favoriteIDs = prefs?.getStringSet(FAVORITES, emptySet()).orEmpty()
            .mapNotNull(String::toLongOrNull).take(MAX_THEMES + presets.size).toSet()
        restoreLocalImages()
        config = targetConfig(activeTarget)
        publish()
    }

    private fun readCatalog() {
        remote = emptyList(); details = emptyMap()
        runCatching {
            val raw = prefs?.getString(CATALOG, null) ?: return@runCatching
            val snapshot = boundedObject(raw, MAX_CACHE_BYTES)
            remote = ThemeCodec.summaries(snapshot.optJSONArray("summaries") ?: JSONArray())
                .filter { it.id > 0 }.take(MAX_THEMES)
            val rows = snapshot.optJSONArray("details") ?: JSONArray()
            details = buildMap {
                for (i in 0 until minOf(rows.length(), MAX_THEMES)) {
                    val row = rows.optJSONObject(i) ?: continue
                    val cfg = runCatching { ThemeCodec.parseObject(boundedObject(row.toString())) }.getOrNull() ?: continue
                    val id = cfg.themeId ?: continue
                    if (id > 0 && remote.any { it.id == id && it.version == cfg.themeVersion }) put(id, cfg)
                }
            }
        }
    }

    private fun publish() {
        val latest = remote.groupBy { it.code.takeIf(String::isNotBlank) ?: "#${it.id}" }
            .values.mapNotNull { versions -> versions.maxWithOrNull(compareBy<ThemeSummary> { it.version }.thenBy { it.id }) }
        gallery = (latest.filter { row -> builtIn.none { it.code == row.code && it.version >= row.version } } +
            builtIn.filter { preset -> latest.none { it.code == preset.code && it.version >= preset.version } })
            .distinctBy { it.id }
        favorites = (gallery + builtIn).distinctBy { it.id }.filter { it.id in favoriteIDs }
    }

    private fun load(key: String): ThemeConfig? = runCatching {
        prefs?.getString(key, null)?.let { ThemeCodec.parseObject(boundedObject(it)) }
    }.getOrNull()

    internal fun draft(): ThemeConfig? = load(themeDraftKey(activeTarget))
    internal fun saveDraft(value: ThemeConfig?): Boolean = try {
        val edit = requireNotNull(prefs).edit()
        val key = themeDraftKey(activeTarget)
        if (value == null) edit.remove(key)
        else edit.putString(key, boundedObject(value.toJson().toString()).toString())
        check(edit.commit()); true
    } catch (_: Exception) { lastError = "本机草稿保存失败，原草稿未更改。"; false }

    /** Expired directory entries never invalidate a theme document already saved locally. */
    internal fun expire() = Unit

    internal fun checked(config: ThemeConfig, summary: ThemeSummary): ThemeConfig {
        require(summary.id > 0 && config.themeId == summary.id) { "主题详情与目录 ID 不一致" }
        require(config.themeVersion == summary.version) { "主题详情版本与目录版本不一致" }
        return ThemeCodec.parseObject(boundedObject(config.toJson().toString()))
    }

    private suspend fun localizeImages(config: ThemeConfig): ThemeConfig {
        val root = config.toJson()
        suspend fun walk(node: Any?, parent: String? = null) {
            when (node) {
                is JSONObject -> {
                    val keys = node.keys().asSequence().toList()
                    for (key in keys) {
                        val child = node.opt(key)
                        val image = key == "imageUrl" || (parent == "assets" && key in setOf("background", "preview", "splash"))
                        if (image && child is String && child.startsWith("https://")) {
                            node.put(key, cacheRemoteThemeImage(requireNotNull(context), child))
                        } else walk(child, key)
                    }
                }
                is JSONArray -> for (index in 0 until node.length()) walk(node.opt(index), parent)
            }
        }
        walk(root)
        return ThemeCodec.parseObject(boundedObject(root.toString()))
    }

    private fun cacheSnapshot(rows: List<ThemeSummary>, configs: Map<Long, ThemeConfig>): Pair<String, Map<Long, ThemeConfig>> {
        val accepted = linkedMapOf<Long, ThemeConfig>()
        val summaryArray = JSONArray()
        rows.take(MAX_THEMES).forEach { summaryArray.put(summaryJson(it)) }
        val docs = JSONArray()
        for ((id, cfg) in configs) {
            if (accepted.size == MAX_THEMES) break
            val summary = rows.firstOrNull { it.id == id } ?: continue
            if (runCatching { checked(cfg, summary) }.isFailure) continue
            val next = JSONObject().put("summaries", summaryArray).put("details", JSONArray().also { array ->
                (accepted.values + cfg).forEach { array.put(it.toJson()) }
            }).toString()
            if (next.toByteArray(Charsets.UTF_8).size > MAX_CACHE_BYTES) continue
            accepted[id] = cfg
            docs.put(cfg.toJson())
        }
        val encoded = JSONObject().put("summaries", summaryArray).put("details", docs).toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_CACHE_BYTES)
        return encoded to accepted
    }

    /** Downloads only public directory/config GET results; commits a bounded offline snapshot atomically. */
    internal suspend fun refresh(api: AmoreApi, force: Boolean = false): Boolean = operation {
        if (refreshed && !force) return@operation true
        val received = api.themeGallery().filter { it.id > 0 }.take(MAX_THEMES)
        val newest = received.groupBy { it.code.takeIf(String::isNotBlank) ?: "#${it.id}" }
            .values.mapNotNull { versions -> versions.maxWithOrNull(compareBy<ThemeSummary> { it.version }.thenBy { it.id }) }
        val rowsById = (remote.associateBy { it.id } + newest.associateBy { it.id }).values.toList()
            .groupBy { it.code.takeIf(String::isNotBlank) ?: "#${it.id}" }
            .values.mapNotNull { versions -> versions.maxWithOrNull(compareBy<ThemeSummary> { it.version }.thenBy { it.id }) }
            .take(MAX_THEMES)
        val nextDetails = details.toMutableMap()
        for (summary in newest) {
            val cfg = try { localizeImages(checked(api.themeConfig(summary.id), summary)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { continue }
            nextDetails[summary.id] = cfg
        }
        val candidates = rowsById.filter { row -> nextDetails[row.id]?.themeVersion == row.version }
        val (encoded, cachedDetails) = cacheSnapshot(candidates, nextDetails)
        val cachedRows = candidates.filter { it.id in cachedDetails }
        check(requireNotNull(prefs).edit().putString(CATALOG, encoded).commit())
        remote = cachedRows
        details = cachedDetails
        refreshed = true
        publish()
        true
    }

    private var activeTarget = ""
    private fun targetKey(id: String) = themeTargetKey(id)
    /** Default theme: 蜜桃云朵 · 粉蓝梦境. Only used when the user has not
     *  chosen anything for this target; any stored document (including the
     *  empty native document written by clearLocal) wins and is never
     *  overwritten by the default. */
    internal fun defaultConfig(): ThemeConfig = bundled(-17L) ?: ThemeConfig()

    /** fix47：已存的 DeepSeek 旧版（纯黑 v1 / 灰黑 #212121 v2）升级为
     *  深色背景 #111111 v3（浅色走渲染投影，不另存文档）；
     *  蜜桃等其他已选主题原样保留可选，不被默认覆盖。 */
    private fun upgraded(cfg: ThemeConfig): ThemeConfig =
        if (cfg.themeCategory == "amore-deepseek" && (cfg.themeVersion ?: 1) < 3)
            bundled(-17L) ?: cfg else cfg

    internal fun targetConfig(id: String): ThemeConfig {
        load(targetKey(id))?.let { return upgraded(it) }
        val global=load(SELECTION)?.let(::upgraded) ?: return defaultConfig()
        if(id.isBlank())return global
        // Existing legacy theme is the adapter base; persona Operit values do not cascade.
        return ThemeCodec.parseObject(global.toJson().also { it.remove("operit") })
    }
    internal fun savedThemeDocuments():List<ThemeConfig> = prefs?.all.orEmpty().mapNotNull { (key,value) ->
        if(value !is String || (key!=SELECTION && key!=DRAFT && !key.startsWith("operit.persona.")))null
        else runCatching { ThemeCodec.parseObject(boundedObject(value)) }.getOrNull()
    }
    internal fun selectTarget(id: String) { if(id!=activeTarget) { activeTarget=id;config=targetConfig(id) } }
    internal fun applyTarget(id: String, value: ThemeConfig): Boolean = try {
        val checked=ThemeCodec.parseObject(boundedObject(value.toJson().toString()))
        check(requireNotNull(prefs).edit().putString(targetKey(id),checked.toJson().toString())
            .remove(themeDraftKey(id)).commit())
        if(id==activeTarget)config=checked
        lastError=null;true
    } catch(_:Exception) { lastError="本机目标主题保存失败，草稿已保留。";false }

    internal fun applyLocal(value: ThemeConfig): Boolean = try {
        val checked = ThemeCodec.parseObject(boundedObject(value.toJson().toString()))
        check(requireNotNull(prefs).edit().putString(targetKey(activeTarget), checked.toJson().toString())
            .putBoolean("explicit", true).commit())
        config = checked; true
    } catch (_: Exception) { lastError = "本机主题保存失败；原来主题保持不变。"; false }

    /** Reset returns to the default theme (蜜桃云朵 · 粉蓝梦境), per target. */
    internal fun resetLocal(id: String = activeTarget): Boolean = try {
        val pink = defaultConfig()
        check(requireNotNull(prefs).edit()
            .putString(targetKey(id), if (pink.isDefault) "{}" else pink.toJson().toString())
            .remove(themeDraftKey(id)).putBoolean("explicit", true).commit())
        if (id == activeTarget) config = pink
        lastError = null; true
    } catch (_: Exception) { lastError = "本机主题重置失败；原来主题保持不变。"; false }

    /** The user explicitly switched to a native appearance mode: persist the
     *  empty document so the pink default never re-applies over their choice.
     *  Empty persona documents also block the legacy global-palette fallback. */
    internal fun clearLocal(id: String = activeTarget): Boolean = try {
        check(requireNotNull(prefs).edit().putString(targetKey(id), "{}")
            .remove(themeDraftKey(id)).putBoolean("explicit", true).commit())
        if (id == activeTarget) config = ThemeConfig()
        lastError = null; true
    } catch (_: Exception) { lastError = "本机主题重置失败；原来主题保持不变。"; false }

    internal fun favorite(theme: ThemeSummary, selected: Boolean): Boolean = try {
        require(gallery.any { it.id == theme.id } || builtIn.any { it.id == theme.id })
        val next = if (selected) favoriteIDs + theme.id else favoriteIDs - theme.id
        check(requireNotNull(prefs).edit().putStringSet(FAVORITES, next.map(Long::toString).toSet()).commit())
        favoriteIDs = next; publish(); true
    } catch (_: Exception) { lastError = "本机收藏保存失败；请重试。"; false }

    internal suspend fun apply(id: Long): Boolean = operation {
        val value = downloaded(id) ?: error("主题详情尚未下载到本机；请联网刷新目录。")
        check(applyLocal(value))
        true
    }

    internal fun cacheLocalImage(source: File): String {
        require(source.isFile && source.length() in 1..16_777_216L)
        val app = requireNotNull(context)
        val dir = File(app.filesDir, "theme-assets").apply { check(mkdirs() || isDirectory) }.canonicalFile
        val name = UUID.randomUUID().toString().lowercase() + ".jpg"
        val target = File(dir, name).canonicalFile
        check(target.parentFile == dir)
        val temp = File.createTempFile("theme-", ".tmp", dir)
        try {
            source.inputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            check(temp.renameTo(target))
        } finally { temp.delete() }
        return "amoretheme://local/$name"
    }

    internal fun localImage(reference: String): File? {
        if (!themeLocalImageReference(reference)) return null
        val app = context ?: return null
        val dir = File(app.filesDir, "theme-assets").canonicalFile
        val file = File(dir, reference.removePrefix("local-theme://").substringAfterLast('/')).canonicalFile
        return file.takeIf { it.parentFile == dir && it.isFile && it.length() in 1..16_777_216L }
    }

    /** Restore a persisted local theme while dropping only image refs to missing app-private files. */
    internal fun restoreLocalImages() {
        val stored = load(SELECTION) ?: return
        val clean = stored.toJson()
        pruneMissingImages(clean)
        if (clean.toString() != stored.toJson().toString()) {
            runCatching { prefs?.edit()?.putString(SELECTION, clean.toString())?.commit() }
        }
        config = runCatching { ThemeCodec.parseObject(boundedObject(clean.toString())) }.getOrDefault(ThemeConfig())
    }

    private fun pruneMissingImages(value: Any?) {
        when (value) {
            is JSONObject -> {
                val keys = value.keys().asSequence().toList()
                for (key in keys) {
                    val child = value.opt(key)
                    if (key == "imageUrl" && child is String && child.startsWith("amoretheme://") && localImage(child) == null)
                        value.remove(key)
                    else pruneMissingImages(child)
                }
            }
            is JSONArray -> for (i in 0 until value.length()) pruneMissingImages(value.opt(i))
        }
    }

    internal fun report(message: String) { lastError = message }

    private suspend fun <T> operation(block: suspend () -> T): T = operations.withLock {
        busy = true; lastError = null
        try { block() }
        catch (cancel: CancellationException) { throw cancel }
        catch (e: Exception) {
            lastError = (e as? AppFailure)?.message ?: e.message?.takeIf { it.length <= 160 }
                ?: "主题本机操作未完成，请检查下载或设备存储。"
            @Suppress("UNCHECKED_CAST")
            false as T
        } finally { busy = false }
    }

    private fun summaryJson(item: ThemeSummary) = JSONObject().put("id", item.id).put("name", item.name)
        .put("code", item.code).put("category", item.category).put("version", item.version)
        .put("official", item.official).put("previewUrl", item.previewUrl)
        .put("startAt", item.startsAt?.toString()).put("endAt", item.endsAt?.toString())

    /** Robolectric process-restart seam; production startup always uses bind(). */
    internal fun resetForTests(context: Context, clearPreferences: Boolean = false) {
        if (clearPreferences) context.applicationContext.getSharedPreferences("standalone.theme", Context.MODE_PRIVATE).edit().clear().commit()
        this.context = null; initialized = false; activeTarget = ""; refreshed = false; remote = emptyList(); details = emptyMap()
        favoriteIDs = emptySet(); builtIn = emptyList(); config = ThemeConfig(); gallery = emptyList(); favorites = emptyList()
        busy = false; lastError = null; bind(context)
    }
}
