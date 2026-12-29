package app.amorechat.android

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Parses common persona cards and worldbook JSON into editable text. */
internal object ContextJson {
    private fun root(raw: String): JSONObject? = runCatching {
        val value = JSONTokener(raw).nextValue()
        val obj = value as? JSONObject ?: return null
        obj.optJSONObject("data") ?: obj
    }.getOrNull()

    fun persona(raw: String): PersonaProfile? {
        val o = root(raw) ?: return null
        val name = o.optString("name").ifBlank { o.optString("char_name") }
        val description = o.optString("description")
        val personality = o.optString("personality")
        val scenario = o.optString("scenario")
        val first = o.optString("first_mes").ifBlank { o.optString("first_message") }
        val example = o.optString("mes_example")
        val system = o.optString("system_prompt")
        val instruction = o.optString("post_history_instructions")
        if (listOf(name, description, personality, scenario, first, example, system, instruction).all { it.isBlank() }
            && o.optJSONObject("character_book") == null) {
            return null
        }
        // 角色卡内嵌世界书（character_book）以前被整段丢弃，现全文并入基础设定。
        val book = o.optJSONObject("character_book")?.let { cb ->
            val entries = cb.optJSONArray("entries") ?: return@let ""
            (0 until entries.length()).mapNotNull { i ->
                entries.optJSONObject(i)?.let { formatEntry("${i + 1}", it) }
            }.filter { it.isNotBlank() }.joinToString("\n\n")
        }.orEmpty()
        val basic = buildString {
            if (personality.isNotBlank()) append("性格：").append(personality.trim()).append('\n')
            if (scenario.isNotBlank()) append("场景：").append(scenario.trim()).append('\n')
            if (first.isNotBlank()) append("开场白：").append(first.trim()).append('\n')
            if (example.isNotBlank()) append("对话示例：\n").append(example.trim()).append('\n')
            if (book.isNotBlank()) append("内嵌世界书：\n").append(book)
        }.trim()
        return PersonaProfile(
            name = name.take(120),
            description = description,
            basic = basic,
            systemPrompt = system,
            independentPrompt = "",
            instruction = instruction,
        )
    }

    fun world(raw: String, fallbackName: String): Pair<String, String> {
        val o = root(raw) ?: return fallbackName to raw
        val entries = o.opt("entries")
        val lines = mutableListOf<String>()
        if (entries is JSONObject) {
            for (key in entries.keys()) {
                (entries.optJSONObject(key))?.let { entry -> lines.add(formatEntry(key, entry)) }
            }
        } else if (entries is JSONArray) {
            for (i in 0 until entries.length()) {
                entries.optJSONObject(i)?.let { entry -> lines.add(formatEntry("${i + 1}", entry)) }
            }
        }
        val name = o.optString("name").ifBlank { o.optString("world_name").ifBlank { fallbackName } }
        if (lines.isNotEmpty()) return name.take(120) to lines.filter { it.isNotBlank() }.joinToString("\n\n")
        return name.take(120) to readable(o)
    }

    /** 导入文件自动识别结果：名字/简介/正文/标签/性别，表单自动填入。 */
    data class Imported(val name: String, val description: String, val body: String,
                        val tags: List<String> = emptyList(), val gender: String = "")

    /**
     * txt/md/docx/pdf 纯文本或 JSON 角色卡/世界书统一识别：
     * 名字取 JSON name / 一级标题 / 首行【人设】X / 文件名；
     * 简介取「简介：」行或首段；标签/性别取对应行；正文保留全文。
     */
    fun imported(fileName: String, raw: String): Imported {
        val fallback = fileName.substringBeforeLast('.').trim()
            .removeSuffix("副本").trim().take(80)
        persona(raw)?.let { p ->
            if (p.name.isNotBlank() || p.basic.isNotBlank() || p.description.isNotBlank())
                return Imported(p.name.ifBlank { fallback }, p.description,
                    listOf(p.basic, p.systemPrompt, p.instruction)
                        .filter { it.isNotBlank() }.joinToString("\n\n"))
        }
        val text = raw.trim()
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        fun field(vararg keys: String): String = lines.firstNotNullOfOrNull { line ->
            keys.firstNotNullOfOrNull { key ->
                line.removePrefix("$key：").removePrefix("$key:")
                    .takeIf { it != line }?.trim()?.takeIf { it.isNotBlank() }
            }
        }.orEmpty()
        val bracketName = lines.firstOrNull()?.let {
            Regex("【(?:人设|世界书)】\\s*(.+)").find(it)?.groupValues?.get(1)?.trim()
        }.orEmpty()
        val heading = lines.firstOrNull { it.startsWith("#") }
            ?.trim('#', ' ', '《', '》')?.takeIf { it.length in 1..40 }.orEmpty()
        val name = field("名称", "名字", "人设名", "世界书名")
            .ifBlank { bracketName }.ifBlank { heading }.ifBlank { fallback }
        val description = field("简介", "介绍", "描述", "一句话介绍")
            .ifBlank { lines.firstOrNull { it.length in 8..160 && !it.startsWith("#") &&
                !it.startsWith("【") && "：" !in it.take(8) }.orEmpty() }
            .take(500)
        val tags = field("标签", "tags").split('、', ',', '，', '/', ' ')
            .map { it.trim() }.filter { it.isNotBlank() }.distinct().take(12)
        val genderRaw = field("性别")
        val gender = when {
            genderRaw.startsWith("男") -> "男"
            genderRaw.startsWith("女") -> "女"
            else -> ""
        }
        // 世界书 JSON 条目展开成正文；纯文本保留全文不截断。
        val body = if (root(raw) != null) world(raw, fallback).second.ifBlank { text } else text
        return Imported(name.take(120), description, body, tags, gender)
    }

    fun readable(raw: String): String {
        val o = root(raw) ?: return raw
        val persona = persona(raw)
        if (persona != null) {
            return buildString {
                if (persona.name.isNotBlank()) append("名称：").append(persona.name).append('\n')
                if (persona.description.isNotBlank()) append("简介：").append(persona.description).append('\n')
                if (persona.basic.isNotBlank()) append(persona.basic).append('\n')
                if (persona.systemPrompt.isNotBlank()) append("系统提示词：\n").append(persona.systemPrompt).append('\n')
                if (persona.instruction.isNotBlank()) append("指令：\n").append(persona.instruction)
            }.trim()
        }
        val entries = o.opt("entries")
        if (entries != null) return world(raw, "").second
        return readable(o)
    }

    private fun formatEntry(fallback: String, entry: JSONObject): String {
        // 禁用条目以前会被当启用内容导入；现跳过。标题/关键词/常驻标注保留在正文头，
        // 不再静默丢弃（启用后常驻与关键词条目都每轮注入）。
        if (entry.optBoolean("disable") || entry.optBoolean("disabled") ||
            (entry.has("enabled") && !entry.optBoolean("enabled", true))) return ""
        val title = entry.optString("comment").ifBlank { entry.optString("name").ifBlank { fallback } }
        val keys = listOf("key", "keys", "keywords").flatMap { field ->
            when (val k = entry.opt(field)) {
                is JSONArray -> (0 until k.length()).mapNotNull { k.optString(it).takeIf(String::isNotBlank) }
                is String -> k.split(',', '，', ';').map { it.trim() }.filter { it.isNotBlank() }
                else -> emptyList()
            }
        }.distinct()
        val content = entry.optString("content").ifBlank { entry.optString("text") }
        if (content.isBlank()) return ""
        val constant = entry.optBoolean("constant") || keys.isEmpty()
        val head = buildString {
            append("【").append(title.trim()).append(" · ")
            append(if (constant) "常驻" else "关键词：${keys.joinToString("、")}").append("】")
        }
        return head + "\n" + content.trim()
    }

    private fun readable(o: JSONObject): String {
        val out = mutableListOf<String>()
        fun walk(value: Any?, depth: Int) {
            if (depth > 6 || out.size > 2000) return
            when (value) {
                is JSONObject -> for (key in value.keys()) {
                    when (val child = value.opt(key)) {
                        is String -> if (child.isNotBlank()) out.add("$key：${child.trim()}")
                        else -> walk(child, depth + 1)
                    }
                }
                is JSONArray -> for (i in 0 until value.length()) walk(value.opt(i), depth + 1)
            }
        }
        walk(o, 0)
        return out.joinToString("\n").takeIf { it.isNotBlank() } ?: o.toString(2)
    }
}