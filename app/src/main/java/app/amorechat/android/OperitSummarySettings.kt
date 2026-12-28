/* Adapted from AAswordman/Operit a3613c86176c555dce34e0274c997e3ffdc4ad3e.
 * ModelConfigData / ContextSummarySettingsScreen; LGPL-3.0-only.
 * Modified for AmoreChat, 2026-12-12. See NOTICE-OPERIT.md. */
package app.amorechat.android

import org.json.JSONObject

data class SummarySettings(
    val enabled: Boolean = true, val contextKi: Int = 64, val maxContextKi: Int = 200,
    val maxMode: Boolean = false, val threshold: Double = .70,
    val byCount: Boolean = true, val userTurns: Int = 16,
) {
    // 200 Ki is the default expanded window, not a provider or application hard cap.
    val capacity: Int get() = (if (maxMode) maxContextKi else contextKi).coerceIn(1, Int.MAX_VALUE / 1024) * 1024
    fun checked() = copy(contextKi = contextKi.coerceIn(1, Int.MAX_VALUE / 1024), maxContextKi = maxContextKi.coerceIn(1, Int.MAX_VALUE / 1024),
        threshold = threshold.takeIf { it.isFinite() && it > 0 && it <= 1 } ?: .70, userTurns = userTurns.coerceAtLeast(1))
    fun json() = JSONObject().put("enableSummary", enabled).put("contextLength", contextKi)
        .put("maxContextLength", maxContextKi).put("enableMaxContextMode", maxMode)
        .put("summaryTokenThreshold", threshold).put("enableSummaryByMessageCount", byCount)
        .put("summaryMessageCountThreshold", userTurns)
    companion object {
        fun read(o: JSONObject?) = if (o == null) SummarySettings() else SummarySettings(
            o.optBoolean("enableSummary", true), o.optInt("contextLength", 64), o.optInt("maxContextLength", 200),
            o.optBoolean("enableMaxContextMode", false), o.optDouble("summaryTokenThreshold", .7),
            o.optBoolean("enableSummaryByMessageCount", true), o.optInt("summaryMessageCountThreshold", 16)).checked()
    }
}

data class SummarySection(val id: String, val title: String, val instruction: String, val enabled: Boolean = true)
data class SummaryRules(val customRules: String = "", val sections: List<SummarySection> = emptyList(),
    val dialogueReview: Boolean = true, val dialogueReviewTitle: String = "")

object SummaryPreferences {
    fun modelKey(model: ModelProfile) = if (model.server) "server:${model.stableModel.ifBlank { model.model }}" else model.id
    private fun root(raw: String) = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    fun settings(raw: String, model: ModelProfile) = SummarySettings.read(root(raw).optJSONObject("models")?.optJSONObject(modelKey(model)))
    fun save(raw: String, model: ModelProfile, value: SummarySettings): String = root(raw).apply {
        val models = optJSONObject("models") ?: JSONObject().also { put("models", it) }
        models.put(modelKey(model), value.checked().json())
    }.toString()
    fun summaryModel(raw: String): String = root(raw).optString("summaryModelId", "")
    fun setSummaryModel(raw: String, id: String) = root(raw).put("summaryModelId", id).toString()
    fun rules(raw: String): SummaryRules {
        val o = root(raw)
        val sections = o.optJSONArray("summarySectionOverrides")
        return SummaryRules(o.optString("customRules", ""), (0 until (sections?.length() ?: 0)).mapNotNull { i ->
            val s = sections?.optJSONObject(i) ?: return@mapNotNull null
            val id = s.optString("id")
            if (id !in OperitSummaryPrompt.defaults.map { it.id }) null else
                SummarySection(id, s.optString("title", ""), s.optString("instruction", ""), s.optBoolean("enabled", true))
        }, o.optBoolean("dialogueReviewEnabled", true), o.optString("dialogueReviewTitle", ""))
    }
    fun saveRules(raw: String, rules: SummaryRules) = root(raw).apply {
        put("customRules", rules.customRules)
        put("dialogueReviewEnabled", rules.dialogueReview).put("dialogueReviewTitle", rules.dialogueReviewTitle)
        put("summarySectionOverrides", org.json.JSONArray().apply { rules.sections.forEach { s ->
            put(JSONObject().put("id", s.id).put("title", s.title).put("instruction", s.instruction).put("enabled", s.enabled))
        } })
    }.toString()
}
