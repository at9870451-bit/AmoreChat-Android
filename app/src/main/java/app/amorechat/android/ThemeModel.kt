package app.amorechat.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

/**
 * Theme protocol v1 parser. Every field is optional: a missing or malformed
 * value keeps the app's built-in default, unknown keys are ignored, and a
 * failed parse leaves the previous theme untouched.
 */
data class ThemeInputControl(
    val icon: String? = null, val bg: String? = null, val size: Float? = null,
    val radius: Float? = null, val alpha: Float? = null, val borderColor: String? = null,
    val borderWidth: Float? = null,
)

data class ThemeChipLabel(
    val bg: String? = null, val onBg: String? = null, val fg: String? = null, val onFg: String? = null,
    val icon: String? = null, val radius: Float? = null, val gap: Float? = null, val alpha: Float? = null,
)

data class ThemeInputBar(
    val bg: String? = null, val fg: String? = null, val placeholder: String? = null,
    val borderColor: String? = null, val radius: Float? = null, val alpha: Float? = null,
    val blur: Float? = null, val shadow: Float? = null,
    val imageUrl: String? = null, val borderWidth: Float? = null, val height: Float? = null,
    val paddingX: Float? = null, val paddingY: Float? = null, val fontSize: Float? = null,
    val caret: String? = null, val lineHeight: Float? = null,
    val buttons: Map<String, ThemeInputControl> = emptyMap(),
    val labels: Map<String, ThemeChipLabel> = emptyMap(),
)

data class ThemeBubble(
    val bg: String? = null, val fg: String? = null, val radius: Float? = null,
    val alpha: Float? = null, val borderColor: String? = null, val borderWidth: Float? = null,
    val maxWidthRatio: Float? = null,
)

data class ThemeAnimations(
    val snow: Boolean = false, val snowDensity: Float = 30f, val snowSpeed: Float = 1f,
    val fireworks: Boolean = false, val fireworkDensity: Float = 12f,
)

data class ThemeConfig(
    val schemaVersion: Int = 1,
    val themeId: Long? = null,
    val themeName: String? = null,
    val themeVersion: Int? = null,
    val themeCategory: String? = null,
    val background: String? = null,
    val userBubble: ThemeBubble = ThemeBubble(),
    val assistantBubble: ThemeBubble = ThemeBubble(),
    val inputBar: ThemeInputBar = ThemeInputBar(),
    val accent: String? = null,
    val cardBg: String? = null,
    val cardFg: String? = null,
    val divider: String? = null,
    val animations: ThemeAnimations = ThemeAnimations(),
) {
    val isDefault: Boolean get() = themeId == null && themeName == null
}

data class ThemeSummary(
    val id: Long, val code: String, val name: String, val category: String,
    val version: Int, val previewUrl: String?, val official: Boolean,
)

/** #RRGGBB / #RRGGBBAA → Color; anything else returns null so callers keep defaults. */
fun parseThemeColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val s = hex.trim().removePrefix("#")
    if (s.length != 6 && s.length != 8) return null
    val value = s.toLongOrNull(16) ?: return null
    return if (s.length == 8) {
        Color(
            red = ((value shr 24) and 0xFF) / 255f,
            green = ((value shr 16) and 0xFF) / 255f,
            blue = ((value shr 8) and 0xFF) / 255f,
            alpha = (value and 0xFF) / 255f,
        )
    } else {
        Color(
            red = ((value shr 16) and 0xFF) / 255f,
            green = ((value shr 8) and 0xFF) / 255f,
            blue = (value and 0xFF) / 255f,
            alpha = 1f,
        )
    }
}

object ThemeCodec {
    fun parseObject(root: JSONObject): ThemeConfig {
        val bg = root.optJSONObject("background")
        val bubbles = root.optJSONObject("user_bubble")?.let(::bubble) ?: ThemeBubble()
        val assistant = root.optJSONObject("assistant_bubble")?.let(::bubble) ?: ThemeBubble()
        val input = root.optJSONObject("input_bar")?.let(::inputBar) ?: ThemeInputBar()
        val cards = root.optJSONObject("cards")
        val nav = root.optJSONObject("navigation")
        return ThemeConfig(
            schemaVersion = root.optInt("schema_version", 1),
            themeId = root.optLongOrNull("theme_id"),
            themeName = root.optString("theme_name").takeIf { it.isNotBlank() && it != "null" },
            themeVersion = root.optIntOrNull("theme_version"),
            themeCategory = root.optString("theme_category").takeIf { it.isNotBlank() && it != "null" },
            background = bg?.optString("color")?.takeIf { it.isNotBlank() },
            userBubble = bubbles,
            assistantBubble = assistant,
            inputBar = input,
            accent = root.optJSONObject("buttons")?.optString("primaryBg")?.takeIf { it.isNotBlank() },
            cardBg = cards?.optString("bg")?.takeIf { it.isNotBlank() },
            cardFg = cards?.optString("fg")?.takeIf { it.isNotBlank() },
            divider = nav?.optString("divider")?.takeIf { it.isNotBlank() },
            animations = root.optJSONObject("animations")?.let { a ->
                ThemeAnimations(
                    snow = a.optJSONObject("snow")?.optBoolean("enabled", false) == true,
                    snowDensity = a.optJSONObject("snow")?.optDouble("density", 30.0)?.toFloat() ?: 30f,
                    snowSpeed = a.optJSONObject("snow")?.optDouble("speed", 1.0)?.toFloat() ?: 1f,
                    fireworks = a.optJSONObject("fireworks")?.optBoolean("enabled", false) == true,
                    fireworkDensity = a.optJSONObject("fireworks")?.optDouble("density", 12.0)?.toFloat() ?: 12f,
                )
            } ?: ThemeAnimations(),
        )
    }

    private fun bubble(o: JSONObject) = ThemeBubble(
        bg = o.optString("bg").takeIf { it.isNotBlank() && it != "null" },
        fg = o.optString("fg").takeIf { it.isNotBlank() && it != "null" },
        radius = o.optFloatOrNull("radius"),
        alpha = o.optFloatOrNull("alpha"),
        borderColor = o.optString("borderColor").takeIf { it.isNotBlank() && it != "null" },
        borderWidth = o.optFloatOrNull("borderWidth"),
        maxWidthRatio = o.optFloatOrNull("maxWidthRatio"),
    )

    private fun inputBar(o: JSONObject) = ThemeInputBar(
        bg = o.str("bg"), fg = o.str("fg"), placeholder = o.str("placeholder"),
        borderColor = o.str("borderColor"), radius = o.optFloatOrNull("radius"),
        alpha = o.optFloatOrNull("alpha"), blur = o.optFloatOrNull("blur"),
        shadow = o.optFloatOrNull("shadow"), imageUrl = o.str("imageUrl"),
        borderWidth = o.optFloatOrNull("borderWidth"), height = o.optFloatOrNull("height"),
        paddingX = o.optFloatOrNull("paddingX"), paddingY = o.optFloatOrNull("paddingY"),
        fontSize = o.optFloatOrNull("fontSize"), caret = o.str("caret"),
        lineHeight = o.optFloatOrNull("lineHeight"),
        buttons = controls(o.optJSONObject("buttons")),
        labels = labels(o.optJSONObject("labels")),
    )

    private fun controls(o: JSONObject?): Map<String, ThemeInputControl> {
        if (o == null) return emptyMap()
        val out = mutableMapOf<String, ThemeInputControl>()
        for (key in o.keys()) {
            val c = o.optJSONObject(key) ?: continue
            out[key] = ThemeInputControl(
                icon = c.str("icon"), bg = c.str("bg"), size = c.optFloatOrNull("size"),
                radius = c.optFloatOrNull("radius"), alpha = c.optFloatOrNull("alpha"),
                borderColor = c.str("borderColor"), borderWidth = c.optFloatOrNull("borderWidth"),
            )
        }
        return out
    }

    private fun labels(o: JSONObject?): Map<String, ThemeChipLabel> {
        if (o == null) return emptyMap()
        val out = mutableMapOf<String, ThemeChipLabel>()
        for (key in o.keys()) {
            val c = o.optJSONObject(key) ?: continue
            out[key] = ThemeChipLabel(
                bg = c.str("bg"), onBg = c.str("onBg"), fg = c.str("fg"), onFg = c.str("onFg"),
                icon = c.str("icon"), radius = c.optFloatOrNull("radius"), gap = c.optFloatOrNull("gap"),
                alpha = c.optFloatOrNull("alpha"),
            )
        }
        return out
    }

    fun summaries(array: JSONArray): List<ThemeSummary> = buildList {
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.optLongOrNull("id") ?: continue
            add(ThemeSummary(
                id = id, code = o.optString("code"), name = o.optString("name"),
                category = o.optString("category"), version = o.optInt("version", 1),
                previewUrl = o.optString("previewUrl").takeIf { it.isNotBlank() && it != "null" },
                official = o.optBoolean("official", true),
            ))
        }
    }

    private fun JSONObject.str(key: String): String? =
        optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.optFloatOrNull(key: String): Float? =
        if (has(key) && !isNull(key)) optDouble(key).toFloat() else null
}