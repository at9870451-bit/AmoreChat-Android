package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class GlobalInjectionType(val key: String, val label: String) {
    IDENTITY("IDENTITY", "身份"), TONE("TONE", "语气"),
    INSTRUCTION("INSTRUCTION", "指令"), AUTO("AUTO", "自动");
    companion object { fun from(v: String?) = entries.firstOrNull { it.key == v } ?: IDENTITY }
}

data class WorldBook(
    val id: String = newId(), val name: String = "", val description: String = "",
    val content: String = "", val enabled: Boolean = true,
    /** 触发关键词（逗号/空格分隔，仅作标注与导入保留；启用即每轮注入，不靠命中才注入）。 */
    val keywords: String = "",
    /** 常驻条目。false = 关键词条目；两者启用后都每轮必注入。 */
    val constant: Boolean = true,
)

/** 主动语音/图片频率：从不 / 偶尔 / 经常 / 每条。 */
enum class ProactiveFrequency(val key: String, val label: String, val probability: Double) {
    NEVER("never", "从不", 0.0), OCCASIONAL("occasional", "偶尔", 0.25),
    OFTEN("often", "经常", 0.6), ALWAYS("always", "每条", 1.0);
    companion object { fun from(v: String?) = entries.firstOrNull { it.key == v } ?: OCCASIONAL }
}

/** 自主模式生成频率。 */
enum class AutonomousInterval(val key: String, val label: String, val minutes: Int) {
    HALF_HOUR("30m", "30分钟", 30), HOURLY("1h", "1小时", 60),
    THREE_HOURS("3h", "3小时", 180), SIX_HOURS("6h", "6小时", 360),
    TWELVE_HOURS("12h", "12小时", 720), DAILY("1d", "每天", 1440);
    companion object { fun from(v: String?) = entries.firstOrNull { it.key == v } ?: THREE_HOURS }
}

data class PersonaProfile(
    val id: String = newId(), val name: String = "", val description: String = "",
    val basic: String = "", val systemPrompt: String = "",
    val independentPrompt: String = "", val independentEnabled: Boolean = true,
    val instruction: String = "", val instructionEnabled: Boolean = true,
    val appendTime: Boolean = false,
    val memoryEnabled: Boolean = false, val recallPast: Boolean = false,
    val memoryCount: Int = 8, val worldBookCount: Int = 8,
    val globalInjectionType: GlobalInjectionType = GlobalInjectionType.IDENTITY,
    /** 人设音色 id（空 = 跟随全局远程音色/系统朗读）。 */
    val voiceId: String = "",
    val proactiveVoice: Boolean = false,
    val proactiveVoiceFrequency: ProactiveFrequency = ProactiveFrequency.OCCASIONAL,
    val proactiveImage: Boolean = false,
    val proactiveImageFrequency: ProactiveFrequency = ProactiveFrequency.OCCASIONAL,
    /** 自主模式：开启后按频率真调当前模型，在小手机里轮换写笔记/日记/假微信/动态。 */
    val autonomousEnabled: Boolean = false,
    val autonomousInterval: AutonomousInterval = AutonomousInterval.THREE_HOURS,
    /** 会话自主聊天：开启后按频率主动往主会话发消息（与小手机自主分开计时）。 */
    val autonomousChatEnabled: Boolean = false,
    val autonomousChatInterval: AutonomousInterval = AutonomousInterval.THREE_HOURS,
    /** 锁手机：开启后打开其他 App 自动返回 AmoreChat（需使用情况+悬浮窗权限）。 */
    val phoneLockEnabled: Boolean = false,
    /** 锁手机白名单：勾选后可打开的 App 包名（空=除 AmoreChat/系统设置外全锁）。 */
    val phoneLockAllowedPackages: List<String> = emptyList(),
    /** 人设引擎（活人感+记忆短版）对该人设是否开启，默认开，人设设置里可关。 */
    val engineEnabled: Boolean = true,
)

data class ContextLibrary(
    val personas: List<PersonaProfile> = emptyList(),
    val worldBooks: List<WorldBook> = emptyList(),
    val selectedPersonaId: String = "",
) {
    val selectedPersona: PersonaProfile? get() = personas.firstOrNull { it.id == selectedPersonaId }

    fun encode(): String = JSONObject()
        .put("personas", JSONArray(personas.map { p -> JSONObject()
            .put("id", p.id).put("name", p.name).put("description", p.description)
            .put("basic", p.basic).put("systemPrompt", p.systemPrompt)
            .put("independentPrompt", p.independentPrompt).put("independentEnabled", p.independentEnabled)
            .put("instruction", p.instruction).put("instructionEnabled", p.instructionEnabled)
            .put("appendTime", p.appendTime).put("memoryEnabled", p.memoryEnabled)
            .put("recallPast", p.recallPast).put("memoryCount", p.memoryCount)
            .put("worldBookCount", p.worldBookCount).put("globalInjectionType", p.globalInjectionType.key)
            .put("voiceId", p.voiceId).put("proactiveVoice", p.proactiveVoice)
            .put("proactiveVoiceFrequency", p.proactiveVoiceFrequency.key)
            .put("proactiveImage", p.proactiveImage)
            .put("proactiveImageFrequency", p.proactiveImageFrequency.key)
            .put("autonomousEnabled", p.autonomousEnabled)
            .put("autonomousInterval", p.autonomousInterval.key)
            .put("autonomousChatEnabled", p.autonomousChatEnabled)
            .put("autonomousChatInterval", p.autonomousChatInterval.key)
            .put("phoneLockEnabled", p.phoneLockEnabled)
            .put("phoneLockAllowedPackages", JSONArray(p.phoneLockAllowedPackages))
            .put("engineEnabled", p.engineEnabled) }))
        .put("worldBooks", JSONArray(worldBooks.map { w -> JSONObject()
            .put("id", w.id).put("name", w.name).put("description", w.description)
            .put("content", w.content).put("enabled", w.enabled)
            .put("keywords", w.keywords).put("constant", w.constant) }))
        .put("selectedPersonaId", selectedPersonaId)
        .toString()

    /**
     * 组装本轮注入。engineEnabled=true（人设引擎开）时省 token：
     * 关键记忆只带本地提取的上限 20 条，世界书按常驻/关键词相关性排序
     * +正文上限注入（超限列索引）；引擎短版提示词本身由 ChatRequest
     * .personaEngine 在请求层注入。引擎关时保持旧行为（世界书全文+回忆检索）。
     */
    fun injectionText(query: String, sessions: List<ChatSession>, currentSessionId: String, now: Long,
                      engineEnabled: Boolean = false): String? {
        val parts = mutableListOf<String>()
        selectedPersona?.let { p ->
            val block = StringBuilder()
            if (p.name.isNotBlank()) block.append("人设名称：").append(p.name.trim()).append('\n')
            if (p.description.isNotBlank()) block.append("简介：").append(p.description.trim()).append('\n')
            if (p.basic.isNotBlank()) block.append("基础设定：\n").append(p.basic.trim()).append('\n')
            if (p.systemPrompt.isNotBlank()) block.append("系统提示词：\n").append(p.systemPrompt.trim()).append('\n')
            if (p.independentEnabled && p.independentPrompt.isNotBlank())
                block.append("独立对话系统提示：\n").append(p.independentPrompt.trim()).append('\n')
            if (p.instructionEnabled && p.instruction.isNotBlank())
                block.append("指令注入：\n").append(p.instruction.trim()).append('\n')
            if (block.isNotBlank()) {
                val label = if (p.globalInjectionType == GlobalInjectionType.AUTO) "人设"
                    else "人设（${p.globalInjectionType.label}）"
                parts.add("【$label】\n${block.toString().trim()}")
            }
            if (p.appendTime) {
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.getDefault()).format(Date(now))
                parts.add("【当前时间】\n$time")
            }
            if (!engineEnabled && p.memoryEnabled && p.recallPast && p.memoryCount > 0) {
                val memories = recall(query, sessions, currentSessionId, p.memoryCount.coerceIn(1, 50))
                if (memories.isNotEmpty()) parts.add("【长期记忆（来自本机过去对话）】\n${memories.joinToString("\n\n")}")
            }
        }
        if (engineEnabled) {
            // 记忆网：本机提取节点+关联，按与本轮话题相关性+新鲜度+重要度召回，
            // 不再只带最新 20 条；图在聊天 [[记忆网]] 标记/设置页由 HTML 呈现。
            val recentForNet = sessions.firstOrNull { it.id == currentSessionId }
                ?.messages?.takeLast(4)?.joinToString("\n") { it.content }.orEmpty()
            MemoryNet.injectionText(query + "\n" + recentForNet, sessions,
                selectedPersona?.name.orEmpty())?.let { parts.add(it) }
            // 世界书：常驻优先、关键词按本轮+最近对话相关性排序，正文有上限，
            // 超限条目列索引不静默丢弃（见 PersonaEngine.worldBookText）。
            val recent = sessions.firstOrNull { it.id == currentSessionId }
                ?.messages?.takeLast(6)?.joinToString("\n") { it.content }.orEmpty()
            PersonaEngine.worldBookText(worldBooks, query + "\n" + recent)
                ?.let { parts.add(it) }
        } else {
            // 引擎关：启用的世界书全部全文注入（旧行为）。
            worldBooks.filter { it.enabled && it.content.isNotBlank() }.forEach { w ->
                val head = if (w.name.isBlank()) "世界书" else "世界书：${w.name.trim()}"
                val desc = w.description.takeIf { it.isNotBlank() }?.let { "简介：${it.trim()}\n" }.orEmpty()
                val kind = if (w.constant) "常驻" else "关键词：${w.keywords.trim().ifBlank { "（未填）" }}"
                parts.add("【$head · $kind】\n$desc${w.content.trim()}")
            }
        }
        val joined = parts.joinToString("\n\n").trim()
        return joined.takeIf { it.isNotEmpty() }
    }

    private fun recall(query: String, sessions: List<ChatSession>, currentId: String, count: Int): List<String> {
        val words = tokens(query).ifEmpty { return emptyList() }
        data class Hit(val score: Int, val text: String)
        val hits = ArrayList<Hit>()
        var scanned = 0L
        for (s in sessions) {
            if (s.isEditSnapshot) continue
            for (m in s.messages.asReversed()) {
                if (m.role != "user" && m.role != "assistant") continue
                if (m.content.isBlank()) continue
                val text = m.content.trim()
                if (text.length > 12_000) continue
                scanned += text.length
                if (scanned > 3_000_000) break
                var score = words.count { text.contains(it, ignoreCase = true) }
                if (score == 0) continue
                if (s.id == currentId) score -= 1
                if (score <= 0) continue
                hits.add(Hit(score, "${if (m.role == "user") "用户" else "助手"}：${text.take(1_200)}"))
            }
            if (scanned > 3_000_000) break
        }
        return hits.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.text })
            .take(count).map { it.text }
    }

    private fun tokens(text: String): List<String> {
        val cleaned = text.lowercase(Locale.ROOT).replace(Regex("[\\p{P}\\s]+"), " ").trim()
        if (cleaned.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        cleaned.split(' ').filter { it.length >= 2 }.take(30).forEach { out.add(it.take(24)) }
        if (out.isEmpty() && cleaned.length == 1) out.add(cleaned)
        if (out.isEmpty()) for (i in 0 until cleaned.length - 1) out.add(cleaned.substring(i, i + 2))
        return out.take(30)
    }

    companion object {
        fun decode(raw: String?): ContextLibrary = runCatching {
            if (raw.isNullOrBlank()) return@runCatching ContextLibrary()
            val root = JSONObject(raw)
            val personas = root.optJSONArray("personas")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    PersonaProfile(
                        id = o.optString("id").ifBlank { newId() }, name = o.optString("name"),
                        description = o.optString("description"), basic = o.optString("basic"),
                        systemPrompt = o.optString("systemPrompt"),
                        independentPrompt = o.optString("independentPrompt"),
                        independentEnabled = o.optBoolean("independentEnabled", true),
                        instruction = o.optString("instruction"),
                        instructionEnabled = o.optBoolean("instructionEnabled", true),
                        appendTime = o.optBoolean("appendTime"),
                        memoryEnabled = o.optBoolean("memoryEnabled"),
                        recallPast = o.optBoolean("recallPast"),
                        memoryCount = o.optInt("memoryCount", 8).coerceIn(0, 50),
                        worldBookCount = o.optInt("worldBookCount", 8).coerceIn(0, 50),
                        globalInjectionType = GlobalInjectionType.from(o.optString("globalInjectionType")),
                        voiceId = o.optString("voiceId"),
                        proactiveVoice = o.optBoolean("proactiveVoice"),
                        proactiveVoiceFrequency = ProactiveFrequency.from(o.optString("proactiveVoiceFrequency")),
                        proactiveImage = o.optBoolean("proactiveImage"),
                        proactiveImageFrequency = ProactiveFrequency.from(o.optString("proactiveImageFrequency")),
                        autonomousEnabled = o.optBoolean("autonomousEnabled"),
                        autonomousInterval = AutonomousInterval.from(o.optString("autonomousInterval")),
                        autonomousChatEnabled = o.optBoolean("autonomousChatEnabled"),
                        autonomousChatInterval = AutonomousInterval.from(o.optString("autonomousChatInterval")),
                        phoneLockEnabled = o.optBoolean("phoneLockEnabled"),
                        phoneLockAllowedPackages = o.optJSONArray("phoneLockAllowedPackages")?.let { a ->
                            (0 until a.length()).map { a.optString(it) }
                                .filter { it.isNotBlank() }.distinct()
                        }.orEmpty(),
                        engineEnabled = o.optBoolean("engineEnabled", true),
                    )
                }
            }.orEmpty()
            val books = root.optJSONArray("worldBooks")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    WorldBook(o.optString("id").ifBlank { newId() }, o.optString("name"),
                        o.optString("description"), o.optString("content"), o.optBoolean("enabled", true),
                        o.optString("keywords"), o.optBoolean("constant", true))
                }
            }.orEmpty()
            val selected = root.optString("selectedPersonaId").takeIf { id -> personas.any { it.id == id } }.orEmpty()
            ContextLibrary(personas, books, selected)
        }.getOrDefault(ContextLibrary())
    }
}