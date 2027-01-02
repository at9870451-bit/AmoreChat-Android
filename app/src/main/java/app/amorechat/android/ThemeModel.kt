package app.amorechat.android

import androidx.compose.ui.graphics.Color
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

internal val themeButtons = listOf("attach", "send", "voice", "call", "thinking", "search", "image", "file")
internal val themeInputStates = listOf("call", "recording", "sending", "expanded", "typing", "focus", "keyboard", "default")
internal val themePages = listOf("chat", "sidebar", "settings")

/** Documents keep unknown fields through a local draft or cloud round-trip. */
data class ThemeConfig internal constructor(private val document: String = "{}") {
    private val root by lazy { operitProjection(JSONObject(document)) }
    val operit by lazy { OperitValues(JSONObject(document).optJSONObject("operit")) }
    val schemaVersion get() = root.integer("schema_version")?.coerceIn(1, 1000) ?: 1
    val themeId get() = root.integer("theme_id")?.takeIf { it > 0 || it in -17L..-1L }
    val themeName get() = root.string("theme_name")
    val themeVersion get() = root.integer("theme_version")?.toInt()
    val themeCategory get() = root.string("theme_category")
    val startsAt get() = root.instant("theme_start_time")
    val endsAt get() = root.instant("theme_end_time")
    val canvas by lazy { ThemeStyle(root.optJSONObject("background")) }
    val background get() = canvas.hex("color")
    val userBubble by lazy { ThemeStyle(root.optJSONObject("user_bubble")) }
    val assistantBubble by lazy { ThemeStyle(root.optJSONObject("assistant_bubble")) }
    val inputBar by lazy { ThemeStyle(root.optJSONObject("input_bar")) }
    val buttons by lazy { ThemeStyle(root.optJSONObject("buttons")) }
    val icons by lazy { ThemeStyle(root.optJSONObject("icons")) }
    val navigation by lazy { ThemeStyle(root.optJSONObject("navigation")) }
    val cards by lazy { ThemeStyle(root.optJSONObject("cards")) }
    val typography by lazy { ThemeStyle(root.optJSONObject("typography")) }
    val glass by lazy { ThemeStyle(root.optJSONObject("glass_effect")) }
    val animations by lazy { ThemeAnimations(ThemeStyle(root.optJSONObject("animations"))) }
    val assets by lazy { ThemeStyle(root.optJSONObject("assets")) }
    val accent get() = buttons.hex("primaryBg")
    val cardBg get() = cards.bg
    val cardFg get() = cards.fg
    val divider get() = navigation.hex("divider") ?: cards.hex("borderColor")
    val isDefault get() = root.length() == 0

    fun available(now: Instant = Instant.now()): Boolean =
        (startsAt?.let { now >= it } ?: true) && (endsAt?.let { now < it } ?: true)

    // page()/input() merge JSON documents field by field; they were rebuilt on
    // every recomposition (chat page style on each stream tick / keystroke).
    private val pageCache = HashMap<String, ThemeStyle>()
    private val inputCache = HashMap<String, ThemeStyle>()

    fun page(name: String): ThemeStyle = pageCache.getOrPut(name) {
        val override = canvas.child("perPage").child(name)
        if (override.present) override.over(canvas) else canvas
    }

    fun input(vararg active: String): ThemeStyle = inputCache.getOrPut(active.joinToString(",")) {
        val states = inputBar.child("states")
        themeInputStates.asReversed().filter { it == "default" || it in active }
            .fold(inputBar) { base, state -> states.child(state).over(base) }
            .over(navigation.child("bottom"))
    }

    fun toJson(): JSONObject = JSONObject(document)

    internal fun editing(path: List<String>, key: String, value: Any?): ThemeConfig {
        val copy = toJson()
        var target = copy
        path.forEach { name ->
            target = target.optJSONObject(name) ?: JSONObject().also { target.put(name, it) }
        }
        if (value == null) target.remove(key) else target.put(key, value)
        return ThemeCodec.parseObject(copy)
    }

    internal fun custom(name: String?): ThemeConfig {
        val copy = toJson()
        for (key in listOf("theme_id", "theme_status", "theme_start_time", "theme_end_time")) copy.remove(key)
        if (name != null) copy.put("theme_name", name.trim().take(80))
        copy.put("schema_version", schemaVersion).put("theme_category", "diy")
        return ThemeCodec.parseObject(copy)
    }
}

class ThemeStyle internal constructor(private val data: JSONObject? = null) {
    val present get() = data != null && data.length() > 0
    val bg get() = hex("bg")
    val fg get() = hex("fg")
    val radius get() = number("radius", 0f..64f)
    val alpha get() = number("alpha", 0f..1f)
    val imageUrl get() = text("imageUrl")?.takeIf(::themeImageReference)
    val decoration get() = text("decoration")?.takeIf { it == "christmas" || it == "spring" }

    private val childCache = HashMap<String, ThemeStyle>()
    fun child(key: String): ThemeStyle = childCache.getOrPut(key) { ThemeStyle(data?.optJSONObject(key)) }
    fun text(key: String): String? = data?.string(key)?.take(2048)
    fun hex(key: String): String? = text(key)?.takeIf { parseThemeColor(it) != null }
    fun color(key: String, fallback: Color) = parseThemeColor(hex(key)) ?: fallback
    fun enabled(key: String = "enabled"): Boolean? = data?.opt(key) as? Boolean
    fun number(key: String, range: ClosedFloatingPointRange<Float>): Float? =
        (data?.opt(key) as? Number)?.toFloat()?.takeIf { it.isFinite() && it in range }

    fun colors(): List<Color> {
        val colors = data?.optJSONArray("colors") ?: return emptyList()
        if (colors.length() !in 2..8) return emptyList()
        return (0 until colors.length()).map { parseThemeColor(colors.opt(it) as? String) ?: return emptyList() }
    }

    private var overCache: Pair<ThemeStyle, ThemeStyle>? = null

    /** The override is applied field by field; unsupported fields are harmless.
     *  Merging copies the JSON document, so memoise per base instance:
     *  buttons/tiles call this on every recomposition. */
    internal fun over(base: ThemeStyle): ThemeStyle {
        if (!present) return base
        overCache?.let { if (it.first === base) return it.second }
        val result = JSONObject()
        for (source in listOfNotNull(base.data, data)) {
            source.keys().forEach { key -> if (!source.isNull(key)) result.put(key, source.get(key)) }
        }
        return ThemeStyle(result).also { overCache = base to it }
    }
}

data class ThemeSummary(
    val id: Long, val code: String, val name: String, val category: String,
    val version: Int, val previewUrl: String?, val official: Boolean,
    val startsAt: Instant? = null, val endsAt: Instant? = null,
) {
    val festival get() = category in listOf("christmas", "spring", "valentine", "summer", "festival")
    fun scheduled(now: Instant = Instant.now()) = official && festival && startsAt != null && endsAt != null && now >= startsAt && now < endsAt
}

class ThemeAnimations internal constructor(private val data: ThemeStyle) {
    private val snowStyle = data.child("snow")
    private val sparks = data.child("fireworks")
    val snow get() = snowStyle.enabled() == true
    val snowDensity get() = snowStyle.number("density", 1f..48f) ?: 30f
    val snowSpeed get() = snowStyle.number("speed", 0.25f..3f) ?: 1f
    val fireworks get() = sparks.enabled() == true
    val fireworkDensity get() = sparks.number("density", 1f..48f) ?: 12f
    val fireworkSpeed get() = sparks.number("speed", 0.25f..3f) ?: 1f
    val splash = data.child("splash")
}

private val themeHex = Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")
private val localThemeImage = Regex("/(api/v1/public/theme-image|theme-presets)/[a-zA-Z0-9_-]{1,80}\\.(png|jpe?g|webp)")
private val deviceThemeImage = Regex("amoretheme://local/[a-f0-9-]{36}\\.jpg")
private val privateLocalThemeImage = Regex("local-theme://[0-9a-f]{64}\\.jpg")
internal fun themeLocalImageReference(value: String): Boolean =
    deviceThemeImage.matches(value) || privateLocalThemeImage.matches(value)

// Colour strings are re-parsed (regex + hex) by every row/card on every
// recomposition; the distinct set in a theme is tiny, so memoise it.
private val themeColorCache = java.util.concurrent.ConcurrentHashMap<String, Color>()

fun parseThemeColor(hex: String?): Color? {
    if (hex == null) return null
    themeColorCache[hex]?.let { return it }
    if (!themeHex.matches(hex)) return null
    val n = hex.substring(1).toLong(16)
    val argb = if (hex.length == 9) ((n and 255) shl 24) or (n shr 8) else n or 0xFF000000
    return Color(argb).also {
        if (themeColorCache.size > 256) themeColorCache.clear()
        themeColorCache[hex] = it
    }
}

internal fun themeImageReference(value: String): Boolean {
    if (value.length > 2048 || '\\' in value) return false
    if (localThemeImage.matches(value) || themeLocalImageReference(value) || OperitAssets.reference(value)) return true
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
    return uri.scheme.equals("https", true) && uri.host != null && uri.rawUserInfo == null && uri.fragment == null
}

object ThemeCodec {
    fun parseObject(root: JSONObject): ThemeConfig {
        val value = root.toString()
        require(value.toByteArray(Charsets.UTF_8).size <= 512 * 1024)
        return ThemeConfig(value)
    }

    fun summaries(array: JSONArray): List<ThemeSummary> = buildList {
        for (i in 0 until minOf(array.length(), 500)) {
            val row = array.optJSONObject(i) ?: continue
            val id = row.integer("id")?.takeIf { it > 0 } ?: continue
            val title = row.string("name") ?: continue
            add(ThemeSummary(id, row.string("code").orEmpty(), title, row.string("category").orEmpty(),
                row.integer("version")?.toInt() ?: 1, row.string("previewUrl")?.takeIf(::themeImageReference),
                row.opt("official") == true, row.instant("startAt"), row.instant("endAt")))
        }
    }
}

private fun JSONObject.string(key: String): String? = (opt(key) as? String)?.takeIf { it.isNotBlank() && it != "null" }
private fun JSONObject.integer(key: String): Long? = when (val value = opt(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}
private fun JSONObject.instant(key: String): Instant? = string(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }
