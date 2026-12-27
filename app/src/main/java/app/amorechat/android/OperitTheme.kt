/* Adapted from Operit ThemePreferenceSnapshot / ThemeEditorSession / color resolver,
 * a3613c86176c555dce34e0274c997e3ffdc4ad3e, LGPL-3.0-only.
 * AmoreChat 2026-12-12: typed maps inside existing JSON, preserving legacy assets. */
package app.amorechat.android

import org.json.JSONObject

internal enum class OperitInputLayout { ORIGINAL, CLASSIC, AGENT }

/** Only an explicitly saved Studio mode overrides the native appearance preference. */
internal fun ThemeConfig.appearanceMode(fallback: String): String = when (operit.explicitBoolean("use_system_theme")) {
    true -> "system"
    false -> operit.s("theme_mode").takeIf { it in setOf("light", "dark") } ?: fallback
    null -> operit.explicitString("theme_mode")?.takeIf { it in setOf("light", "dark") } ?: fallback
}

internal fun appearanceIsDark(mode: String, systemDark: Boolean): Boolean = when (mode) {
    "light" -> false
    "dark" -> true
    else -> systemDark
}

/** Keep the legacy global keys; persona drafts must never leak into another target. */
internal fun themeTargetKey(id: String): String = if (id.isBlank()) "theme" else "operit.persona." +
    java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
internal fun themeDraftKey(id: String): String = if (id.isBlank()) "draft" else themeTargetKey(id) + ".draft"

class OperitValues(private val root: JSONObject?) {
    val enabled get() = root != null && root.length() > 0
    // Typed sub-documents are read dozens of times per recomposition.
    private val strings by lazy { root?.optJSONObject("strings") }
    private val booleans by lazy { root?.optJSONObject("booleans") }
    private val floats by lazy { root?.optJSONObject("floats") }
    private val ints by lazy { root?.optJSONObject("ints") }
    fun s(k: String, fallback: String = "") = strings?.opt(k) as? String ?: operitDefaults[k] as? String ?: fallback
    fun b(k: String, fallback: Boolean = false) = booleans?.opt(k) as? Boolean ?: operitDefaults[k] as? Boolean ?: fallback
    fun f(k: String, fallback: Float = 0f): Float = ((floats?.opt(k) as? Number)?.toFloat()
        ?: (operitDefaults[k] as? Number)?.toFloat() ?: fallback).takeIf { it.isFinite() } ?: fallback
    fun i(k: String): Int? = (ints?.opt(k) as? Number)?.toLong()?.toInt()
    fun explicitString(k: String): String? = strings?.opt(k) as? String
    fun explicitBoolean(k: String): Boolean? = booleans?.opt(k) as? Boolean
    internal val inputLayout: OperitInputLayout get() = when (explicitString("input_style")) {
        "classic" -> OperitInputLayout.CLASSIC
        "agent" -> OperitInputLayout.AGENT
        else -> OperitInputLayout.ORIGINAL
    }
    val inputOuterInset: Float get() = if (explicitBoolean("chat_input_floating") == false) 0f else 16f
    fun color(k: String): String? = i(k)?.let { n -> "#%06X%02X".format(n and 0xFFFFFF,n ushr 24) }
}
internal fun ThemeConfig.operitSet(key: String, value: Any?): ThemeConfig {
    val type=when(value ?: operitDefaults[key]) { is Boolean -> "booleans"; is Float, is Double -> "floats"; is Number -> "ints"; else -> "strings" }
    var result=editing(listOf("operit",type),key,value)
    if(value==true) {
        val other=when {
            key.endsWith("_liquid_glass") -> key.removeSuffix("liquid_glass")+"water_glass"
            key.endsWith("_water_glass") -> key.removeSuffix("water_glass")+"liquid_glass"
            else -> null
        }
        if(other!=null)result=result.editing(listOf("operit","booleans"),other,false)
        for(side in listOf("user","ai")) {
            val prefix="bubble_${side}_"
            if(key==prefix+"bubble_liquid_glass"||key==prefix+"bubble_water_glass")
                result=result.editing(listOf("operit","booleans"),prefix+"use_image",false)
            if(key==prefix+"use_image")for(mode in listOf("liquid","water"))
                result=result.editing(listOf("operit","booleans"),prefix+"bubble_${mode}_glass",false)
        }
    }
    return result
}
internal val operitNullableKeys=setOf("background_image_uri","custom_user_avatar_uri","custom_ai_avatar_uri",
    "custom_chat_title","custom_font_path","bubble_user_custom_font_path","bubble_ai_custom_font_path",
    "bubble_user_image_uri","bubble_ai_image_uri","custom_primary_color","custom_secondary_color",
    "custom_navigation_drawer_background_color","custom_navigation_drawer_accent_color","custom_app_bar_color",
    "custom_status_bar_color","chat_header_history_icon_color","chat_header_pip_icon_color","cursor_user_bubble_color",
    "bubble_user_bubble_color","bubble_ai_bubble_color","bubble_user_text_color","bubble_ai_text_color")
internal fun ThemeConfig.operitReset(): ThemeConfig {
    val copy=toJson()
    // The adapter starts from a legacy/cloud document; resetting only Operit maps
    // would leave its palette, backgrounds and decorations painted underneath.
    listOf("background", "user_bubble", "assistant_bubble", "input_bar", "buttons", "icons",
        "navigation", "cards", "typography", "glass_effect", "animations", "assets",
        "theme_id", "theme_name", "theme_version", "theme_category", "theme_status",
        "theme_start_time", "theme_end_time").forEach(copy::remove)
    val next=copy.optJSONObject("operit") ?: JSONObject().also { copy.put("operit",it) }
    val retained=setOf("custom_ai_avatar_uri","custom_chat_title")
    for(type in listOf("strings","booleans","ints","floats")) {
        val values=next.optJSONObject(type) ?: continue
        (operitDefaults.keys+operitNullableKeys).filterNot { it in retained }.forEach(values::remove)
    }
    val booleans=next.optJSONObject("booleans") ?: JSONObject().also { next.put("booleans",it) }
    booleans.put("use_system_theme",true)
    return ThemeCodec.parseObject(copy)
}
internal class OperitThemeDraft(initial: ThemeConfig) {
    var baseline=initial;private set
    var draft=initial
    val dirty get() = baseline.toJson().toString()!=draft.toJson().toString()
    fun discard() { draft=baseline }
    fun reset() { draft=draft.operitReset() }
    fun saved() { baseline=draft }
}

/** Render projection only; never write mapped fields back over legacy user fields. */
internal fun operitProjection(document: JSONObject): JSONObject {
    val o=OperitValues(document.optJSONObject("operit")); if(!o.enabled)return document
    val out=JSONObject(document.toString())
    fun set(path: String, key: String, value: Any?) {
        if(value==null)return
        var target=out
        path.split('.').forEach { part -> target=target.optJSONObject(part) ?: JSONObject().also { target.put(part,it) } }
        target.put(key,value)
    }
    if(o.b("use_custom_colors")) {
        set("buttons","primaryBg",o.color("custom_primary_color"))
        set("buttons","secondaryBg",o.color("custom_secondary_color"))
    }
    if(o.b("use_background_image")) {
        set("background","type",o.s("background_media_type"));set("background","imageUrl",o.s("background_image_uri"))
        set("background","alpha",o.f("background_image_opacity").coerceIn(.1f,1f))
        set("background","blur",if(o.b("use_background_blur")&&o.s("background_media_type")=="image")o.f("background_blur_radius").coerceIn(1f,30f) else 0)
    }
    val bubble=o.s("chat_style")=="bubble"
    for(side in listOf("user","ai")) {
        val path=if(side=="user")"user_bubble" else "assistant_bubble"
        if(bubble) {
            set(path,"bg",o.color("bubble_${side}_bubble_color"));set(path,"fg",o.color("bubble_${side}_text_color"))
            set(path,"maxWidthRatio",if(o.b("bubble_wide_layout_enabled"))1f else .85f)
            set(path,"radius",if(o.b(if(side=="user")"bubble_rounded_corners_enabled" else "bubble_ai_rounded_corners_enabled"))20 else 0)
            set(path,"paddingX",o.f(if(side=="user")"bubble_content_padding_left" else "bubble_ai_content_padding_left"))
            set(path,"paddingRight",o.f(if(side=="user")"bubble_content_padding_right" else "bubble_ai_content_padding_right"))
            set(path,"operitSide",side)
        } else if(side=="user") {
            set(path,"operitSide","cursor")
            if(!o.b("cursor_user_bubble_follow_theme"))set(path,"bg",o.color("cursor_user_bubble_color"))
        }
        if(o.b("bubble_${side}_use_custom_font")) set(path,"fontFamily",o.s("bubble_${side}_system_font_name"))
    }
    set("input_bar","operitSide","input")
    // A color/font/background DIY must not opt the user into a different composer geometry.
    o.explicitBoolean("chat_input_floating")?.let { floating ->
        set("input_bar","radius",if(floating)28 else 0)
        set("input_bar","shadow",if(floating)5 else 0)
        set("input_bar","bottomInset",if(floating)12 else 0)
    }
    o.explicitBoolean("chat_input_transparent")?.let { transparent ->
        set("input_bar","borderWidth",if(transparent)0 else 0.65)
        set("input_bar","alpha",if(transparent)0f else 1f)
    }
    if(o.b("use_custom_app_bar_color")&&!o.b("toolbar_transparent"))set("navigation","bg",o.color("custom_app_bar_color"))
    if(o.b("toolbar_transparent"))set("navigation","bg","#00000000")
    if(o.b("use_custom_navigation_drawer_background_color")) {
        set("background.perPage.sidebar","type","solid")
        set("background.perPage.sidebar","color",o.color("custom_navigation_drawer_background_color"))
    }
    if(o.b("use_custom_navigation_drawer_accent_color"))set("navigation.drawer","fg",o.color("custom_navigation_drawer_accent_color"))
    if(o.b("force_app_bar_content_color_enabled"))set("navigation","fg",if(o.s("app_bar_content_color_mode")=="light")"#FFFFFF" else "#000000")
    set("icons","historyTint",o.color("chat_header_history_icon_color"))
    if(o.b("use_custom_font"))set("typography","fontFamily",o.s("system_font_name"))
    return out
}
