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
        if (listOf(name, description, personality, scenario, first, example, system, instruction).all { it.isBlank() }) {
            return null
        }
        val basic = buildString {
            if (personality.isNotBlank()) append("性格：").append(personality.trim()).append('\n')
            if (scenario.isNotBlank()) append("场景：").append(scenario.trim()).append('\n')
            if (first.isNotBlank()) append("开场白：").append(first.trim()).append('\n')
            if (example.isNotBlank()) append("对话示例：\n").append(example.trim())
        }.trim()
        return PersonaProfile(
            name = name.take(120),
            description = description.take(1000),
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
        val title = entry.optString("comment").ifBlank { entry.optString("name").ifBlank { fallback } }
        val keys = when (val k = entry.opt("key")) {
            is JSONArray -> (0 until k.length()).mapNotNull { k.optString(it).takeIf(String::isNotBlank) }
            is String -> listOfNotNull(k.takeIf(String::isNotBlank))
            else -> emptyList()
        }
        val content = entry.optString("content").ifBlank { entry.optString("text") }
        if (content.isBlank()) return ""
        return buildString {
            append("## ").append(title)
            if (keys.isNotEmpty()) append("（触发词：").append(keys.joinToString("、")).append("）")
            append('\n').append(content.trim())
        }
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