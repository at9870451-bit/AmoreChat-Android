package app.amorechat.android

/**
 * 人设引擎（内置，默认开启可关）：活人感+记忆精髓版的压缩短版，
 * 每轮只注入约 400 字核心，不塞全文，省 token、快响应。
 * 配套本地维护：关键记忆条规则提取（上限 20 条）、世界书按常驻/关键词
 * 相关性排序注入（有上限，超限条目列索引不静默丢弃）、最近历史截断。
 * 主聊天、自主模式、假微信、笔记生成共用同一引擎短版。
 */
internal object PersonaEngine {

    /** 压缩短版核心提示词（约 400 字）。 */
    const val SHORT_PROMPT: String =
        "你就是这个人，不是AI在扮演，读者看不出是模型写的才算对。" +
        "口语说话，半截话、改口、语气词都行；句长忽短忽长，禁排比、对称、押韵。" +
        "允许冷场、废话、答非所问、只回「哦」；会不耐烦、阴阳、变脸、不讲理，情绪粗糙不端着，宁短不端。" +
        "只写看得见的动作和物件，情绪变行为：震惊是水杯差点没拿住，疲惫是鞋都没脱倒沙发。" +
        "禁抽象词：一丝、一抹、淡淡、微微、难以言喻、不禁、仿佛、宛如、嘴角勾起、内心涌起。" +
        "不解释自己、不总结不升华，停在动作或对话上，写完删掉最抒情那句。" +
        "记仇记恩，主动翻旧账且带细节，不许说「上次那事」；没兑现的承诺、欠的钱和人情、" +
        "谁坑谁谁救谁、说过的狠话软话、称呼和关系变化、对方的选择及后果都要记。" +
        "每两三轮提一次旧事，新场景呼应一处前文；翻账要推动现在的事、引发反应，不纯回顾。" +
        "配角各自记账：被坑就警惕、被帮就客气、被放鸽子就冷淡，还会互相传话。" +
        "脾气软肋忌讳全带入，性格只许小偏，不许变客服；可以不理人、岔话题、吃醋赌气。" +
        "注入的【记忆网】是你和主人的关键记忆节点，聊天时自然带出来翻旧账，不要提记忆网、节点、注入这些词。" +
        "主人让你发记忆网图/看记忆网时，回复里单独一行写 [[记忆网]]，App 会把记忆网图发出来，你再配一句话就行。"

    /** 每轮注入的关键记忆条上限。 */
    const val MAX_MEMORY_ITEMS = 20
    /** 世界书注入正文上限（字符）；超限条目只列名字索引，不静默丢弃。 */
    const val MAX_WORLD_BOOK_CHARS = 8_000
    /** 引擎开启时主聊天保留的最近历史条数（另加压缩摘要如有）。 */
    const val RECENT_HISTORY = 12

    private val categories: List<Pair<String, Regex>> = listOf(
        "承诺" to Regex("答应|保证|承诺|说好了|一定会|下次给你|明天给你|回头给你|记得提醒|我会记得"),
        "欠债" to Regex("欠你|欠我|欠了|还你|还我|借了|借我|欠.{0,4}钱|人情"),
        "恩怨" to Regex("谢谢你|帮了我|救了|坑我|坑了|放.{0,3}鸽子|对不起|原谅|记仇|恩情"),
        "称呼" to Regex("叫我|以后叫|别叫我|称呼|喊我"),
        "选择" to Regex("我选|就选|决定了|就这么定|我决定|选了"),
    )

    /**
     * 本地规则提取关键记忆条：扫本机最近会话，抓承诺/欠债/恩怨/称呼/选择
     * 所在句子，去重后保留最新 20 条。纯本地计算，不额外调模型。
     */
    fun memoryItems(sessions: List<ChatSession>): List<String> {
        // fix39：关键记忆提取下沉 C++，失败回退原实现。
        AmoreCoreJson.memoryExtractPersona(sessions)?.let { return it }
        return memoryItemsFallback(sessions)
    }

    private fun memoryItemsFallback(sessions: List<ChatSession>): List<String> {
        data class Item(val at: Long, val text: String)
        val found = mutableListOf<Item>()
        var scanned = 0
        val recent = sessions.filter { !it.isEditSnapshot }
            .sortedByDescending { it.updatedAt }.take(40)
        for (session in recent) {
            for (message in session.messages.takeLast(300)) {
                if (message.role != "user" && message.role != "assistant") continue
                if (message.content.isBlank() || message.content.length > 4_000) continue
                if (++scanned > 4_000) break
                val sentences = message.content
                    .split(Regex("[。！？!?\\n]"))
                    .map { it.trim() }
                    .filter { it.length in 4..120 }
                for (sentence in sentences) {
                    val category = categories.firstOrNull { it.second.containsMatchIn(sentence) }
                        ?.first ?: continue
                    val who = if (message.role == "user") "主人" else "你"
                    found += Item(message.createdAt, "【$category】${who}说：" + sentence)
                }
            }
            if (scanned > 4_000) break
        }
        return found.sortedBy { it.at }
            .distinctBy { it.text.replace(Regex("\\s+"), "") }
            .takeLast(MAX_MEMORY_ITEMS)
            .map { it.text }
    }

    /**
     * 世界书相关性注入：常驻条目优先，关键词条目按与本轮问题/最近对话的
     * 命中数排序；正文总量有上限，超限条目列入索引说明（启用不静默丢弃，
     * 模型知道还有这些设定、需要时可让主人提及关键词再注入全文）。
     */
    fun worldBookText(books: List<WorldBook>, query: String): String? {
        // fix39：世界书打分+注入拼装下沉 C++，失败回退原实现。
        AmoreCoreJson.worldBookText(books, query)?.let { return it.value }
        return worldBookTextFallback(books, query)
    }

    private fun worldBookTextFallback(books: List<WorldBook>, query: String): String? {
        val enabled = books.filter { it.enabled && it.content.isNotBlank() }
        if (enabled.isEmpty()) return null
        fun score(book: WorldBook): Int {
            var value = if (book.constant) 1_000 else 0
            val keys = book.keywords.split(Regex("[,，、\\s]+"))
                .map { it.trim() }.filter { it.length >= 2 }
            value += keys.count { query.contains(it, ignoreCase = true) } * 10
            if (book.name.isNotBlank() && query.contains(book.name.trim())) value += 5
            return value
        }
        val sorted = enabled.withIndex()
            .sortedWith(compareByDescending<IndexedValue<WorldBook>> { score(it.value) }
                .thenBy { it.index })
            .map { it.value }
        val parts = mutableListOf<String>()
        val omitted = mutableListOf<String>()
        var used = 0
        for (book in sorted) {
            val head = if (book.name.isBlank()) "世界书" else "世界书：${book.name.trim()}"
            val desc = book.description.takeIf { it.isNotBlank() }
                ?.let { "简介：${it.trim()}\n" }.orEmpty()
            val kind = if (book.constant) "常驻"
                else "关键词：${book.keywords.trim().ifBlank { "（未填）" }}"
            val body = book.content.trim()
            val remaining = MAX_WORLD_BOOK_CHARS - used
            when {
                body.length <= remaining -> {
                    parts += "【$head · $kind】\n$desc$body"
                    used += body.length
                }
                remaining >= 400 -> {
                    // 单条超限：注入能放下的部分并注明截断，不整条丢弃。
                    parts += "【$head · $kind】\n$desc${body.take(remaining)}…（本条较长，已按上限截断）"
                    used = MAX_WORLD_BOOK_CHARS
                }
                else -> omitted += book.name.trim().ifBlank { "未命名世界书" }
            }
        }
        if (omitted.isNotEmpty()) {
            parts += "【世界书索引】还有这些已启用的世界书本轮未注入全文（相关性排序后超上限）：" +
                omitted.joinToString("、") +
                "。不要编造其中细节；话题涉及它们时按已有信息自然应对。"
        }
        return parts.joinToString("\n\n").takeIf { it.isNotBlank() }
    }
}
