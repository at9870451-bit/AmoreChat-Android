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

/**
 * DeepSeek 浅色渲染投影：已存主题文档仍是深色一套（背景 #111111），
 * 外观切到浅色（或跟随系统且系统浅色）时在渲染期把气泡/输入栏/导航/
 * 卡片/字色换成白底浅蓝一套，不改写已存文档，切回深色即原样。
 * 只处理 amore-deepseek，其余主题原样返回。未知字段保留。
 */
internal fun deepSeekLightConfig(config: ThemeConfig): ThemeConfig {
    if (config.themeCategory != "amore-deepseek") return config
    val root = config.toJson()
    root.put("theme_name", "DeepSeek · 浅色")
    fun obj(parent: JSONObject, key: String): JSONObject =
        parent.optJSONObject(key) ?: JSONObject().also { parent.put(key, it) }
    fun set(parent: JSONObject, key: String, vararg pairs: Pair<String, String>) {
        val target = obj(parent, key)
        pairs.forEach { (k, v) -> target.put(k, v) }
    }
    val background = obj(root, "background")
    background.put("colors", org.json.JSONArray(listOf("#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFFFFF")))
    background.put("color", "#FFFFFF")
    set(obj(background, "perPage"), "settings", "color" to "#FFFFFF")
    obj(obj(background, "perPage"), "settings")
        .put("colors", org.json.JSONArray(listOf("#FFFFFF", "#FFFFFF", "#FFFFFF", "#FFFFFF")))
    // 用户气泡浅蓝、助手气泡白底（DeepSeek 浅色截图）。
    set(root, "user_bubble", "bg" to "#E3EBFF", "fg" to "#171717",
        "borderColor" to "#D6E2FF", "shadowColor" to "#4D6BFE1F")
    set(root, "assistant_bubble", "bg" to "#FFFFFF", "fg" to "#171717",
        "borderColor" to "#EDEDED", "shadowColor" to "#0000000F")
    val input = obj(root, "input_bar")
    set(root, "input_bar", "bg" to "#F5F5F5", "fg" to "#171717",
        "placeholder" to "#8A8A8A", "borderColor" to "#E5E5E5",
        "sendBg" to "#4D6BFE", "sendFg" to "#FFFFFF",
        "voiceBg" to "#EDEDED", "voiceFg" to "#171717",
        "caret" to "#4D6BFE", "shadowColor" to "#00000014")
    val buttons = obj(input, "buttons")
    for (name in listOf("attach", "voice", "call", "thinking", "search", "image", "file")) {
        val button = obj(buttons, name)
        set(buttons, name, "bg" to "#FFFFFF", "icon" to "#4D6BFE", "borderColor" to "#E5E5E5")
        set(button, "pressed", "bg" to "#E3EBFF", "icon" to "#4D6BFE")
        set(button, "disabled", "bg" to "#F0F0F0", "icon" to "#BFBFBF")
    }
    val send = obj(buttons, "send")
    set(buttons, "send", "bg" to "#4D6BFE", "icon" to "#FFFFFF", "borderColor" to "#4D6BFE")
    set(send, "pressed", "bg" to "#3D5BE0", "icon" to "#FFFFFF")
    set(send, "disabled", "bg" to "#B9C8FF", "icon" to "#FFFFFF")
    // 深度思考/智能搜索：蓝色胶囊（浅蓝底 + 蓝字蓝图标，选中略深）。
    val labels = obj(input, "labels")
    for (name in listOf("thinking", "search")) {
        set(labels, name, "bg" to "#F5F5F5", "onBg" to "#E3EBFF",
            "fg" to "#737373", "onFg" to "#4D6BFE",
            "icon" to "#737373", "onIcon" to "#4D6BFE", "borderColor" to "#B9C8FF")
    }
    val states = obj(input, "states")
    set(states, "default", "borderColor" to "#E5E5E5")
    set(states, "focus", "borderColor" to "#4D6BFE")
    set(states, "typing", "borderColor" to "#4D6BFE")
    set(states, "recording", "bg" to "#E3EBFF", "borderColor" to "#4D6BFE")
    set(states, "call", "bg" to "#E3EBFF", "borderColor" to "#4D6BFE")
    val chrome = obj(root, "buttons")
    set(root, "buttons", "primaryBg" to "#4D6BFE", "primaryFg" to "#FFFFFF",
        "borderColor" to "#E5E5E5")
    set(chrome, "floating", "bg" to "#4D6BFE", "fg" to "#FFFFFF")
    set(root, "icons", "tint" to "#4D6BFE")
    val navigation = obj(root, "navigation")
    set(root, "navigation", "bg" to "#FFFFFF", "fg" to "#171717", "divider" to "#EDEDED")
    set(navigation, "drawer", "bg" to "#FFFFFF", "fg" to "#171717")
    set(navigation, "bottom", "bg" to "#FFFFFF", "fg" to "#171717")
    val cards = obj(root, "cards")
    set(root, "cards", "bg" to "#F7F7F7", "fg" to "#171717",
        "borderColor" to "#EDEDED", "shadowColor" to "#0000000F")
    set(cards, "actionBar", "bg" to "#FFFFFF", "fg" to "#171717", "borderColor" to "#EDEDED")
    set(cards, "avatar", "bg" to "#E3EBFF", "fg" to "#4D6BFE")
    set(root, "typography", "fg" to "#171717", "muted" to "#737373")
    set(root, "glass_effect", "tint" to "#FFFFFF")
    return ThemeCodec.parseObject(root)
}
