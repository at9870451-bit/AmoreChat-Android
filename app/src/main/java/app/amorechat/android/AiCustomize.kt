package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject

/**
 * 内置提示词 AI 改小手机 / AI 改主题：走现有当前模型通道
 * （AmoreViewModel.miniAppReply，不新造鉴权、不碰会话），模型只输出
 * 结构化 JSON，本机解析后落地。解析失败抛中文提示，UI 显示可重试。
 */

/** 从模型回复里抠出第一个完整 JSON 对象（容忍代码围栏/前后废话）。 */
internal fun extractJsonObject(raw: String): JSONObject? {
    val text = raw.replace("```json", " ").replace("```", " ")
        .replace(Regex(",\\s*([}\\]])"), "$1") // 容忍模型多写的尾逗号
    var start = text.indexOf('{')
    while (start >= 0) {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        runCatching { return JSONObject(text.substring(start, i + 1)) }
                        break
                    }
                }
            }
        }
        start = text.indexOf('{', start + 1)
    }
    return null
}

// ---------------- AI 改小手机 ----------------

/** AI 生成的假 app：桌面图标 + 本机页面，持久化在 SharedPreferences。 */
internal data class MiniPhoneApp(
    val id: String = newId(),
    val name: String,
    val icon: String,          // 图标键，见 miniPhoneIcon()
    val type: String,          // wechat/weather/date/note/generic/…
    val content: JSONObject,   // {title,body,items:[{title,subtitle,time}],…}
    val layout: String = "icon", // icon | widget
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("icon", icon).put("type", type)
        .put("content", content).put("layout", layout)

    companion object {
        fun fromJson(o: JSONObject): MiniPhoneApp? {
            // 容忍模型字段别名：title/label 当 name，body/items 写在顶层等。
            val name = o.optString("name").ifBlank { o.optString("title") }
                .ifBlank { o.optString("label") }.trim().take(12)
            if (name.isBlank()) return null
            val content = when (val c = o.opt("content")) {
                is JSONObject -> c
                is String -> JSONObject().put("body", c.take(2000))
                else -> JSONObject()
            }
            if (!content.has("body")) o.optString("body").takeIf { it.isNotBlank() }
                ?.let { content.put("body", it.take(2000)) }
            if (!content.has("items")) o.optJSONArray("items")?.let { content.put("items", it) }
            val rawType = o.optString("type").trim().lowercase()
            // type 缺失/写错时按应用名推断，不再整批生成失败。
            val type = when {
                rawType in setOf("wechat", "chat", "weather", "date", "calendar", "note", "notes") -> rawType
                "微信" in name || "聊天" in name -> "wechat"
                "天气" in name -> "weather"
                "日历" in name || "日期" in name -> "date"
                "笔记" in name || "备忘" in name -> "note"
                else -> "generic"
            }
            return MiniPhoneApp(
                id = o.optString("id").ifBlank { newId() },
                name = name,
                icon = o.optString("icon").trim().lowercase().take(24).ifBlank { type },
                type = type,
                content = content,
                layout = if (o.optString("layout") == "widget") "widget" else "icon",
            )
        }
    }
}

internal const val AI_PHONE_SYSTEM_PROMPT = """你是 AmoreChat「小手机」桌面定制助手。用户会描述想在小手机桌面上添加或修改的应用（如微信、天气、日期、笔记、相册、音乐、购物、地图等）。
你必须只输出一个 JSON 对象，不要输出任何解释、不要用代码围栏。格式：
{"apps":[{"name":"应用名(2-6字)","icon":"图标键","type":"类型","layout":"icon或widget","content":{"title":"页面标题","body":"页面正文(可多行)","items":[{"title":"条目标题","subtitle":"条目副标题","time":"时间"}]}}]}
规则：
1. icon 只能从这些键里选：wechat,chat,weather,sun,cloud,calendar,date,note,photo,camera,music,map,shop,wallet,heart,star,clock,book,game,mail,phone,settings,app。
2. type 只能选：wechat(仿聊天列表页),weather(天气页),date(日期日历页),note(笔记页),generic(通用页)。微信类用 wechat，天气用 weather，日期/日历用 date，笔记/备忘录用 note，其余 generic。
3. content.items 给 3-8 条贴合该应用的示例内容；wechat 的 items 必须给空数组 []（联系人只用真人设，不许编假联系人和假消息）；weather 的 content 额外给 temp(如"22°")、condition(如"晴")、city；date 给 body 写日程；note 给 body 写笔记正文。
4. layout：普通应用用 icon；天气/时钟/音乐这类想做桌面小组件的用 widget。
5. 一次最多生成 4 个 apps。所有文字用中文。只输出 JSON。"""

internal fun parseAiPhoneApps(raw: String): List<MiniPhoneApp> {
    // 容忍多种模型输出形态：{"apps":[...]}、直接 [...]、单个 app 对象、
    // {"data":{"apps":[...]}}、字段别名。以前只认严格格式，安卓上
    // 模型稍一跑偏就整批「生成失败」。
    val cleaned = raw.replace("```json", " ").replace("```", " ")
        .replace(Regex(",\\s*([}\\]])"), "$1")
    val arrays = mutableListOf<JSONArray>()
    val objects = mutableListOf<JSONObject>()
    extractJsonObject(raw)?.let { root ->
        objects += root
        listOf("apps", "app", "data", "list", "items").forEach { key ->
            root.optJSONArray(key)?.let { arrays += it }
            root.optJSONObject(key)?.let { nested ->
                objects += nested
                nested.optJSONArray("apps")?.let { arrays += it }
            }
        }
    }
    // 顶层数组：抠第一个 [ ... ] 试解析
    val start = cleaned.indexOf('[')
    if (start >= 0) {
        var depth = 0; var inString = false; var escaped = false
        for (i in start until cleaned.length) {
            val c = cleaned[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) {
                    runCatching { arrays += JSONArray(cleaned.substring(start, i + 1)) }
                    break
                } }
            }
        }
    }
    val apps = mutableListOf<MiniPhoneApp>()
    for (array in arrays) {
        for (i in 0 until minOf(array.length(), 4)) {
            array.optJSONObject(i)?.let { MiniPhoneApp.fromJson(it) }
                ?.let { if (apps.none { a -> a.name == it.name }) apps += it }
        }
        if (apps.isNotEmpty()) break
    }
    if (apps.isEmpty()) {
        // 单个 app 对象（没有 apps 数组）
        objects.firstNotNullOfOrNull { MiniPhoneApp.fromJson(it) }?.let { apps += it }
    }
    if (apps.isEmpty())
        throw IllegalStateException("AI 返回的内容不是有效的 JSON，请换个说法重试。")
    return apps.take(4)
}

// ---------------- AI 改主题 ----------------

internal const val AI_THEME_SYSTEM_PROMPT = """你是 AmoreChat 主题设计助手。用户会描述想要的主题风格（如雪夜、樱花、赛博朋克、奶油黄、深海等）。
你必须只输出一个 JSON 对象，不要输出任何解释、不要用代码围栏。格式：
{"name":"主题名(2-8字)","dark":false,"colors":{"background":["#RRGGBB","#RRGGBB","#RRGGBB"],"card":"#RRGGBB","text":"#RRGGBB","muted":"#RRGGBB","primary":"#RRGGBB","accent":"#RRGGBB","userBubble":"#RRGGBB","assistantBubble":"#RRGGBB","border":"#RRGGBB"},"borderStyle":"dashed或solid或double或neon或thin或none","bubbleRadius":24,"cardRadius":24,"particle":"cloud或petal或leaf或bubble或dust或line或sparkle或none","mascot":"amore-pink"}
规则：
1. 所有颜色必须是 #RRGGBB 六位十六进制。dark=true 表示深色主题，背景与卡片要深、文字要浅；dark=false 则背景浅、文字深，保证文字清晰可读、对比足够。
2. background 给 2-4 个渐变色；primary 是主按钮/选中色，accent 是强调色，border 是卡片描边色。
3. bubbleRadius/cardRadius 是 4-36 的整数圆角。
4. particle 是背景粒子类型，按风格选；不想要粒子用 none。
5. mascot 是像素小人款式，只能从这 14 个里选最贴合风格的一个：amore-pink(蜜桃猫耳),amore-yujie(御姐玫瑰),amore-shaonian(少年清风),amore-guofeng(国风青竹),amore-cyber(赛博霓虹),amore-senxi(森系精灵),amore-bazong(霸总黑金),amore-yangguang(阳光学长),amore-gongzi(公子竹影),amore-cyberboy(赛博少年),amore-knight(骑士银辉),amore-vampire(血族夜宴),amore-doctor(医生温柔),amore-esports(电竞少年)。
只输出 JSON。"""

private val aiHex = Regex("#[0-9a-fA-F]{6}")

private fun JSONObject.aiColor(key: String): String? =
    optString(key).trim().takeIf { aiHex.matches(it) }?.uppercase()

/** AI 主题附加字段（粒子/小人/边框样式）存在主题 JSON 的 amore_ai 里。 */
internal fun ThemeConfig.aiField(key: String): String? =
    toJson().optJSONObject("amore_ai")?.optString(key)?.takeIf { it.isNotBlank() }

internal val ThemeConfig.aiParticle: String? get() = aiField("particle")?.takeIf { it != "none" }
internal val ThemeConfig.aiMascotCategory: String?
    get() = aiField("mascot")?.takeIf { it in PixelBuddies.all }

/**
 * 把 AI 主题 JSON 落到现有主题文档结构上：以当前主题为底（保留按钮等
 * 细项），覆盖配色/圆角/边框，category=diy 存自定义区。颜色不合法的
 * 字段跳过；一个有效颜色都没有则抛中文错误。
 */
internal fun buildAiThemeConfig(base: ThemeConfig, raw: String): ThemeConfig {
    val root = extractJsonObject(raw)
        ?: throw IllegalStateException("AI 返回的内容不是有效的 JSON，请换个风格描述重试。")
    val colors = root.optJSONObject("colors")
        ?: throw IllegalStateException("AI 没有生成主题配色，请把风格说具体一点再重试。")
    val name = root.optString("name").trim().take(16).ifBlank { "AI 主题" }
    val dark = root.optBoolean("dark", false)
    val bg = (0 until (colors.optJSONArray("background")?.length() ?: 0))
        .mapNotNull { colors.optJSONArray("background")?.optString(it)?.trim()
            ?.takeIf { c -> aiHex.matches(c) }?.uppercase() }
    val card = colors.aiColor("card")
    val text = colors.aiColor("text")
    val muted = colors.aiColor("muted")
    val primary = colors.aiColor("primary")
    val accent = colors.aiColor("accent") ?: primary
    val userBubble = colors.aiColor("userBubble") ?: primary
    val assistantBubble = colors.aiColor("assistantBubble") ?: card
    val border = colors.aiColor("border") ?: accent
    if (bg.isEmpty() && card == null && primary == null)
        throw IllegalStateException("AI 生成的颜色不合法，请重试一次。")
    val bubbleRadius = root.optInt("bubbleRadius", 24).coerceIn(4, 36)
    val cardRadius = root.optInt("cardRadius", 24).coerceIn(4, 36)
    val borderStyle = root.optString("borderStyle").trim().lowercase()
        .takeIf { it in setOf("dashed", "solid", "double", "neon", "thin", "none") } ?: "solid"
    val particle = root.optString("particle").trim().lowercase()
        .takeIf { it in setOf("cloud", "petal", "leaf", "bubble", "dust", "line", "sparkle", "none") }
        ?: "none"
    val mascot = root.optString("mascot").trim()
        .takeIf { it in PixelBuddies.all } ?: "amore-pink"

    val doc = base.toJson()
    doc.put("theme_name", name)
    doc.put("theme_category", "diy")
    doc.remove("theme_id"); doc.remove("theme_status")
    doc.remove("theme_start_time"); doc.remove("theme_end_time")
    fun section(key: String): JSONObject =
        doc.optJSONObject(key) ?: JSONObject().also { doc.put(key, it) }
    if (bg.isNotEmpty()) section("background").apply {
        put("type", "gradient")
        put("colors", JSONArray(bg))
        put("color", bg.first())
        remove("perPage"); remove("imageUrl")
    }
    card?.let {
        section("cards").put("bg", it).put("radius", cardRadius)
        section("navigation").put("bg", it)
        section("input_bar").put("bg", it).put("radius", bubbleRadius)
        section("glass_effect").put("enabled", true).put("tint", it).put("alpha", 0.72)
    }
    text?.let {
        section("cards").put("fg", it)
        section("navigation").put("fg", it)
        section("input_bar").put("fg", it)
        section("typography").put("fg", it)
    }
    muted?.let { section("typography").put("muted", it) }
    primary?.let {
        section("buttons").put("primaryBg", it)
        section("input_bar").put("sendBg", it)
    }
    accent?.let { section("icons").put("tint", it) }
    userBubble?.let { section("user_bubble").put("bg", it).put("radius", bubbleRadius) }
    assistantBubble?.let { section("assistant_bubble").put("bg", it).put("radius", bubbleRadius) }
    text?.let {
        section("user_bubble").put("fg", it)
        section("assistant_bubble").put("fg", it)
    }
    border?.let {
        val width = when (borderStyle) {
            "none" -> 0.0; "thin" -> 0.8; "double", "neon" -> 1.6; else -> 1.2
        }
        section("cards").put("borderColor", it).put("borderWidth", width)
        section("user_bubble").put("borderColor", it).put("borderWidth", width)
        section("assistant_bubble").put("borderColor", it).put("borderWidth", width)
        section("input_bar").put("borderColor", it)
        section("navigation").put("divider", it)
    }
    doc.put("amore_ai", JSONObject()
        .put("particle", particle).put("mascot", mascot)
        .put("borderStyle", borderStyle).put("dark", dark)
        .put("bubbleRadius", bubbleRadius).put("cardRadius", cardRadius))
    return ThemeCodec.parseObject(doc)
}
