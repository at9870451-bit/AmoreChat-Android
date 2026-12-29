package app.amorechat.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 自主模式循环引擎：人设开启后，按频率真调当前模型生成内容，轮换写入
 * 小手机各 app（笔记 / TA日记 / 假微信消息 / TA动态），全部存本机。
 * 不是模板：每轮都走模型通道（带人设注入+最近聊天记忆+已生成摘要防重复），
 * 失败静默记录、15 分钟后重试，不写假内容充数。
 * 前台由 AmoreViewModel 协程 loop 每分钟检查；后台由 WorkManager 周期
 * 检查（尽力而为，系统可能推迟）；打开 App 补跑错过轮次，上限 3 轮。
 */

/** 自主生成轮换类型（顺序即轮换顺序）。 */
internal enum class AutonomousKind(val key: String, val bannerVerb: String) {
    NOTE("note", "刚写了一篇笔记"),
    DIARY("diary", "刚写了一篇日记"),
    WECHAT("wechat", "刚给你发了微信"),
    FEED("feed", "刚发了一条动态"),
    CHAT("chat", "刚在会话里找你聊天"),
}

internal data class AutonomousResult(
    val personaId: String, val personaName: String, val kind: AutonomousKind,
    val route: String, val contact: String?, val at: Long,
)

/** 自主模式本地状态（按人设 id 存 SharedPreferences）。 */
internal class AutonomousStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("amore_autonomous", Context.MODE_PRIVATE)

    fun lastAt(id: String): Long = prefs.getLong("last_$id", 0L)
    fun setLastAt(id: String, at: Long) { prefs.edit().putLong("last_$id", at).apply() }
    fun kindIndex(id: String): Int = prefs.getInt("kind_$id", 0)
    fun setKindIndex(id: String, index: Int) { prefs.edit().putInt("kind_$id", index).apply() }
    fun retryAfter(id: String): Long = prefs.getLong("retry_$id", 0L)
    fun setRetryAfter(id: String, at: Long) { prefs.edit().putLong("retry_$id", at).apply() }
    fun lastError(id: String): String = prefs.getString("error_$id", "") ?: ""
    fun setLastError(id: String, text: String) { prefs.edit().putString("error_$id", text).apply() }

    /** 刚开启/改间隔时清计时：下一次检查立即到期，不等旧间隔走完。 */
    fun resetTimer(id: String) {
        prefs.edit().remove("last_$id").remove("retry_$id").remove("error_$id").apply()
    }

    /** 已生成内容摘要（防重复注入提示词），最多留 12 条。 */
    fun history(id: String): List<String> = runCatching {
        val array = JSONArray(prefs.getString("history_$id", "[]"))
        (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    fun addHistory(id: String, summary: String) {
        val next = (listOf(summary) + history(id)).take(12)
        prefs.edit().putString("history_$id", JSONArray(next).toString()).apply()
    }

    /** 已生成全文哈希（防一字不差重复），最多留 30 个。 */
    fun hashes(id: String): Set<String> = runCatching {
        val array = JSONArray(prefs.getString("hash_$id", "[]"))
        (0 until array.length()).map { array.optString(it) }.toSet()
    }.getOrDefault(emptySet())

    fun addHash(id: String, hash: String) {
        val next = (listOf(hash) + hashes(id).toList()).distinct().take(30)
        prefs.edit().putString("hash_$id", JSONArray(next).toString()).apply()
    }

    /** 防并发：前台 loop 与后台 Worker 共用同一把声明锁（崩溃后 10 分钟自动失效）。 */
    fun claim(id: String, now: Long): Boolean = synchronized(claimLock) {
        val runningAt = prefs.getLong("running_$id", 0L)
        if (runningAt > 0 && now - runningAt < 30 * 60_000L) false
        else { prefs.edit().putLong("running_$id", now).commit(); true }
    }

    fun release(id: String) = synchronized(claimLock) {
        prefs.edit().remove("running_$id").commit(); Unit
    }

    /** 待展示横幅（后台生成时先存这里，打开 App 再弹）。 */
    fun savePendingBanner(banner: AutonomousBanner) {
        prefs.edit().putString("pending_banner", JSONObject()
            .put("text", banner.text).put("route", banner.route)
            .put("contact", banner.contact ?: "").put("at", banner.at)
            .put("personaId", banner.personaId).toString()).apply()
    }

    fun pendingBanner(): AutonomousBanner? = runCatching {
        val raw = prefs.getString("pending_banner", null) ?: return null
        val o = JSONObject(raw)
        AutonomousBanner(o.optString("text"), o.optString("route"),
            o.optString("contact").takeIf { it.isNotBlank() }, o.optLong("at"),
            o.optString("personaId"))
            .takeIf { it.text.isNotBlank() && it.route.isNotBlank() }
    }.getOrNull()

    fun clearPendingBanner() { prefs.edit().remove("pending_banner").apply() }

    /** 已开启自主模式的人设快照（id -> 间隔分钟），供 Worker 免读归档先判到期。 */
    fun saveSchedule(schedule: Map<String, Int>) {
        prefs.edit().putString("schedule",
            JSONObject(schedule.mapValues { it.value as Any }).toString()).apply()
    }

    fun saveChatSchedule(schedule: Map<String, Int>) {
        prefs.edit().putString("chat_schedule",
            JSONObject(schedule.mapValues { it.value as Any }).toString()).apply()
    }
    fun chatSchedule(): Map<String, Int> = runCatching {
        val o = JSONObject(prefs.getString("chat_schedule", "{}"))
        o.keys().asSequence().associateWith { o.optInt(it, 180) }
    }.getOrDefault(emptyMap())

    fun schedule(): Map<String, Int> = runCatching {
        val o = JSONObject(prefs.getString("schedule", "{}"))
        o.keys().asSequence().associateWith { o.optInt(it, 180) }
    }.getOrDefault(emptyMap())

    private companion object { val claimLock = Any() }
}

internal object AutonomousEngine {
    /** 打开 App 补跑错过轮次的上限，防长时间没打开一次刷爆额度。 */
    const val MAX_CATCH_UP = 3
    private const val RETRY_DELAY_MS = 15 * 60_000L

    /** 失败重试间隔：配置未就绪 1 分钟；其余不超过 15 分钟、也不超过本身间隔。 */
    private fun retryDelayMs(error: Exception, intervalMs: Long): Long =
        if ((error as? AppFailure)?.kind == "config") 60_000L
        else minOf(RETRY_DELAY_MS, maxOf(60_000L, intervalMs))
    private val rotation = AutonomousKind.entries.filter { it != AutonomousKind.CHAT }

    /**
     * 检查并执行到期的自主生成。reply 负责真调模型（前台/后台各传自己的通道），
     * 抛异常即本轮失败：静默记录、稍后重试，不写任何模板内容。
     * forcePersonaId 非空时对该人设立即生成一轮（设置页试运行/手动重试）。
     */
    suspend fun runDue(
        context: Context,
        library: ContextLibrary,
        sessions: List<ChatSession>,
        forcePersonaId: String? = null,
        stillEnabled: (String) -> Boolean = { true },
        reply: suspend (PersonaProfile, List<ChatMessage>) -> String,
    ): List<AutonomousResult> {
        val store = AutonomousStore(context)
        val phone = PhoneStore(context.applicationContext)
        val results = mutableListOf<AutonomousResult>()
        val targets = library.personas.filter {
            it.autonomousEnabled || it.id == forcePersonaId
        }
        for (persona in targets) {
            val now = System.currentTimeMillis()
            val intervalMs = persona.autonomousIntervalMinutes * 60_000L
            val rounds = when {
                persona.id == forcePersonaId -> 1
                now < store.retryAfter(persona.id) -> 0
                store.lastAt(persona.id) <= 0L -> 1 // 刚开启：先生成一轮
                else -> {
                    val missed = (now - store.lastAt(persona.id)) / intervalMs
                    missed.coerceIn(0, MAX_CATCH_UP.toLong()).toInt()
                }
            }
            if (rounds <= 0) continue
            if (!store.claim(persona.id, now)) continue // 已有前台/后台在跑，防并发
            try {
                var done = 0
                while (done < rounds) {
                    val kind = rotation[store.kindIndex(persona.id) % rotation.size]
                    val text = generate(persona, kind, store, sessions, reply)
                    // 请求期间用户可能关闭自主模式：关闭则不再写入，也不记为失败。
                    if (persona.id != forcePersonaId && !stillEnabled(persona.id)) break
                    val result = write(phone, persona, kind, text)
                    store.setKindIndex(persona.id, store.kindIndex(persona.id) + 1)
                    store.addHistory(persona.id,
                        "${kind.bannerVerb}：${text.replace('\n', ' ').take(60)}")
                    store.addHash(persona.id, hashOf(text))
                    results += result
                    done++
                    // 每完成一轮立即推进 lastAt，避免补跑中途失败后重试再次多跑。
                    val prevLast = store.lastAt(persona.id)
                    val nextLast = if (done == rounds || prevLast <= 0L) {
                        System.currentTimeMillis()
                    } else {
                        minOf(System.currentTimeMillis(), prevLast + intervalMs)
                    }
                    store.setLastAt(persona.id, nextLast)
                }
                // 补跑封顶后以现在为新起点，下一轮按间隔正常走。
                if (done > 0 && done == rounds) {
                    store.setLastAt(persona.id, System.currentTimeMillis())
                }
                store.setRetryAfter(persona.id, 0L)
                store.setLastError(persona.id, "")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                // 失败静默：不推进轮换/时间，稍后重试同一类。模型还没就绪
                // （启动时服务器模型未拉到）只等 1 分钟，别一等 15 分钟像没开。
                store.setRetryAfter(persona.id,
                    System.currentTimeMillis() + retryDelayMs(e, intervalMs))
                store.setLastError(persona.id,
                    e.message?.takeIf { it.isNotBlank() } ?: "自主生成失败，请检查模型后重试。")
            } finally {
                store.release(persona.id)
            }
        }
        if (results.isNotEmpty()) {
            val last = results.last()
            val personaCount = results.map { it.personaId }.distinct().size
            val text = when {
                results.size == 1 -> "${last.personaName} ${last.kind.bannerVerb}"
                personaCount > 1 -> "${last.personaName} 等 ${personaCount} 个角色刚写了 ${results.size} 条新内容"
                else -> "${last.personaName} 刚写了 ${results.size} 条新内容"
            }
            store.savePendingBanner(AutonomousBanner(text, last.route, last.contact,
                last.at, last.personaId))
        }
        return results
    }


    /**
     * 会话自主聊天：按人设单独频率主动往主会话发一条（appendChat 负责落盘，
     * 返回 false 视为失败重试）。错过只补 1 条，不刷屏。
     */
    suspend fun runDueChat(
        context: Context,
        library: ContextLibrary,
        sessions: List<ChatSession>,
        forcePersonaId: String? = null,
        stillEnabled: (String) -> Boolean = { true },
        appendChat: suspend (PersonaProfile, String) -> Boolean,
        reply: suspend (PersonaProfile, List<ChatMessage>) -> String,
    ): List<AutonomousResult> {
        val store = AutonomousStore(context)
        val results = mutableListOf<AutonomousResult>()
        for (persona in library.personas.filter {
            it.autonomousChatEnabled || it.id == forcePersonaId }) {
            val key = "chat_${persona.id}"
            val now = System.currentTimeMillis()
            val intervalMs = persona.autonomousChatIntervalMinutes * 60_000L
            val due = persona.id == forcePersonaId || (now >= store.retryAfter(key) &&
                (store.lastAt(key) <= 0L || now - store.lastAt(key) >= intervalMs))
            if (!due || !store.claim(key, now)) continue
            try {
                val text = generate(persona, AutonomousKind.CHAT, store, sessions, reply)
                if (persona.id != forcePersonaId && !stillEnabled(persona.id)) continue
                if (!appendChat(persona, text)) throw IllegalStateException("会话暂时不可用。")
                store.setLastAt(key, System.currentTimeMillis())
                store.setRetryAfter(key, 0L)
                store.setLastError(key, "")
                store.addHistory(persona.id, "会话聊天：${text.replace('\n', ' ').take(60)}")
                store.addHash(persona.id, hashOf(text))
                val result = AutonomousResult(persona.id, persona.name.ifBlank { "TA" },
                    AutonomousKind.CHAT, "chat", null, System.currentTimeMillis())
                results += result
                store.savePendingBanner(AutonomousBanner(
                    "${result.personaName} ${AutonomousKind.CHAT.bannerVerb}",
                    "chat", null, result.at, persona.id))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                store.setRetryAfter(key,
                    System.currentTimeMillis() + retryDelayMs(e, intervalMs))
                store.setLastError(key,
                    e.message?.takeIf { it.isNotBlank() } ?: "自主聊天没能发出去，会自动重试。")
            } finally {
                store.release(key)
            }
        }
        return results
    }

    /** 真调模型生成一轮；与已生成内容一字不差时换角度重试一次，仍重复则抛错跳过。 */
    private suspend fun generate(
        persona: PersonaProfile, kind: AutonomousKind, store: AutonomousStore,
        sessions: List<ChatSession>,
        reply: suspend (PersonaProfile, List<ChatMessage>) -> String,
    ): String {
        var lastText = ""
        repeat(2) { attempt ->
            val raw = reply(persona, buildPrompt(persona, kind, store, sessions, attempt)).trim()
            val text = clean(raw, kind)
            if (text.isBlank()) throw IllegalStateException("模型没有生成内容，请稍后再试。")
            lastText = text
            if (hashOf(text) !in store.hashes(persona.id)) return text
        }
        throw IllegalStateException("生成内容与之前重复，已跳过这一轮。")
    }

    private fun buildPrompt(
        persona: PersonaProfile, kind: AutonomousKind, store: AutonomousStore,
        sessions: List<ChatSession>, attempt: Int,
    ): List<ChatMessage> {
        val name = persona.name.ifBlank { "TA" }
        val nowText = SimpleDateFormat("yyyy年M月d日 EEEE HH:mm", Locale.CHINA)
            .format(Date())
        val task = when (kind) {
            AutonomousKind.NOTE ->
                "在自己的小手机笔记 app 里写一篇私人笔记：第一人称，120-260 字，" +
                "真实细腻，像随手记下的心里话，可以提到和主人相处的小事或自己此刻的想法。"
            AutonomousKind.DIARY ->
                "在自己的小手机里写一篇今天的日记：第一人称，100-220 字，" +
                "记今天的心情和发生的小事，语气是写给自己看的。"
            AutonomousKind.WECHAT ->
                "主动给主人发微信消息：1-3 条，每条单独一行，每条不超过 40 字，" +
                "口语自然，像真人随手发的，可以分享此刻在想什么、看到什么，或轻轻惦记主人。" +
                "不要加引号、不要编号、不要解释。"
            AutonomousKind.FEED ->
                "发一条自己的动态：30-80 字，一段话，像朋友圈随手发的，" +
                "可以是此刻的心情、看到的风景或一句感慨，不要带话题标签。"
            AutonomousKind.CHAT ->
                "主动在会话里找主人聊天：像真人突然想起主人一样自然开口，" +
                "1-3 句、40-120 字，可以分享此刻在想什么、惦记主人或轻轻抛一个话题，" +
                "不要像客服开场白，不要加引号、不要编号、不要解释。"
        }
        val angles = listOf("从今天的时间和天气感切入", "从最近和主人聊过的一件小事切入",
            "从自己一个小小的愿望切入", "从此刻安静下来的心情切入",
            "从一个具体的日常细节切入", "从对明天的一点期待切入")
        val angle = angles[(System.currentTimeMillis() / 60_000L + attempt * 3 +
            kind.ordinal).toInt().mod(angles.size)]
        val memory = recentChatMemory(sessions)
        val history = store.history(persona.id)
        val user = StringBuilder()
        user.append("现在是").append(nowText).append("。主人暂时没有和你对话，")
            .append("你在自己的小手机里自主活动。\n任务：").append(task)
            .append("\n这次").append(angle).append("，内容要具体、有画面感，不要空泛套话。")
        if (memory.isNotBlank())
            user.append("\n\n【你和主人最近的聊天（供你自然接上，不要复述）】\n").append(memory)
        if (history.isNotEmpty())
            user.append("\n\n【你最近已经写过这些，不要重复相同内容和说法】\n")
                .append(history.joinToString("\n") { "- $it" })
        if (attempt > 0) user.append("\n\n注意：刚才写的内容和之前重复了，这次换一个完全不同的角度和说法。")
        user.append("\n\n只输出正文，不要标题、不要解释、不要提自己是 AI 或系统提示。")
        return listOf(
            ChatMessage(role = "system", content =
                "你是「$name」本人，正在自己的小手机里生活和记录。" +
                "完全按你的人设说话和思考，内容真实自然，像真人随手写下的。"),
            ChatMessage(role = "user", content = user.toString()),
        )
    }

    /** 最近一段对话的尾部（记忆），截断防提示词过长。 */
    private fun recentChatMemory(sessions: List<ChatSession>): String {
        val session = sessions.filter { !it.isEditSnapshot && it.messages.isNotEmpty() }
            .maxByOrNull { it.updatedAt } ?: return ""
        return session.messages
            .filter { (it.role == "user" || it.role == "assistant") && it.content.isNotBlank() }
            .takeLast(10)
            .joinToString("\n") {
                "${if (it.role == "user") "主人" else "你"}：${it.content.trim().take(200)}"
            }
    }

    private fun clean(raw: String, kind: AutonomousKind): String {
        var text = raw.replace("```", " ").trim()
        // 非会话内容（笔记/日记/微信/动态）不执行锁手机决定，标记直接剥掉不落盘；
        // 会话自主聊天保留标记，交给 appendChat 的 applyDecision 执行。
        if (kind != AutonomousKind.CHAT) text = PhoneLock.stripMarkers(text)
        // 去掉模型偶尔加的整段引号
        if (text.length > 2 && text.first() == '“' && text.last() == '”')
            text = text.substring(1, text.length - 1).trim()
        return when (kind) {
            AutonomousKind.WECHAT -> text.lineSequence()
                .map { it.trim().trim('“', '”', '"') }
                .filter { it.isNotBlank() }.take(3)
                .joinToString("\n") { it.take(120) }
            AutonomousKind.CHAT -> {
                // 正文限 3 行，但锁/解锁标记不能被行数截掉：单独保留到末尾。
                val marker = Regex("\\[\\[\\s*(?:锁手机\\s*(?:[:：]\\s*\\d{1,3}\\s*(?:分钟)?)?|解锁手机)\\s*]]")
                    .findAll(text).lastOrNull()?.value.orEmpty()
                val body = PhoneLock.stripMarkers(text).lineSequence()
                    .map { it.trim().trim('“', '”', '"') }
                    .filter { it.isNotBlank() }.take(3)
                    .joinToString("\n") { it.take(120) }
                if (marker.isBlank()) body else body + "\n" + marker
            }
            else -> text.take(1500)
        }
    }

    private fun hashOf(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.replace(Regex("\\s+"), "").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** 写入小手机对应 app（没有就先建图标），时间戳为真实生成时刻。 */
    private fun write(
        phone: PhoneStore, persona: PersonaProfile,
        kind: AutonomousKind, text: String,
    ): AutonomousResult {
        val name = persona.name.ifBlank { "TA" }
        val now = System.currentTimeMillis()
        return when (kind) {
            AutonomousKind.CHAT ->
                AutonomousResult(persona.id, name, kind, "chat", null, now)
            AutonomousKind.NOTE -> {
                val app = ensureApp(phone, persona, "note", "笔记", "note")
                val entries = phone.load("ai_notes_${app.id}") ?: emptyList()
                phone.save("ai_notes_${app.id}",
                    (listOf(PhoneEntry(text = "$name|$text", at = now)) + entries).take(200))
                AutonomousResult(persona.id, name, kind, "ai:${app.id}", null, now)
            }
            AutonomousKind.DIARY -> {
                val key = "ta_${persona.id}_diary"
                val entries = phone.load(key) ?: emptyList()
                phone.save(key, (listOf(PhoneEntry(text = text, at = now)) + entries).take(200))
                AutonomousResult(persona.id, name, kind, "taDiary", null, now)
            }
            AutonomousKind.FEED -> {
                val key = "ta_${persona.id}_feed"
                val entries = phone.load(key) ?: emptyList()
                phone.save(key, (listOf(PhoneEntry(text = text, at = now)) + entries).take(200))
                AutonomousResult(persona.id, name, kind, "taFeed", null, now)
            }
            AutonomousKind.WECHAT -> {
                val app = ensureApp(phone, persona, "wechat", "微信", "wechat")
                val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
                val storeKey = "wx_${app.id}_${persona.id}"
                val existing = runCatching { JSONArray(phone.note(storeKey)) }
                    .getOrDefault(JSONArray())
                lines.forEachIndexed { i, line ->
                    existing.put(JSONObject().put("mine", false)
                        .put("text", line).put("at", now + i * 1000L))
                }
                // 只留最近 200 条
                val trimmed = JSONArray()
                for (i in maxOf(0, existing.length() - 200) until existing.length())
                    trimmed.put(existing.optJSONObject(i))
                phone.saveNote(storeKey, trimmed.toString())
                updateWeChatItem(phone, persona, app, name, lines.firstOrNull().orEmpty(), now)
                AutonomousResult(persona.id, name, kind, "ai:${app.id}", name, now)
            }
        }
    }

    /** TA 小手机里找对应类型 app，没有就新建一个（图标立刻出现在桌面）。 */
    private fun ensureApp(
        phone: PhoneStore, persona: PersonaProfile,
        type: String, appName: String, icon: String,
    ): MiniPhoneApp {
        val owner = "ta_${persona.id}"
        val apps = phone.loadAiApps(owner)
        val aliases = when (type) {
            "note" -> setOf("note", "notes")
            "wechat" -> setOf("wechat", "chat")
            else -> setOf(type)
        }
        apps.firstOrNull { it.type in aliases }?.let { return it }
        val app = MiniPhoneApp(name = appName, icon = icon, type = type,
            content = JSONObject().put("title", appName).put("body", "")
                .put("items", JSONArray()))
        phone.saveAiApps(owner, apps + app)
        return app
    }

    /** 假微信会话列表里把人设联系人的最后一条/时间更新成刚发的。 */
    private fun updateWeChatItem(
        phone: PhoneStore, persona: PersonaProfile, app: MiniPhoneApp,
        contact: String, lastLine: String, at: Long,
    ) {
        val owner = "ta_${persona.id}"
        val apps = phone.loadAiApps(owner)
        val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(at))
        val updated = apps.map { current ->
            if (current.id != app.id) current else {
                val items = current.content.optJSONArray("items") ?: JSONArray()
                var found = false
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optString("title") == contact) {
                        item.put("subtitle", lastLine.take(60)).put("time", time)
                        found = true
                    }
                }
                if (!found) {
                    val next = JSONArray().put(JSONObject().put("title", contact)
                        .put("subtitle", lastLine.take(60)).put("time", time))
                    for (i in 0 until items.length()) next.put(items.optJSONObject(i))
                    current.content.put("items", next)
                } else current.content.put("items", items)
                current
            }
        }
        phone.saveAiApps(owner, updated)
    }
}

/** 收集一次流式回复全文（前台/后台共用）。 */
internal suspend fun collectChatReply(
    engine: ChatEngine, request: ChatRequest, credential: String,
): String {
    val answer = StringBuilder()
    var completed = false
    engine.stream(request, credential) { event ->
        when (event) {
            is ChatEvent.Text -> answer.append(event.value)
            is ChatEvent.Completed -> {
                if (event.finish != "stop") throw AppFailure(event.finish, when (event.finish) {
                    "length" -> "模型达到输出长度限制。"
                    "content_filter" -> "上游模型过滤了回复。"
                    else -> "模型回复尚未正常结束。"
                })
                completed = true
            }
            else -> {}
        }
    }
    if (!completed) throw AppFailure("incomplete", "连接在回复完成前结束。")
    return answer.toString()
}

/** 后台尽力调度：有人设开启自主模式才排周期检查，全部关闭则取消。 */
internal object AutonomousScheduler {
    private const val UNIQUE = "amore.autonomous.v1"

    fun configure(context: Context, library: ContextLibrary) {
        val app = context.applicationContext
        val schedule = library.personas.filter { it.autonomousEnabled }
            .associate { it.id to it.autonomousIntervalMinutes }
        val chatSchedule = library.personas.filter { it.autonomousChatEnabled }
            .associate { it.id to it.autonomousChatIntervalMinutes }
        AutonomousStore(app).saveSchedule(schedule)
        AutonomousStore(app).saveChatSchedule(chatSchedule)
        val manager = WorkManager.getInstance(app)
        if (schedule.isEmpty() && chatSchedule.isEmpty()) {
            manager.cancelUniqueWork(UNIQUE)
            return
        }
        // 系统周期任务最短 15 分钟；UPDATE 让改间隔/新开启立刻按新周期排，
        // 旧 KEEP 会一直沿用第一次的周期，主动消息像没生效。
        val work = PeriodicWorkRequestBuilder<AutonomousWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, work)
    }
}

/**
 * 后台自主生成（尽力而为）：系统按周期唤醒，先用本地快照判到期，
 * 到期才读归档+走当前模型通道生成；任何失败静默，下次/打开 App 再试。
 */
class AutonomousWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        return try {
            val store = AutonomousStore(app)
            val now = System.currentTimeMillis()
            val anyDue = store.schedule().any { (id, minutes) ->
                now >= store.retryAfter(id) &&
                    (store.lastAt(id) <= 0L || now - store.lastAt(id) >= minutes * 60_000L)
            } || store.chatSchedule().any { (id, minutes) ->
                val key = "chat_$id"
                now >= store.retryAfter(key) &&
                    (store.lastAt(key) <= 0L || now - store.lastAt(key) >= minutes * 60_000L)
            }
            if (!anyDue || isStopped) return Result.success()
            val archive = LocalArchiveRepository(app).load()
            val library = ContextLibrary.decode(archive.preferences.contextJson)
            if (library.personas.none { it.autonomousEnabled || it.autonomousChatEnabled }) return Result.success()
            val secrets = AndroidSecretStore(app)
            val api = HttpAmoreApi(app)
            val engine = HttpChatEngine(app)
            // 只有会话自主聊天注入锁手机权利；小手机内容生成不注入。
            fun replyFor(phoneLock: Boolean):
                suspend (PersonaProfile, List<ChatMessage>) -> String = { persona, history ->
                val selectedId = archive.preferences.selectedModelId
                var model = archive.models.firstOrNull { it.id == selectedId }
                var credential = model?.let { secrets.modelKey(it.id) }.orEmpty()
                if (model == null) {
                    // 当前选的是服务器模型：用已保存登录拉模型列表（令牌过期则本轮失败，
                    // 打开 App 前台 loop 会用刷新后的令牌补跑）。
                    val token = secrets.loadSession()?.token.orEmpty()
                    if (token.isBlank()) throw AppFailure("config", "请先登录并选择可用模型。")
                    model = api.serverModels(token).firstOrNull { it.id == selectedId }
                        ?: throw AppFailure("config", "请先选择可用模型。")
                    credential = token
                }
                val resolvedModel = model
                    ?: throw AppFailure("config", "请先选择可用模型。")
                if (credential.isBlank())
                    throw AppFailure("config", "此模型没有已保存的 API Key，请在设置中填写。")
                val engineOn = archive.preferences.personaEngine && persona.engineEnabled
                val libraryPrompt = ContextLibrary(
                    personas = listOf(persona), worldBooks = library.worldBooks,
                    selectedPersonaId = persona.id,
                ).injectionText(history.lastOrNull { it.role == "user" }?.content.orEmpty(),
                    archive.sessions, archive.selectedSessionId, System.currentTimeMillis(),
                    engineEnabled = engineOn, includePhoneLock = phoneLock)
                collectChatReply(engine, ChatRequest(resolvedModel, history,
                    thinking = false, search = false, libraryPrompt = libraryPrompt,
                    personaEngine = engineOn,
                    maxTokens = if (engineOn) 1024 else null), credential)
            }
            AutonomousEngine.runDue(app, library, archive.sessions, reply = replyFor(false))
            AutonomousEngine.runDueChat(app, library, archive.sessions,
                appendChat = { persona, rawText ->
                    val freshLib = ContextLibrary.decode(
                        LocalArchiveRepository(app).load().preferences.contextJson)
                    val fresh = freshLib.personas.firstOrNull { it.id == persona.id }
                    if (fresh?.autonomousChatEnabled != true) return@runDueChat false
                    val applied = PhoneLock.applyDecision(app, fresh, rawText)
                    val text = applied.ifBlank {
                        if (PhoneLock.parseDecision(rawText) is PhoneLock.Decision.Lock)
                            "手机锁住了。" else applied
                    }
                    // 落盘前重读归档，避免覆盖前台刚写入的内容。
                    val repo = LocalArchiveRepository(app)
                    val archiveNow = repo.load()
                    val target = archiveNow.sessions.firstOrNull {
                        it.id == archiveNow.selectedSessionId && it.personaId == persona.id }
                        ?: archiveNow.sessions.filter { !it.isEditSnapshot && it.personaId == persona.id }
                            .maxByOrNull { it.updatedAt }
                    val message = ChatMessage(role = "assistant", content = text)
                    val sessions = if (target == null) {
                        listOf(ChatSession(title = persona.name.ifBlank { "TA" },
                            messages = listOf(message), personaId = persona.id))
                    } else archiveNow.sessions.map {
                        if (it.id == target.id) it.copy(messages = it.messages + message,
                            updatedAt = System.currentTimeMillis()) else it
                    }
                    repo.save(archiveNow.copy(sessions = sessions,
                        selectedSessionId = target?.id ?: sessions.first().id))
                    true
                }, reply = replyFor(true))
            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Result.success() // 静默：前台 loop / 下个周期重试
        }
    }
}
