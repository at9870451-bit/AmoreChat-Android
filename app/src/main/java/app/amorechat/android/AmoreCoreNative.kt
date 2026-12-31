package app.amorechat.android

/**
 * amore_core 共享 C++ 核心的 Kotlin 宿主桥（fix38，与 iOS 同一份
 * amore_core 源码，工程内副本 app/src/main/cpp/amore/）。
 * 下沉：Token 估算批量+容量截断、锁标记 parse/strip/流式可见、
 * 摘要 clean/finish、ZIP JSON 转义字节环+CRC32。
 * fix39 起记忆网主路径（提取/召回/建图）、Markdown 切分、
 * 历史搜索等 JSON 进出 API 见文件尾 AmoreCoreJson；召回语义
 * 双端统一（安卓基分+topics 子串/重叠+图邻居加分）。
 * 任何 native 失败（库加载不了/非法 UTF-8/异常）返回 null，
 * 调用方自动回退原 Kotlin 实现，原实现全部保留。
 */
internal object AmoreCoreNative {
    external fun nativeTokensBatch(packed: ByteArray, lens: IntArray): LongArray?
    external fun nativeFitCapacity(costs: LongArray, isAssistant: BooleanArray,
        hasHead: Boolean, capacity: Long, reserve: Long): BooleanArray?
    external fun nativeTransform(op: Int, mode: Int, input: ByteArray): ByteArray?
    external fun nativeTransformBatch(op: Int, mode: Int, packed: ByteArray,
        lens: IntArray, outLens: IntArray): ByteArray?
    external fun nativeLockParse(mode: Int, input: ByteArray): IntArray?
    external fun nativeSummaryFinish(text: ByteArray, review: Boolean, title: ByteArray,
        rolesPacked: ByteArray, roleLens: IntArray, contentsPacked: ByteArray,
        contentLens: IntArray, isUser: BooleanArray): ByteArray?
    external fun nativeJsonEscape(input: ByteArray, offset: Int, length: Int): ByteArray?
    external fun nativeCrc32(input: ByteArray, offset: Int, length: Int, state: Int): Int
    /** fix39 JSON 进出分发，op 见 AmoreCoreJson；失败返回 null。 */
    external fun nativeJson(op: Int, input: ByteArray): ByteArray?
}

internal object AmoreCore {
    const val OP_LOCK_STRIP = 0
    const val OP_LOCK_VISIBLE = 1
    const val OP_SUMMARY_CLEAN = 2
    const val OP_STRIP_MEMORY = 3
    const val OP_STRIP_MEMORY_MEDIA = 4
    const val MODE_ANDROID = 0

    /** 与农场核心同一 .so；加载失败则全程回退原实现。 */
    val available: Boolean by lazy {
        runCatching { System.loadLibrary("peachfarm") }.isSuccess
    }

    private fun pack(texts: List<String>): Pair<ByteArray, IntArray> {
        val parts = texts.map { it.toByteArray(Charsets.UTF_8) }
        val lens = IntArray(parts.size) { parts[it].size }
        val packed = ByteArray(lens.sum())
        var at = 0
        for (part in parts) { part.copyInto(packed, at); at += part.size }
        return packed to lens
    }

    /** 批量 token 估算：一次跨桥传全部文本。 */
    fun tokensBatch(texts: List<String>): LongArray? {
        if (!available) return null
        return runCatching {
            val (packed, lens) = pack(texts)
            AmoreCoreNative.nativeTokensBatch(packed, lens)
        }.getOrNull()
    }

    fun fitCapacity(costs: LongArray, isAssistant: BooleanArray, hasHead: Boolean,
                    capacity: Int, reserve: Int): BooleanArray? {
        if (!available) return null
        return runCatching {
            AmoreCoreNative.nativeFitCapacity(costs, isAssistant, hasHead,
                capacity.toLong(), reserve.toLong())
        }.getOrNull()
    }

    fun transform(op: Int, text: String): String? {
        if (!available) return null
        return runCatching {
            AmoreCoreNative.nativeTransform(op, MODE_ANDROID,
                text.toByteArray(Charsets.UTF_8))?.toString(Charsets.UTF_8)
        }.getOrNull()
    }

    /** 批量 transform（如摘要 data 逐条清洗一次跨桥）。 */
    fun transformBatch(op: Int, texts: List<String>): List<String>? {
        if (!available) return null
        return runCatching {
            val (packed, lens) = pack(texts)
            val outLens = IntArray(texts.size)
            val out = AmoreCoreNative.nativeTransformBatch(op, MODE_ANDROID,
                packed, lens, outLens) ?: return null
            var at = 0
            List(texts.size) { i ->
                val s = out.copyOfRange(at, at + outLens[i]).toString(Charsets.UTF_8)
                at += outLens[i]
                s
            }
        }.getOrNull()
    }

    /** 返回 int[2]{kind 0无/1锁/2解锁, minutes}。 */
    fun lockParse(text: String): IntArray? {
        if (!available) return null
        return runCatching {
            AmoreCoreNative.nativeLockParse(MODE_ANDROID, text.toByteArray(Charsets.UTF_8))
        }.getOrNull()
    }

    fun summaryFinish(text: String, review: Boolean, title: String,
                      roles: List<String>, contents: List<String>,
                      isUser: BooleanArray): String? {
        if (!available) return null
        return runCatching {
            val (rolesPacked, roleLens) = pack(roles)
            val (contentsPacked, contentLens) = pack(contents)
            AmoreCoreNative.nativeSummaryFinish(
                text.toByteArray(Charsets.UTF_8), review,
                title.toByteArray(Charsets.UTF_8),
                rolesPacked, roleLens, contentsPacked, contentLens, isUser,
            )?.toString(Charsets.UTF_8)
        }.getOrNull()
    }

    /** ZIP JSON 转义一块字节（线格式与原 Kotlin 逐字节一致）。 */
    fun jsonEscape(input: ByteArray, offset: Int, length: Int): ByteArray? {
        if (!available) return null
        return runCatching { AmoreCoreNative.nativeJsonEscape(input, offset, length) }
            .getOrNull()
    }

    /** CRC32 一块字节；state 未取反 running 值，初值 -1，结果取反。 */
    fun crc32(input: ByteArray, offset: Int, length: Int, state: Int): Int? {
        if (!available) return null
        return runCatching { AmoreCoreNative.nativeCrc32(input, offset, length, state) }
            .getOrNull()
    }
}

// ---- fix39：JSON 进出新 API（协议见共享核心 README） ----
// Markdown 切分/LaTeX/导入切分、历史搜索/长期记忆召回、记忆网
// 提取/召回/建图、世界书打分注入下沉 C++；失败返回 null，
// 调用方回退原 Kotlin 实现（原实现全部保留）。线路切换/模型
// 调用/TTS/账号留宿主，不在此桥内。
internal object AmoreJson {
    /** JSON 字符串转义（孤代理写 \uXXXX 往返不丢）。 */
    fun esc(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (c in value) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\b' -> out.append("\\b")
            '\u000C' -> out.append("\\f")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c.code < 0x20 || c.isSurrogate())
                out.append("\\u%04x".format(c.code)) else out.append(c)
        }
        out.append('"')
        return out.toString()
    }

    fun sessions(sessions: List<ChatSession>, messages: (ChatMessage) -> String,
                 sessionExtra: (ChatSession) -> String = { "" }): String =
        sessions.joinToString(",", "[", "]") { session ->
            "{\"id\":${esc(session.id)},\"title\":${esc(session.title)}," +
                "\"personaId\":${esc(session.personaId)}," +
                "\"isEditSnapshot\":${session.isEditSnapshot}," +
                "\"updatedAt\":${session.updatedAt}${sessionExtra(session)}," +
                "\"messages\":${session.messages.joinToString(",", "[", "]", transform = messages)}}"
        }

    fun extractMessage(message: ChatMessage): String =
        "{\"role\":${esc(message.role)},\"status\":${esc(message.status)}," +
            "\"content\":${esc(message.content)},\"createdAt\":${message.createdAt}}"
}

internal object AmoreCoreJson {
    const val OP_MARKDOWN_SPLIT = 0
    const val OP_MARKDOWN_LATEX = 1
    const val OP_MARKDOWN_IMPORT = 2
    const val OP_HISTORY_SEARCH = 3
    const val OP_HISTORY_RECALL = 4
    const val OP_MEMORY_EXTRACT = 5
    const val OP_MEMORY_RECALL = 6
    const val OP_MEMORY_BUILD = 7
    const val OP_MEMORY_WORLDBOOK = 8

    class Box<T>(val value: T)

    fun call(op: Int, json: String): org.json.JSONObject? {
        if (!AmoreCore.available) return null
        return runCatching {
            AmoreCoreNative.nativeJson(op, json.toByteArray(Charsets.UTF_8))
                ?.let { org.json.JSONObject(it.toString(Charsets.UTF_8)) }
        }.getOrNull()
    }

    fun markdownCodeBlocks(text: String): List<Pair<String, String>>? {
        val root = call(OP_MARKDOWN_SPLIT, "{\"text\":${AmoreJson.esc(text)}}") ?: return null
        return runCatching {
            val blocks = root.getJSONArray("codeBlocks")
            List(blocks.length()) { i ->
                val block = blocks.getJSONObject(i)
                block.getString("language") to block.getString("code")
            }
        }.getOrNull()
    }

    /** 返回 source to (token -> Triple(text, color, scale))。 */
    fun latexPrepare(text: String): Pair<String, Map<String, Triple<String, Int?, Float>>>? {
        val root = call(OP_MARKDOWN_LATEX, "{\"text\":${AmoreJson.esc(text)}}") ?: return null
        return runCatching {
            val segments = root.getJSONArray("segments")
            val map = LinkedHashMap<String, Triple<String, Int?, Float>>()
            for (i in 0 until segments.length()) {
                val seg = segments.getJSONObject(i)
                map[seg.getString("token")] = Triple(
                    seg.getString("text"),
                    if (seg.isNull("color")) null else seg.getInt("color"),
                    seg.getDouble("scale").toFloat())
            }
            root.getString("source") to map
        }.getOrNull()
    }

    fun markdownImport(text: String, filename: String): org.json.JSONObject? =
        call(OP_MARKDOWN_IMPORT,
            "{\"text\":${AmoreJson.esc(text)},\"filename\":${AmoreJson.esc(filename)}}")

    /** 返回 (session 下标, message 下标) 列表，message=-1 为合成消息。 */
    fun historySearch(query: String, sessions: List<ChatSession>): List<Pair<Int, Int>>? {
        val json = "{\"query\":${AmoreJson.esc(query)}," +
            "\"now\":${System.currentTimeMillis()}," +
            "\"sessions\":${AmoreJson.sessions(sessions, { message ->
                "{\"content\":${AmoreJson.esc(message.content)}," +
                    "\"reasoning\":${AmoreJson.esc(message.reasoning)}," +
                    "\"createdAt\":${message.createdAt}}"
            })}}"
        val root = call(OP_HISTORY_SEARCH, json) ?: return null
        return runCatching {
            val results = root.getJSONArray("results")
            List(results.length()) { i ->
                val hit = results.getJSONObject(i)
                hit.getInt("session") to hit.getInt("message")
            }
        }.getOrNull()
    }

    fun historyRecall(query: String, currentId: String, count: Int,
                      sessions: List<ChatSession>): List<String>? {
        val json = "{\"query\":${AmoreJson.esc(query)}," +
            "\"currentId\":${AmoreJson.esc(currentId)},\"count\":$count," +
            "\"sessions\":${AmoreJson.sessions(sessions, { message ->
                "{\"role\":${AmoreJson.esc(message.role)}," +
                    "\"content\":${AmoreJson.esc(message.content)}}"
            })}}"
        val root = call(OP_HISTORY_RECALL, json) ?: return null
        return runCatching {
            val hits = root.getJSONArray("hits")
            List(hits.length()) { hits.getString(it) }
        }.getOrNull()
    }

    fun memoryExtractNet(sessions: List<ChatSession>, excludeSessionId: String,
                         personaId: String?): List<MemoryNet.Memory>? {
        val persona = personaId?.let { AmoreJson.esc(it) } ?: "null"
        val json = "{\"profile\":\"net\"," +
            "\"excludeSessionId\":${AmoreJson.esc(excludeSessionId)}," +
            "\"personaId\":$persona," +
            "\"sessions\":${AmoreJson.sessions(sessions, AmoreJson::extractMessage)}}"
        val root = call(OP_MEMORY_EXTRACT, json) ?: return null
        return runCatching {
            val memories = root.getJSONArray("memories")
            List(memories.length()) { i ->
                val m = memories.getJSONObject(i)
                MemoryNet.Memory(m.getString("category"), m.getString("who"),
                    m.getString("text"), m.getLong("at"))
            }
        }.getOrNull()
    }

    fun memoryExtractPersona(sessions: List<ChatSession>): List<String>? {
        val json = "{\"profile\":\"persona\"," +
            "\"sessions\":${AmoreJson.sessions(sessions, AmoreJson::extractMessage)}}"
        val root = call(OP_MEMORY_EXTRACT, json) ?: return null
        return runCatching {
            val items = root.getJSONArray("items")
            List(items.length()) { items.getString(it) }
        }.getOrNull()
    }

    /** 统一召回：返回 pool 下标（已按时间升序，注入顺序不变）。 */
    fun memoryRecall(query: String, pool: List<MemoryNet.Memory>,
                     limit: Int): List<Int>? {
        val memories = pool.joinToString(",", "[", "]") { m ->
            "{\"category\":${AmoreJson.esc(m.category)},\"who\":${AmoreJson.esc(m.who)}," +
                "\"text\":${AmoreJson.esc(m.text)},\"at\":${m.at}}"
        }
        val root = call(OP_MEMORY_RECALL,
            "{\"query\":${AmoreJson.esc(query)},\"limit\":$limit,\"memories\":$memories}")
            ?: return null
        return runCatching {
            val picked = root.getJSONArray("picked")
            List(picked.length()) { picked.getJSONObject(it).getInt("index") }
        }.getOrNull()
    }

    fun memoryBuild(pool: List<MemoryNet.Memory>, personaName: String,
                    worldBooks: List<WorldBook>): MemoryNet.Net? {
        val memories = pool.joinToString(",", "[", "]") { m ->
            "{\"category\":${AmoreJson.esc(m.category)},\"who\":${AmoreJson.esc(m.who)}," +
                "\"text\":${AmoreJson.esc(m.text)},\"at\":${m.at}}"
        }
        val books = worldBooks.joinToString(",", "[", "]") { book ->
            "{\"name\":${AmoreJson.esc(book.name)},\"enabled\":${book.enabled}}"
        }
        val root = call(OP_MEMORY_BUILD,
            "{\"personaName\":${AmoreJson.esc(personaName)}," +
                "\"memories\":$memories,\"worldBooks\":$books}") ?: return null
        return runCatching {
            val nodes = root.getJSONArray("nodes")
            val edges = root.getJSONArray("edges")
            MemoryNet.Net(
                List(nodes.length()) { i ->
                    val n = nodes.getJSONObject(i)
                    MemoryNet.Node(n.getString("id"), n.getString("label"),
                        n.getString("kind"), n.getString("detail"),
                        n.getLong("at"), n.getDouble("weight"))
                },
                List(edges.length()) { i ->
                    val e = edges.getJSONObject(i)
                    MemoryNet.Edge(e.getString("from"), e.getString("to"),
                        e.getString("label"))
                })
        }.getOrNull()
    }

    /** Box 包一层区分「C++ 成功且结果为 null」与「失败回退」。 */
    fun worldBookText(books: List<WorldBook>, query: String): Box<String?>? {
        val array = books.joinToString(",", "[", "]") { book ->
            "{\"name\":${AmoreJson.esc(book.name)}," +
                "\"description\":${AmoreJson.esc(book.description)}," +
                "\"content\":${AmoreJson.esc(book.content)}," +
                "\"enabled\":${book.enabled},\"keywords\":${AmoreJson.esc(book.keywords)}," +
                "\"constant\":${book.constant}}"
        }
        val root = call(OP_MEMORY_WORLDBOOK,
            "{\"query\":${AmoreJson.esc(query)},\"books\":$array}") ?: return null
        return runCatching {
            Box(if (root.isNull("text")) null else root.getString("text"))
        }.getOrNull()
    }
}
