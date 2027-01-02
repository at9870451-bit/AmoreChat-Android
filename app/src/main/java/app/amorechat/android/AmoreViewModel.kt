package app.amorechat.android

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Locale

class AmoreViewModel private constructor(application: Application,
    private val repository:ArchiveRepository,private val secrets:SecretStore,
    private val api:AmoreApi,private val engine:ChatEngine,
    private val leaseBegin:((()->Unit)->Unit),private val leaseEnd:()->Unit,
    private val io:kotlin.coroutines.CoroutineContext, private val compute:kotlin.coroutines.CoroutineContext,
    private val summaryEngine: ChatEngine,
    private val compressionEnabledOverride: Boolean? = null,
) : AndroidViewModel(application) {
    constructor(application:Application):this(application,LocalArchiveRepository(application),AndroidSecretStore(application),HttpAmoreApi(application),HttpChatEngine(application),
        { stop->ChatLeaseService.begin(application,stop) },{ ChatLeaseService.end(application) },Dispatchers.IO,Dispatchers.Default,HttpChatEngine(application))
    internal constructor(application:Application,repository:ArchiveRepository,secrets:SecretStore,api:AmoreApi,engine:ChatEngine,
        summaryEngine:ChatEngine=HttpChatEngine(application),compressionEnabledOverride:Boolean?=null):
        this(application,repository,secrets,api,engine,{ _-> },{},kotlin.coroutines.EmptyCoroutineContext,kotlin.coroutines.EmptyCoroutineContext,summaryEngine,compressionEnabledOverride)
    private val mutable = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = mutable.asStateFlow()
    private val saves = Channel<Archive>(Channel.CONFLATED)
    private val authMutex = Mutex()
    private val sideEngine: ChatEngine = HttpChatEngine(application)
    private val sideEngineMutex = Mutex()
    private var auth: AuthSession? = null
    private var accountGeneration = 0L
    private var chatJob: Job? = null
    private var liveGeneration = 0L
    /** fix47 语音通话：下一条回复强制语音形态（仍受人设语音总闸约束，
     *  人设关语音只回文字）；generate 消费后清掉，不影响普通聊天。 */
    private var forceVoiceNext = false
    private var accountJob: Job? = null
    private var archiveReady = false
    private var lastForeground = 0L
    private val summaries by lazy { OperitSummaryCoordinator(viewModelScope,summaryEngine,
        { id -> mutable.value.sessions.firstOrNull { it.id==id } }, { mutable.value.currentSessionId },
        { model -> if(model.server) token() else withContext(io) { secrets.modelKey(model.id) }.orEmpty() },
        { id, value -> updateSession(id) { it.copy(compaction=value) } },
        { id, text, running -> mutable.update { it.copy(summaryStatus=it.summaryStatus+(id to text),
            summaryRunning=if(running)it.summaryRunning+id else it.summaryRunning-id) } }, { accountGeneration }) }
    fun cancelSummary() = summaries.cancel()
    fun clearSummary() { mutable.value.current?.let { s -> summaries.clear(s.id); updateSession(s.id) { it.copy(compaction=null) } } }
    fun compressNow() {
        val s=mutable.value
        if(s.accountBusy) { notice("账号资料正在更新，请稍后手动压缩。");return }
        val model=s.selectedModel ?: run { notice("请先选择模型。");return }
        val chat=s.current ?: return
        summaries.start(chat.id,chat.messages,model,s.allModels,s.preferences,manual=true)
    }
    fun saveSummarySettings(model:ModelProfile, value:SummarySettings) {
        summaries.cancel()
        preferences { it.copy(summaryJson=SummaryPreferences.save(it.summaryJson,model,value)) }
    }
    fun saveSummaryRules(value:SummaryRules) {
        summaries.cancel()
        preferences { it.copy(summaryJson=SummaryPreferences.saveRules(it.summaryJson,value)) }
    }
    fun selectSummaryModel(id:String) {
        summaries.cancel()
        preferences { it.copy(summaryJson=SummaryPreferences.setSummaryModel(it.summaryJson,id)) }
    }

    init {
        viewModelScope.launch(io) {
            var lastPrune = 0L
            for (initial in saves) {
                delay(200)
                var latest = initial
                while (true) latest = saves.tryReceive().getOrNull() ?: break
                try {
                    repository.save(latest)
                    // Prune scans the media directory; once a minute is plenty
                    // (it only deletes files older than 24h).
                    val now = System.currentTimeMillis()
                    if (now - lastPrune >= 60_000) { lastPrune = now; repository.prune(latest) }
                }
                catch (_: Exception) { withContext(Dispatchers.Main) { notice("本机保存失败，请先导出记录并检查存储空间。") } }
            }
        }
        viewModelScope.launch {
            try {
                val archive = withContext(io) { repository.load() }
                mutable.value = mutable.value.copy(sessions = archive.sessions, models = archive.models,
                    preferences = archive.preferences, currentSessionId = archive.selectedSessionId, loading = false,
                    pendingAttachments=archive.sessions.firstOrNull { it.id==archive.selectedSessionId }?.draftAttachments.orEmpty())
                archiveReady = true
                if (mutable.value.current == null) newSession()
            } catch (e: Exception) {
                runCatching { ThemeManager.bind(getApplication()) }
                mutable.update { it.copy(loading = false, notice = safe(e, "本机归档无法读取；原文件未覆盖，请先备份。")) }
                return@launch // Never overwrite a corrupt original archive with an empty one.
            }
            try {
                auth = withContext(io) { secrets.loadSession() }
                // Cache only: the network refresh happens lazily when the theme
                // centre is opened, so startup (and unit tests) stay offline-safe.
                runCatching { ThemeManager.bind(getApplication()) }
                auth?.let { a -> mutable.update { it.copy(account = a.account, accountStatus = "本机账户快照，正在连接…") } }
            } catch (_: Exception) { notice("无法读取安全登录状态，请解锁设备后重新登录。") }
            launch { try { val config = api.publicConfig(); mutable.update { it.copy(config = config) } } catch (_: Exception) {} }
            // 远程公告：启动拉一次，未上线/失败静默（不弹错误、不崩）。
            launch { try {
                val list = api.announcements()
                val read = mutable.value.preferences.announcementsRead.split(',').toSet()
                mutable.update { it.copy(announcements = list.filter { a -> a.id !in read }) }
            } catch (_: Exception) {} }
            if (auth != null) refreshAccount()
            // 自主模式前台循环：打开先补跑错过轮次（上限 3 轮），之后每分钟检查到期。
            runCatching { AutonomousScheduler.configure(getApplication(), contextLibrary()) }
            runCatching { PhoneLock.sync(getApplication(), contextLibrary()) }
            launch {
                while (true) {
                    checkAutonomous()
                    // 自定义间隔可以短到 1 分钟：按最短间隔缩短检查周期，
                    // 没人开启时 1 分钟查一次足够，不空转耗电。
                    val shortest = contextLibrary().personas.flatMap {
                        listOfNotNull(
                            it.autonomousIntervalMinutes.takeIf { _ -> it.autonomousEnabled },
                            it.autonomousChatIntervalMinutes.takeIf { _ -> it.autonomousChatEnabled })
                    }.minOrNull()
                    delay(when {
                        shortest == null -> 60_000L
                        shortest <= 5 -> 15_000L
                        shortest <= 30 -> 30_000L
                        else -> 60_000L
                    })
                }
            }
        }
    }

    private fun safe(error: Throwable, fallback: String): String = (error as? AppFailure)?.message ?: fallback
    private fun notice(text: String) { mutable.update { it.copy(notice = text) } }
    fun dismissNotice() { mutable.update { it.copy(notice = "") } }
    private fun archive(): Archive = mutable.value.let { Archive(it.sessions,it.models,it.currentSessionId,it.preferences) }
    private fun persist() { if (archiveReady) saves.trySend(archive()) }
    private fun updateSession(id: String, persistNow: Boolean = true, change: (ChatSession) -> ChatSession) {
        // Index copy instead of mapping every session on each stream publish.
        mutable.update { s ->
            val at = s.sessions.indexOfFirst { it.id == id }
            if (at < 0) s else s.copy(sessions = s.sessions.toMutableList().also { it[at] = change(it[at]) })
        }
        if (persistNow) persist()
    }
    private fun message(session: String,id: String,persistNow: Boolean = true,change:(ChatMessage)->ChatMessage) =
        updateSession(session, persistNow) { s ->
            val at = s.messages.indexOfFirst { it.id == id }
            if (at < 0) s else s.copy(
                messages = s.messages.toMutableList().also { it[at] = change(it[at]) },
                updatedAt = System.currentTimeMillis())
        }
    private var draftSaveJob: Job? = null
    // The in-progress draft lives outside AppState: publishing it per keystroke
    // recomposed the whole chat page (transcript, header, tabs) for each
    // character. It is committed to the session after a short idle pause, and
    // flushed synchronously before send / session switches.
    private var pendingDraft: Pair<String, String>? = null
    fun currentDraft(): String {
        val s = mutable.value
        return pendingDraft?.takeIf { it.first == s.currentSessionId }?.second
            ?: s.current?.draft.orEmpty()
    }
    fun updateDraft(text: String) {
        val id = mutable.value.currentSessionId
        if (id.isBlank()) return
        pendingDraft = id to text
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch { delay(600); commitPendingDraft() }
    }
    private fun commitPendingDraft() {
        val (id, text) = pendingDraft ?: return
        pendingDraft = null
        draftSaveJob?.cancel(); draftSaveJob = null
        if (mutable.value.sessions.any { it.id == id && it.draft != text }) {
            updateSession(id, persistNow = false) { it.copy(draft = text) }
        }
        persist()
    }

    suspend fun membershipPlans(): List<MembershipPlan> = withContext(io) { api.membershipPlans() }
    suspend fun membershipProviders(): List<MembershipProvider> = withContext(io) { api.membershipProviders() }
    suspend fun createMembershipOrder(planId: Long, provider: String): MembershipOrder =
        writeOnce { api.createMembershipOrder(it, planId, provider) }
    suspend fun membershipOrder(orderNo: String): MembershipOrder =
        read { api.membershipOrder(it, orderNo) }
    // 人设/世界书 JSON 解析缓存：contextLibrary() 被自主检查、语音判断等
    // 高频调用，原文没变就复用同一份，不反复解析（流畅性）。
    @Volatile private var libraryCache: Pair<String, ContextLibrary>? = null
    fun contextLibrary(): ContextLibrary {
        val raw = mutable.value.preferences.contextJson
        libraryCache?.let { if (it.first == raw) return it.second }
        val decoded = ContextLibrary.decode(raw)
        libraryCache = raw to decoded
        return decoded
    }
    fun updateContextLibrary(library: ContextLibrary) {
        if (contextLibrary().decodeFailed) {
            // 先把损坏原文备份到独立键，之后才允许重建；空库仍禁止直接覆盖。
            val raw = mutable.value.preferences.contextJson
            val prefs = getApplication<Application>()
                .getSharedPreferences("amore_context_backup", android.content.Context.MODE_PRIVATE)
            if (raw.isNotBlank() && prefs.getString("corrupt_context_json", null) != raw)
                prefs.edit().putString("corrupt_context_json", raw)
                    .putLong("corrupt_context_at", System.currentTimeMillis()).apply()
            if (library.personas.isEmpty() && library.worldBooks.isEmpty()) {
                notice("人设/世界书数据解码失败，原文已备份，已阻止用空库覆盖。"); return
            }
            notice("人设/世界书原文已备份，现按新数据保存。")
        }
        // 刚开启或改了间隔：清掉旧计时，保存后立刻到期先发一轮。
        // 以前重新开启还要等旧 lastAt 走满整个间隔，像主动消息没生效。
        runCatching {
            val before = contextLibrary().personas.associateBy { it.id }
            val store = AutonomousStore(getApplication())
            library.personas.forEach { persona ->
                val old = before[persona.id]
                if (persona.autonomousEnabled &&
                    (old?.autonomousEnabled != true ||
                        old.autonomousIntervalMinutes != persona.autonomousIntervalMinutes))
                    store.resetTimer(persona.id)
                if (persona.autonomousChatEnabled &&
                    (old?.autonomousChatEnabled != true ||
                        old.autonomousChatIntervalMinutes != persona.autonomousChatIntervalMinutes))
                    store.resetTimer("chat_${persona.id}")
            }
        }
        preferences { it.copy(contextJson = library.encode()) }
        // 自主模式开关/频率变了：同步后台调度，并立刻检查一次（刚开启先生成一轮）。
        runCatching { AutonomousScheduler.configure(getApplication(), library) }
        runCatching { PhoneLock.sync(getApplication(), library) }
        checkAutonomous()
    }

    // ---------------- 自主模式循环引擎（前台） ----------------
    private val autonomousChecking = java.util.concurrent.atomic.AtomicBoolean(false)
    private val autonomousPending = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var autonomousPendingForce: String? = null
    @Volatile private var autonomousPendingForceChat = false

    /**
     * App 打开/回前台/切 tab/定时 loop 调用：到期就真调模型生成。
     * 会话自主聊天先跑（主动发信息不被小手机补跑 3 轮堵住）；
     * 正在检查时来的新请求不丢弃，排队在本轮结束后补跑。
     */
    fun checkAutonomous(forcePersonaId: String? = null, forceChat: Boolean = false) {
        if (mutable.value.loading) return
        if (!autonomousChecking.compareAndSet(false, true)) {
            autonomousPending.set(true)
            if (forcePersonaId != null) {
                autonomousPendingForce = forcePersonaId
                autonomousPendingForceChat = forceChat
            }
            return
        }
        viewModelScope.launch {
            try {
                refreshAutonomousBanner()
                val library = contextLibrary()
                if (forcePersonaId == null &&
                    library.personas.none { it.autonomousEnabled || it.autonomousChatEnabled })
                    return@launch
                if (mutable.value.generating && forcePersonaId == null) return@launch
                var chatResults: List<AutonomousResult> = emptyList()
                if (forcePersonaId == null || forceChat) {
                    chatResults = AutonomousEngine.runDueChat(
                        getApplication(), library, mutable.value.sessions,
                        forcePersonaId = if (forceChat) forcePersonaId else null,
                        stillEnabled = { id -> contextLibrary().personas.any {
                            it.id == id && it.autonomousChatEnabled } },
                        appendChat = { persona, rawText ->
                            val fresh = contextLibrary().personas.firstOrNull { it.id == persona.id }
                            if (fresh?.autonomousChatEnabled != true &&
                                !(forceChat && persona.id == forcePersonaId))
                                return@runDueChat false
                            val applied = PhoneLock.applyDecision(
                                getApplication(), fresh ?: persona, rawText)
                            if (persona.phoneLockEnabled &&
                                PhoneLock.parseDecision(rawText) is PhoneLock.Decision.Lock &&
                                !PhoneLock.canEnforce(getApplication()))
                                notice("TA 决定锁手机，但使用情况/悬浮窗权限没开齐，暂时拦不住其他 App。去人设里开齐权限。")
                            val text = applied.ifBlank {
                                if (PhoneLock.parseDecision(rawText) is PhoneLock.Decision.Lock)
                                    "手机锁住了。" else applied
                            }
                            if (text.isBlank()) return@runDueChat false
                            val target = mutable.value.current?.takeIf { it.personaId == persona.id }
                                ?: mutable.value.sessions.filter {
                                    !it.isEditSnapshot && it.personaId == persona.id }
                                    .maxByOrNull { it.updatedAt }
                            if (target == null) {
                                val created = ChatSession(
                                    title = persona.name.ifBlank { "TA" },
                                    messages = listOf(ChatMessage(
                                        role = "assistant", content = text)),
                                    personaId = persona.id)
                                mutable.update { it.copy(sessions = listOf(created) + it.sessions) }
                                persist(); true
                            } else {
                                updateSession(target.id) { s -> s.copy(
                                    messages = s.messages + ChatMessage(
                                        role = "assistant", content = text),
                                    updatedAt = System.currentTimeMillis()) }
                                true
                            }
                        }) { persona, history ->
                        autonomousReply(persona, history, library, phoneLock = true) }
                }
                var results: List<AutonomousResult> = emptyList()
                if (!forceChat) {
                    results = AutonomousEngine.runDue(
                        getApplication(), library, mutable.value.sessions, forcePersonaId,
                        stillEnabled = { id ->
                            contextLibrary().personas.any { it.id == id && it.autonomousEnabled }
                        }
                    ) { persona, history ->
                        autonomousReply(persona, history, library, phoneLock = false)
                    }
                }
                refreshAutonomousBanner()
                if (forcePersonaId != null && results.isEmpty() && chatResults.isEmpty()) {
                    val store = AutonomousStore(getApplication())
                    val error = store.lastError(
                        if (forceChat) "chat_$forcePersonaId" else forcePersonaId)
                    notice(error.ifBlank { "自主生成没能完成，请检查模型后重试。" })
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* 静默：引擎已记录失败并安排重试 */ }
            finally {
                autonomousChecking.set(false)
                if (autonomousPending.getAndSet(false)) {
                    val force = autonomousPendingForce
                    val forceChatNext = autonomousPendingForceChat
                    autonomousPendingForce = null
                    autonomousPendingForceChat = false
                    checkAutonomous(force, forceChatNext)
                }
            }
        }
    }

    /** 设置页「立即生成一次」：无视间隔生成一轮，结果走横幅提示。 */
    fun generateAutonomousNow(personaId: String) = checkAutonomous(personaId)

    /** 人设页「立即让 TA 发一条」：无视聊天频率，马上主动发一条到会话。 */
    fun generateAutonomousChatNow(personaId: String) =
        checkAutonomous(personaId, forceChat = true)

    /** 会话自主聊天状态文案（人设页显示上次主动发/失败原因）。 */
    fun autonomousChatStatus(personaId: String): String {
        val store = AutonomousStore(getApplication())
        val key = "chat_$personaId"
        val error = store.lastError(key)
        if (error.isNotBlank()) return "上次主动发信息失败：$error（会自动重试，也可点下面立即发一条）"
        val last = store.lastAt(key)
        if (last <= 0L) return "还没主动发过，开启并保存后会先发一条。"
        val time = java.text.SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
            .format(java.util.Date(last))
        return "上次主动发信息：$time"
    }

    /** 自主模式状态文案（设置页显示上次生成/失败原因）。 */
    fun autonomousStatus(personaId: String): String {
        val store = AutonomousStore(getApplication())
        val error = store.lastError(personaId)
        if (error.isNotBlank()) return "上次生成失败：$error（会自动重试，也可点「立即生成一次」）"
        val last = store.lastAt(personaId)
        if (last <= 0L) return "还没生成过，开启并保存后会先生成一轮。"
        val time = java.text.SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
            .format(java.util.Date(last))
        return "上次生成：$time"
    }

    private fun refreshAutonomousBanner() {
        val pending = AutonomousStore(getApplication()).pendingBanner() ?: return
        if (mutable.value.autonomousBanner?.at != pending.at) {
            mutable.update { it.copy(autonomousBanner = pending) }
            // 通知模式：自主动态走系统通知栏/悬浮横幅（安卓无灵动岛）。
            if (mutable.value.preferences.notifications)
                AmoreNotifications.notify(getApplication(), "AmoreChat", pending.text)
        }
    }

    /** AI 想查用户小手机：弹窗等用户同意/拒绝（同人设 10 分钟内不重复问）。 */
    fun maybeRequestPhoneCheck(persona: PersonaProfile?) {
        persona ?: return
        if (mutable.value.phoneCheckPersonaId.isNotBlank()) return
        val prefs = getApplication<Application>()
            .getSharedPreferences("amore_phone_check", android.content.Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("asked_${persona.id}", 0L) < 10 * 60 * 1000L) return
        prefs.edit().putLong("asked_${persona.id}", now).apply()
        mutable.update { it.copy(phoneCheckPersonaId = persona.id,
            phoneCheckPersonaName = persona.name.ifBlank { "TA" }, phoneCheckStage = 1) }
    }

    fun resolvePhoneCheck(agree: Boolean) {
        val name = mutable.value.phoneCheckPersonaName.ifBlank { "TA" }
        val id = mutable.value.phoneCheckPersonaId
        if (!agree) {
            mutable.update { it.copy(phoneCheckPersonaId = "", phoneCheckPersonaName = "",
                phoneCheckStage = 0) }
            return
        }
        // 同意：先播「拿走了你的手机」全屏，再切正在操作横幅。
        mutable.update { it.copy(phoneCheckStage = 2) }
        // 同意才读用户小手机：打开我的小手机给用户看，同时把本机摘要
        // 真发给当前模型，TA 的查后反应回当前会话。拒绝则上面已返回，
        // 不读、不发、什么都不给。
        val targetIdAtConsent = mutable.value.currentSessionId
        viewModelScope.launch {
            delay(1900)
            if (mutable.value.phoneCheckPersonaId != id || mutable.value.phoneCheckStage != 2)
                return@launch
            mutable.update { it.copy(phoneCheckStage = 3, phoneDeepLink =
                PhoneDeepLink("home", mine = true, personaId = id)) }
            try {
                val persona = contextLibrary().personas.firstOrNull { it.id == id }
                    ?: throw IllegalStateException("该人设已删除，未读取小手机")
                val summary = userPhoneSummary()
                val recent = mutable.value.current?.messages
                    ?.filter { it.content.isNotBlank() }?.takeLast(6).orEmpty()
                val rawReply = withTimeout(90_000) { autonomousReply(persona, recent + ChatMessage(role = "user",
                    content = "（系统提示：用户刚刚同意你检查 TA 的小手机。下面是 TA 小手机里" +
                        "真实存着的内容摘要，只根据这些说，不要编造没写的东西：" +
                        "\n$summary\n请以你的人设口吻，像刚查完手机一样自然地回用户几句，" +
                        "可以提一两个你真看到的细节。不要提系统提示，不要说自己是 AI。）"),
                    contextLibrary(), phoneLock = true) }.trim()
                // 查手机回复也是会话回复：锁/解锁决定在此执行，标记不进会话。
                if (mutable.value.phoneCheckPersonaId != id)
                    throw IllegalStateException("人设已切换，未继续查小手机")
                val reply = PhoneLock.applyDecision(getApplication(), persona, rawReply)
                    .ifBlank { if (PhoneLock.parseDecision(rawReply) is PhoneLock.Decision.Lock)
                        "手机锁住了。" else "" }
                if (reply.isBlank()) throw IllegalStateException("模型没回内容")
                val target = mutable.value.sessions.firstOrNull { it.id == targetIdAtConsent }
                    ?: mutable.value.sessions.filter { !it.isEditSnapshot && it.personaId == id }
                        .maxByOrNull { it.updatedAt }
                mutable.update { it.copy(phoneCheckPersonaId = "",
                    phoneCheckPersonaName = "", phoneCheckStage = 0) }
                if (target == null) notice("$name 看完了：$reply")
                else updateSession(target.id) { s -> s.copy(
                    messages = s.messages + ChatMessage(role = "assistant", content = reply),
                    updatedAt = System.currentTimeMillis()) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                mutable.update { it.copy(phoneCheckPersonaId = "",
                    phoneCheckPersonaName = "", phoneCheckStage = 0) }
                notice("$name 查小手机没成功：${e.message ?: "请检查模型后重试"}")
            }
        }
    }

    /** 用户小手机本机摘要（仅同意后调用）：日记/待办/专属空间 + 我的应用。 */
    private fun userPhoneSummary(): String {
        val store = PhoneStore(getApplication())
        fun entries(key: String, label: String): String {
            val list = store.load(key).orEmpty().takeLast(8)
            if (list.isEmpty()) return "$label：空"
            return "$label：\n" + list.joinToString("\n") {
                "- ${it.text.take(120)}" + if (it.done) "（已完成）" else ""
            }
        }
        val apps = store.loadAiApps("mine").take(12)
        val appsText = if (apps.isEmpty()) "我的应用：只有内置应用"
        else "我的应用：\n" + apps.joinToString("\n") { app ->
            val body = app.content.optString("body").take(160)
            val items = app.content.optJSONArray("items")?.let { arr ->
                (0 until minOf(arr.length(), 5)).mapNotNull { i ->
                    arr.optJSONObject(i)?.optString("title")?.takeIf { it.isNotBlank() }
                }.joinToString("、")
            }.orEmpty()
            val note = store.note(app.id).take(160)
            "- ${app.name}" + listOf(body, items, note).filter { it.isNotBlank() }
                .joinToString("；").let { if (it.isBlank()) "" else "：$it" }
        }
        return listOf(entries("mine_diary", "日记"), entries("mine_todo", "待办"),
            entries("mine_space", "专属空间"), appsText).joinToString("\n").take(4000)
    }

    fun dismissAutonomousBanner() {
        AutonomousStore(getApplication()).clearPendingBanner()
        mutable.update { it.copy(autonomousBanner = null) }
    }

    /** 点横幅：跳进小手机 TA 桌面对应页（笔记/日记/假微信/动态）。 */
    fun openAutonomousBanner() {
        val banner = mutable.value.autonomousBanner ?: return
        dismissAutonomousBanner()
        if (banner.route == "chat") return
        mutable.update { it.copy(phoneDeepLink =
            PhoneDeepLink(banner.route, mine = false, contact = banner.contact,
                personaId = banner.personaId)) }
    }

    fun clearPhoneDeepLink() { mutable.update { it.copy(phoneDeepLink = null) } }

    /** 小手机手动生成走当前模型 + 指定人设注入（不要求是当前选中人设）。 */
    suspend fun personaReply(persona: PersonaProfile, history: List<ChatMessage>): String =
        // 假微信/笔记/日记/动态/同意判断：不注入锁手机权利，标记剥掉不执行。
        PhoneLock.stripMarkers(autonomousReply(persona, history, contextLibrary()))

    /** 人设引擎是否生效：全局开关（设置）且该人设未关（人设设置）。 */
    private fun engineOn(persona: PersonaProfile?): Boolean =
        mutable.value.preferences.personaEngine && (persona?.engineEnabled ?: true)

    /** 自主/手动生成走当前模型 + 该人设注入 + 人设引擎短版（同一引擎）。 */
    private suspend fun autonomousReply(
        persona: PersonaProfile, history: List<ChatMessage>, library: ContextLibrary,
        phoneLock: Boolean = false,
    ): String {
        val engine = engineOn(persona)
        val libraryPrompt = ContextLibrary(
            personas = listOf(persona), worldBooks = library.worldBooks,
            selectedPersonaId = persona.id,
        ).injectionText(history.lastOrNull { it.role == "user" }?.content.orEmpty(),
            mutable.value.sessions, mutable.value.currentSessionId,
            System.currentTimeMillis(), engineEnabled = engine,
            includePhoneLock = phoneLock)
        val raw = oneShotReply(history, libraryPrompt, engine)
        // 非决定路径即使模型写了标记也只剥不执行；决定路径原样交调用方 applyDecision。
        return if (phoneLock) raw else PhoneLock.stripMarkers(raw)
    }

    /** 公告关闭即记已读（本地持久化），不重复弹。 */
    fun dismissAnnouncement(id: String) {
        mutable.update { it.copy(announcements = it.announcements.filterNot { a -> a.id == id }) }
        preferences { p ->
            val read = (p.announcementsRead.split(',').filter { it.isNotBlank() } + id)
                .distinct().takeLast(200)
            p.copy(announcementsRead = read.joinToString(","))
        }
    }

    private var voicesCache: List<RemoteVoice>? = null
    /** 远程音色列表（缓存一次）；接口未上线抛错，UI 降级默认列表。 */
    suspend fun remoteVoices(): List<RemoteVoice> {
        voicesCache?.let { return it }
        val list = withContext(io) { api.remoteVoices() }
        if (list.isNotEmpty()) voicesCache = list
        return list
    }

    /** 当前人设是否允许自动语音输出（人设关主动语音 = 只回文字）。 */
    fun personaVoiceAllowed(): Boolean =
        personaVoiceOutputAllowed(contextLibrary().selectedPersona)

    /** 当前生效远程音色：人设优先，其次全局；空 = 系统朗读。 */
    fun effectiveVoiceId(): String {
        val persona = contextLibrary().selectedPersona
        return persona?.voiceId?.takeIf { it.isNotBlank() }
            ?: mutable.value.preferences.remoteVoiceId
    }

    /** 已登录才带 token 调 TTS/生图；访客不带（后端未上线/需登录时由调用方降级）。 */
    private suspend fun optionalToken(): String? = try { token() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }

    private var mediaPlayer: android.media.MediaPlayer? = null

    fun stopRemoteSpeech() {
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        mutable.update { it.copy(remoteSpeakingId = "") }
    }

    /**
     * 按人设音色远程 TTS 朗读。成功播放返回 true；失败返回 false（调用方改系统朗读），
     * 不弹错误框、不崩。再次点同一条停止。
     */
    suspend fun speakRemote(messageId: String, text: String): Boolean =
        speakRemoteText(messageId, text, effectiveVoiceId())

    suspend fun speakRemoteText(key: String, text: String, voiceId: String): Boolean {
        if (mutable.value.remoteSpeakingId == key) { stopRemoteSpeech(); return true }
        if (voiceId.isBlank() || text.isBlank()) return false
        return try {
            val model = mutable.value.selectedModel
            val modelName = model?.stableModel?.takeIf { it.isNotBlank() } ?: model?.model.orEmpty()
            val token = optionalToken()
            val media = withContext(io) { api.tts(text, voiceId, modelName, token) }
            val file = saveMedia(media, "voice")
            playMedia(key, file)
            true
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { false }
    }

    private suspend fun saveMedia(media: MediaBytes, prefix: String): File = withContext(io) {
        val dir = File(getApplication<Application>().noBackupFilesDir, "amore-local/media")
            .apply { mkdirs() }
        val ext = when {
            media.mime.contains("png") -> "png"; media.mime.contains("jpeg") -> "jpg"
            media.mime.contains("webp") -> "webp"; media.mime.contains("wav") -> "wav"
            media.mime.contains("ogg") -> "ogg"; media.mime.contains("mp4") -> "m4a"
            media.mime.startsWith("image/") -> "png"; else -> "mp3"
        }
        File(dir, "${newId()}.$ext").apply { writeBytes(media.bytes) }
    }

    private fun playMedia(key: String, file: File) {
        stopRemoteSpeech()
        lateinit var mp: android.media.MediaPlayer
        mp = android.media.MediaPlayer().apply {
            setDataSource(file.path)
            setOnPreparedListener { it.start() }
            // 只停自己：播完立刻清 remoteSpeakingId，波纹/喇叭动画随之停。
            setOnCompletionListener { if (mediaPlayer === mp) stopRemoteSpeech() }
            setOnErrorListener { _, _, _ -> if (mediaPlayer === mp) stopRemoteSpeech(); true }
            prepareAsync()
        }
        mediaPlayer = mp
        mutable.update { it.copy(remoteSpeakingId = key) }
    }

    /**
     * 人设主动语音/图片：回复完成后按开关+频率触发。
     * 语音 = 按人设音色 TTS 播放并把音频挂到消息；图片 = 生图挂到消息显示。
     * 失败中文提示一次，不影响已完成的回复。静音时不主动播语音。
     */
    /** 返回去掉锁手机标记的正文（标记不显示给用户）；TA 的锁/解锁决定在此执行。 */
    private suspend fun proactiveAfterReply(sessionId: String, messageId: String,
                                            rawReply: String,
                                            capturedPersona: PersonaProfile? = null): String {
        // 按生成开始时的人设判定，执行前重读最新授权（关权利/删人设立即失效）。
        val persona = capturedPersona?.let { cap ->
            contextLibrary().personas.firstOrNull { it.id == cap.id } }
            ?: if (capturedPersona == null) contextLibrary().selectedPersona else null
        val reply = PhoneLock.applyDecision(getApplication(), persona, rawReply)
        if (persona?.phoneLockEnabled == true &&
            PhoneLock.parseDecision(rawReply) is PhoneLock.Decision.Lock &&
            !PhoneLock.canEnforce(getApplication()))
            notice("TA 决定锁手机，但使用情况/悬浮窗权限没开齐，暂时拦不住其他 App。去人设里开齐权限。")
        if (reply.isBlank()) return reply
        // AI每条回复自动回语音条（默认开，设置-语音可关）：用户发文字也回，
        // 不看用户是否发语音、不看主动语音频率；静音时只挂语音条不自动播放。
        // 模式以消息生成开始时定的 voiceReply 为准：文本消息永不转语音，
        // 语音消息才合成语音条（中途改开关不影响已发出的这条）。
        val aiVoiceReply = mutable.value.sessions.firstOrNull { it.id == sessionId }
            ?.messages?.firstOrNull { it.id == messageId }?.voiceReply ?: false
        // AI 在回复里提出想看/检查用户小手机时，弹窗让用户同意或拒绝。
        if (listOf("检查你的小手机", "看看你的小手机", "查你的小手机", "查查你的小手机",
                "检查你的手机", "看看你的手机", "查你的手机", "查查你的手机",
                "把你的小手机给我看看", "把你的手机给我看看", "小手机给我看看",
                "手机给我看看", "让我看看你的小手机", "让我看看你的手机").any { it in reply } &&
            listOf("不查", "不会查", "不看你的", "不会看", "没想查").none { it in reply })
            persona?.let { maybeRequestPhoneCheck(it) }
        val hasAudio = mutable.value.sessions.firstOrNull { it.id == sessionId }
            ?.messages?.firstOrNull { it.id == messageId }
            ?.attachments?.any { it.mime.startsWith("audio/") } ?: false
        // 合成前复查人设总闸：生成途中在人设里关掉语音输出，这条也只回文字。
        val voiceAllowed = if (capturedPersona != null && persona == null) false
            else personaVoiceOutputAllowed(persona)
        if (!voiceAllowed)
            message(sessionId, messageId) { it.copy(voiceReply = false,
                attachments = it.attachments.filterNot { a -> a.mime.startsWith("audio/") },
                otherReplyVersions = it.otherReplyVersions.map { v -> v.copy(voiceReply = false,
                    attachments = v.attachments.filterNot { a -> a.mime.startsWith("audio/") }) }) }
        val voiceHit = aiVoiceReply && voiceAllowed && !hasAudio
        val imageHit = persona != null && persona.proactiveImage &&
            kotlin.random.Random.nextDouble() < persona.proactiveImageFrequency.probability
        if (!voiceHit && !imageHit) return reply
        val model = mutable.value.selectedModel
        val modelName = model?.stableModel?.takeIf { it.isNotBlank() } ?: model?.model.orEmpty()
        val token = optionalToken()
        // 语音等合成好再整条发出来：这里在生成任务内 await，消息保持 streaming
        // 且 UI 不渲染占位，附件挂上后才由调用方置 done 一次出现。
        // 合成失败自动重试一次；仍失败才翻回文本显示，避免回复丢失。
        if (voiceHit) {
            val voiceId = persona?.voiceId?.takeIf { it.isNotBlank() }
                ?: mutable.value.preferences.remoteVoiceId.ifBlank { "default" }
            var sent = false
            for (attempt in 0..1) {
                try {
                    val media = withContext(io) { api.tts(reply, voiceId, modelName, token) }
                    val fresh = persona?.let { p -> contextLibrary().personas.firstOrNull { it.id == p.id } }
                    if ((persona != null && fresh == null) || !personaVoiceOutputAllowed(fresh)) {
                        message(sessionId, messageId) { it.copy(voiceReply = false) }
                        sent = true; break
                    }
                    val file = saveMedia(media, "voice")
                    attachMedia(sessionId, messageId, file, media.mime, "人设语音", transcript = reply)
                    if (!mutable.value.preferences.muted) playMedia(messageId, file)
                    sent = true; break
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { if (attempt == 0) delay(800) }
            }
            if (!sent) {
                message(sessionId, messageId) { it.copy(voiceReply = false) }
                notice("语音合成失败，已显示文字回复。")
            }
        }
        if (imageHit) viewModelScope.launch {
            try {
                val personaName = persona?.name?.ifBlank { "人设" } ?: "人设"
                val prompt = "以「$personaName」的形象和氛围，根据这段回复生成一张配图：" +
                    reply.take(500)
                val media = withContext(io) { api.generateImage(prompt, modelName, token) }
                val file = saveMedia(media, "image")
                attachMedia(sessionId, messageId, file, media.mime, "人设图片")
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { notice("主动图片生成失败，接口可能暂未上线；文字回复不受影响。") }
        }
        return reply
    }

    private fun attachMedia(sessionId: String, messageId: String, file: File,
                            mime: String, label: String, transcript: String = "") {
        val ext = file.extension.ifBlank { "bin" }
        val duration = if (mime.startsWith("audio/")) audioDurationSec(file) else 0
        message(sessionId, messageId) { m ->
            m.copy(attachments = m.attachments + Attachment(
                name = "$label.$ext", mime = mime, localPath = file.path, localOnly = true,
                text = transcript, durationSec = duration))
        }
    }

    private fun audioDurationSec(file: File): Int = runCatching {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            val ms = retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            ((ms + 500) / 1000).toInt().coerceIn(0, 3600)
        } finally { runCatching { retriever.release() } }
    }.getOrDefault(0)

    /** 发送语音条：transcript 为录音同时系统识别的文字（可空，AI 按文字理解）。 */
    fun sendVoiceMessage(file: File, durationSec: Int, transcript: String): Boolean {
        val s = mutable.value.current ?: return false
        if (mutable.value.generating) { notice("正在生成回复，请稍后再发语音。"); return false }
        if (mutable.value.selectedModel == null) {
            notice("请先在设置中添加模型，或登录并选择服务器模型。"); return false
        }
        if (!file.isFile || file.length() <= 0L) { notice("录音失败，请重试。"); return false }
        val text = transcript.trim()
        val user = ChatMessage(role = "user",
            content = text.ifBlank { "[语音消息 ${durationSec.coerceAtLeast(1)}秒]" },
            attachments = listOf(Attachment(name = "语音.m4a", mime = "audio/m4a",
                localPath = file.path, text = text, localOnly = true,
                durationSec = durationSec.coerceIn(1, 3600))))
        val history = s.messages + user
        updateSession(s.id) { it.copy(messages = history,
            title = if (it.messages.isEmpty()) "语音消息" else it.title) }
        generate(s.id, history)
        return true
    }

    /**
     * fix47 语音通话发送：识别/输入的文字走与主聊天同一条管线
     * （当前会话、当前模型、人设/记忆注入、线路切换），回复强制语音
     * 形态由 proactiveAfterReply 按人设音色 TTS 合成并播放；人设关
     * 语音输出时只回文字（通话页显示字幕）。返回 false 时原因已 notice。
     */
    fun sendCallText(text: String): Boolean {
        val s = mutable.value.current ?: run { notice("还没有会话，先新建对话再打电话。"); return false }
        val clean = text.trim()
        if (clean.isEmpty()) return false
        if (mutable.value.generating) { notice("对方正在回复，请稍后再说。"); return false }
        if (mutable.value.selectedModel == null) {
            notice("请先在设置中添加模型，或登录并选择服务器模型。"); return false
        }
        val user = ChatMessage(role = "user", content = clean)
        val history = s.messages + user
        updateSession(s.id) { it.copy(messages = history,
            personaId = it.personaId.ifBlank { contextLibrary().selectedPersonaId },
            title = if (it.messages.isEmpty()) clean.take(36) else it.title) }
        forceVoiceNext = true
        generate(s.id, history)
        return true
    }

    /** 语音条转文字重试：走后端 STT，成功写回附件 text 并返回，失败抛错由 UI 提示。 */
    suspend fun transcribeAttachment(sessionId: String, messageId: String,
                                     attachment: Attachment): String {
        if (attachment.text.isNotBlank()) return attachment.text
        val file = File(attachment.localPath)
        val token = optionalToken()
        val text = withContext(io) { api.transcribe(file, attachment.mime, token) }
        message(sessionId, messageId) { m ->
            m.copy(attachments = m.attachments.map {
                if (it.id == attachment.id) it.copy(text = text) else it })
        }
        return text
    }

    /**
     * 打开 TA 小手机前向 TA 申请：AI 按人设判断同意/拒绝。
     * 返回 (是否同意, TA 的一句话)；模型失败时拒绝并说明原因，不擅自放行。
     */
    suspend fun taPhoneConsent(persona: PersonaProfile?): Pair<Boolean, String> {
        persona ?: return false to "还没选人设，先选一个人设再打开 TA 的小手机。"
        return try {
            val reply = personaReply(persona, listOf(ChatMessage(role = "user",
                content = "（系统提示：用户想打开你的小手机看看你的日记、动态和应用。" +
                    "请按你的人设和当前关系判断，只回复以「同意」或「拒绝」开头的一句话。）")))
                .trim()
            val first = reply.lineSequence().firstOrNull()?.trim().orEmpty()
            val agree = first == "同意" || first.startsWith("同意，") ||
                first.startsWith("同意。") || first.startsWith("同意 ")
            agree to reply.ifBlank { if (agree) "同意，你看吧。" else "拒绝，现在不方便。" }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { false to "没问到 TA（模型暂时不可用），先不打开，稍后再试。" }
    }
    suspend fun importContextText(uri: Uri): Pair<String, String> = withContext(io) {
        val resolver = getApplication<Application>().contentResolver
        var name = "导入文本"
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && !c.isNull(i)) name = c.getString(i)
            }
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024); var total = 0
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                total += n; if (total > 64 * 1024 * 1024) throw AppFailure("too_large", "世界书文本超过 64 MiB。")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } ?: throw AppFailure("attachment_invalid", "无法读取所选文件。")
        val text = when (ext) {
            "docx" -> DocxText.extract(bytes)
            "pdf" -> PdfText.extract(bytes)
            "txt", "text", "md", "markdown", "json", "yaml", "yml" -> Wire.utf8(bytes).removePrefix("\uFEFF")
            else -> throw AppFailure("attachment_invalid", "支持 docx、pdf、md、txt、json 文件。")
        }.trim()
        if (text.isEmpty()) throw AppFailure("attachment_invalid", "文件没有可导入的文字。")
        name to text
    }

    fun newSession() {
        if (mutable.value.generating) { notice("请先停止当前回复。") ; return }
        commitPendingDraft()
        val session=ChatSession(personaId = contextLibrary().selectedPersonaId)
        mutable.update { it.copy(sessions=listOf(session)+it.sessions,currentSessionId=session.id,pendingAttachments=emptyList()) };persist()
    }
    fun selectSession(id: String) {
        if (mutable.value.generating) { notice("请先停止当前回复。");return }
        commitPendingDraft()
        if (mutable.value.sessions.any { it.id==id }) {
            mutable.update { it.copy(currentSessionId=id,pendingAttachments=it.sessions.first { s->s.id==id }.draftAttachments,searchTargetMessageId=null) };persist()
        }
    }
    fun selectSearchResult(sessionId:String,messageId:String) {
        selectSession(sessionId)
        if(mutable.value.currentSessionId==sessionId)mutable.update { it.copy(searchTargetMessageId=messageId) }
    }
    fun vote(messageId:String,value:Int) {
        val session=mutable.value.current ?: return
        message(session.id,messageId) { it.copy(vote=if(it.vote==value)0 else value.coerceIn(-1,1)) }
    }
    private fun setDraftAttachments(sessionId:String,files:List<Attachment>) {
        updateSession(sessionId) { it.copy(draftAttachments=files) }
        if(mutable.value.currentSessionId==sessionId)mutable.update { it.copy(pendingAttachments=files) }
    }
    fun importFolder(uri:Uri) {
        val sessionId=mutable.value.currentSessionId
        viewModelScope.launch { try {
            val attachments=repository.importFolder(uri)
            val old=mutable.value.sessions.firstOrNull { it.id==sessionId }?.draftAttachments.orEmpty()
            setDraftAttachments(sessionId,old+attachments)
        }catch(e:Exception){notice(safe(e,"文件夹无法读取。"))} }
    }
    fun renameSession(id: String,title: String) { if(title.isNotBlank())updateSession(id) { it.copy(title=title.trim().take(120)) } }
    fun pinSession(id: String) { updateSession(id) { it.copy(pinned=!it.pinned) } }
    fun deleteSession(id: String) {
        if(mutable.value.generating)return
        summaries.clear(id)
        if (pendingDraft?.first == id) { pendingDraft = null; draftSaveJob?.cancel() } else commitPendingDraft()
        mutable.update { it.copy(sessions=it.sessions.filterNot { s->s.id==id }) }
        if(mutable.value.current==null) { mutable.value.sessions.firstOrNull()?.let { selectSession(it.id) } ?: newSession() };persist()
    }
    fun clearChats() {
        if(mutable.value.generating)return
        summaries.cancel()
        pendingDraft = null; draftSaveJob?.cancel()
        mutable.update { it.copy(sessions=emptyList(),currentSessionId="",pendingAttachments=emptyList()) };newSession();persist()
    }
    fun refreshThemes(force: Boolean = false) {
        viewModelScope.launch {
            ThemeManager.selectAccount(mutable.value.account?.id)
            refreshThemeSelection(force)
        }
    }

    private suspend fun refreshThemeSelection(force: Boolean) {
        // Only the public theme directory and its public detail documents are downloaded.
        // Current selection, favorites, DIY, and reset are always device-local.
        ThemeManager.refresh(api, force)
    }

    internal suspend fun applyTheme(id: Long): Boolean {
        ThemeManager.selectAccount(mutable.value.account?.id)
        val cfg = ThemeManager.downloaded(id)
        if (cfg == null) {
            ThemeManager.report("主题详情尚未下载到本机，请连接网络刷新主题中心。")
            return false
        }
        return ThemeManager.applyLocal(cfg)
    }

    internal suspend fun saveCustomTheme(config: ThemeConfig): Boolean =
        ThemeManager.applyLocal(config.custom(config.themeName))

    /** 外观三档（浅色/深色/跟随系统），持久化到 preferences.appearance。
     *  当前是 DeepSeek 主题时只切深浅、不卸主题（浅/深变体由 AmoreTheme
     *  按三档渲染）；其余主题保持旧口径：选原生模式即离开 DIY/角色主题。 */
    fun selectAppearance(mode: String) {
        if (mode !in setOf("system", "light", "dark")) return
        val target = contextLibrary().selectedPersonaId
        ThemeManager.selectTarget(target)
        if (ThemeManager.config.themeCategory != "amore-deepseek" &&
            !ThemeManager.clearLocal(target)) {
            notice(ThemeManager.lastError.orEmpty()); return
        }
        preferences { it.copy(appearance = mode) }
    }

    internal suspend fun resetTheme(): Boolean {
        val target = contextLibrary().selectedPersonaId
        ThemeManager.selectTarget(target)
        return ThemeManager.resetLocal(target)
    }

    internal suspend fun favoriteTheme(theme: ThemeSummary): Boolean =
        ThemeManager.setFavorite(theme, theme.id !in ThemeManager.favorites.map { it.id })

    internal suspend fun cacheThemeImage(uri: Uri): String {
        val context = getApplication<Application>()
        val temp = withContext(io) { File.createTempFile("theme-image-", ".jpg", context.cacheDir) }
        try {
            withContext(io) { prepareThemeUpload(context, uri, temp) }
            return ThemeManager.cacheLocalImage(temp)
        } finally { withContext(NonCancellable + io) { temp.delete() } }
    }

    fun preferences(change:(Preferences)->Preferences) { mutable.update { it.copy(preferences=change(it.preferences)) };persist() }
    fun selectModel(id:String) {
        if(mutable.value.generating)return
        val model=mutable.value.allModels.firstOrNull { it.id==id } ?: return
        preferences { it.copy(selectedModelId=id,selectedServerModel=if(model.server)model.stableModel else "") }
    }
    fun saveModel(profile:ModelProfile,key:String) {
        if(mutable.value.generating)return
        viewModelScope.launch {
            try {
                validateBase(profile.baseUrl)
                if(profile.name.isBlank() || profile.model.isBlank())throw AppFailure("config","请填写配置名称和模型 ID。")
                val old=mutable.value.models.firstOrNull { it.id==profile.id }
                val previous=withContext(io) { secrets.modelKey(profile.id) }
                if(key.isBlank()&&(old==null || old.baseUrl!=profile.baseUrl || previous.isNullOrBlank()))throw AppFailure("config","新模型或更换接口地址时必须重新填写 API Key。")
                if(key.isNotBlank())withContext(io) { secrets.saveModelKey(profile.id,key.trim()) }
                mutable.update { s -> s.copy(models=s.models.filterNot { it.id==profile.id }+profile.copy(server=false)) };selectModel(profile.id);persist()
            }catch(e:Exception){notice(safe(e,"模型保存失败。"))}
        }
    }
    fun deleteModel(id:String) {
        if(mutable.value.generating)return
        viewModelScope.launch { withContext(io) { secrets.saveModelKey(id,null) };mutable.update { it.copy(models=it.models.filterNot { m->m.id==id }) };if(mutable.value.preferences.selectedModelId==id)preferences { it.copy(selectedModelId="") };persist() }
    }
    suspend fun discover(base:String,key:String,appendV1:Boolean=true):List<String> = api.discover(base,key,appendV1)
    private fun validateBase(raw:String) {
        val uri=java.net.URI(raw.trim())
        if(uri.scheme!="https" || uri.host.isNullOrBlank() || uri.userInfo!=null || uri.query!=null || uri.fragment!=null || uri.rawPath.contains('%') || raw.contains('\\'))throw AppFailure("config","接口必须是无用户名、查询参数或片段的 HTTPS 地址。")
    }

    private suspend fun commitAuthLocked(value:AuthSession?,epoch:Long) {
        if(epoch!=accountGeneration)throw CancellationException()
        withContext(io) { secrets.saveSession(value) }
        if(epoch!=accountGeneration)throw CancellationException()
        auth=value
    }
    // 账号不因后端/网络故障掉线：只有服务器明确拒绝续期
    // (unauthorized/disabled/身份改变)才要求重新登录；网络、网关、
    // 超时、协议等暂时故障保留本机账号与 refreshToken，下次自动重试。
    // 旧版已误标 renewalRequired/refreshPending 的账号在此自愈重试。
    private suspend fun token():String = authMutex.withLock {
        val saved=auth ?: throw AppFailure("unauthorized","请在设置中的账号管理登录。")
        if(saved.expiresAt-System.currentTimeMillis()>45_000)return@withLock saved.token
        val refresh=saved.refreshToken ?: throw AppFailure("session","登录已到期，请重新登录。")
        val epoch=accountGeneration
        try {
            val raw=api.refresh(refresh)
            if(epoch!=accountGeneration)throw CancellationException()
            if(raw.account.id!=saved.account.id)throw AppFailure("session","登录身份已改变，请重新登录。")
            // 服务器未轮换 refreshToken 时保留旧的，避免下次到期无从续期。
            val result=raw.copy(refreshToken=raw.refreshToken ?: refresh,
                renewalRequired=false,refreshPending=false)
            commitAuthLocked(result,epoch)
            mutable.update { it.copy(account=result.account,accountStatus="已连接") };result.token
        }catch(e:CancellationException) { throw e
        }catch(e:Exception) {
            val definitive=(e as? AppFailure)?.kind in setOf("unauthorized","disabled","session")
            if(epoch==accountGeneration) {
                withContext(NonCancellable) {
                    commitAuthLocked(auth?.copy(renewalRequired=definitive,refreshPending=false),epoch)
                }
                mutable.update { it.copy(accountStatus=if(definitive)
                    "需要重新登录；本机内容保留" else "后端或网络暂时不可用，账号已保留，稍后自动重试") }
            }
            throw e
        }
    }
    private suspend fun <T> read(operation:suspend(String)->T):T {
        val epoch=accountGeneration
        val first=token()
        try { val result=operation(first);if(epoch!=accountGeneration)throw CancellationException();return result }
        catch(e:AppFailure) {
            if(e.kind!="unauthorized" || epoch!=accountGeneration)throw e
            authMutex.withLock {
                if(auth?.token==first)auth=auth?.copy(expiresAt=0)
            }
            val result=operation(token());if(epoch!=accountGeneration)throw CancellationException();return result
        }
    }
    private suspend fun <T> writeOnce(operation: suspend (String) -> T): T {
        val epoch = accountGeneration
        val result = operation(token())
        if (epoch != accountGeneration) throw CancellationException()
        return result
    }
    fun login(username:String,password:String,inviteCode:String="",register:Boolean=false) {
        if(mutable.value.accountBusy || mutable.value.generating)return
        if(username.trim().length !in 3..64 || password.toByteArray().size !in 8..72 || (register&&!username.matches(Regex("[A-Za-z0-9_]{3,32}")))) { notice("用户名须为 3–32 位字母数字下划线（登录可使用既有用户名），密码须为 8–72 UTF-8 字节。");return }
        if(register&&inviteCode.trim().length<6) { notice("请填写有效邀请码。");return }
        val epoch=++accountGeneration
        summaries.identityChanged()
        accountJob?.cancel()
        mutable.update { it.copy(accountBusy=true) }
        viewModelScope.launch {
            try {
                val result=if(register)api.register(username.trim(),password,inviteCode.trim().uppercase(Locale.ROOT)) else api.login(username.trim(),password)
                if(epoch!=accountGeneration)throw CancellationException()
                authMutex.withLock { commitAuthLocked(result,epoch) }
                mutable.update { it.copy(account=result.account,accountStatus="已连接",accountBusy=false) };refreshAccount()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(epoch==accountGeneration)mutable.update { it.copy(accountBusy=false,notice=safe(e,"登录未完成，请检查网络。")) }}
        }
    }
    fun refreshAccount() {
        if(auth==null || accountJob?.isActive==true)return
        val epoch=accountGeneration
        accountJob=viewModelScope.launch {
            mutable.update { it.copy(accountBusy=true) }
            try {
                val profile=read { api.me(it) }
                if(epoch!=accountGeneration)return@launch
                if(!profile.enabled)throw AppFailure("disabled","服务器确认账号已停用，请联系管理员；本机内容保留。")
                authMutex.withLock { commitAuthLocked(auth?.copy(account=profile),epoch) }
                mutable.update { it.copy(account=profile,accountStatus="已连接",lastAccountSync=System.currentTimeMillis()) }
                try {
                    val models=read { api.serverModels(it) }
                    if(epoch!=accountGeneration)return@launch
                    val wanted=mutable.value.preferences.selectedServerModel
                    mutable.update { it.copy(serverModels=models) }
                    if(wanted.isNotBlank()) {
                        val same=models.firstOrNull { it.stableModel.equals(wanted,true) }
                        if(same!=null)selectModel(same.id)
                        else Unit // 服务端模型暂时消失保留选择，恢复后自动对上
                    }else if(mutable.value.selectedModel==null && models.isNotEmpty())selectModel(models.first().id)
                }catch(_:Exception){}
                try { val page=read { api.ledger(it) };if(epoch==accountGeneration)mutable.update { it.copy(ledger=page.items) } }catch(_:Exception){}
                try { val config=api.publicConfig();mutable.update { it.copy(config=config) } }catch(_:Exception){}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(epoch==accountGeneration)mutable.update { it.copy(accountStatus=safe(e,"无法连接，当前显示上次同步资料。")) }}
            finally {
                if(epoch==accountGeneration)mutable.update { it.copy(accountBusy=false) }
                // 服务器模型刚拉到：之前因模型未就绪没发出的主动消息立刻补查。
                if(epoch==accountGeneration)checkAutonomous()
            }
        }
    }
    private var mergingDisk = false
    /** 回前台合并后台 Worker 追加的消息，防内存旧状态整档覆盖。 */
    private fun mergeFromDisk() {
        if (!archiveReady || mergingDisk) return
        mergingDisk = true
        viewModelScope.launch {
            try {
                val disk = withContext(io) { repository.load() }
                var changed = false
                mutable.update { state ->
                    val byId = state.sessions.associateBy { it.id }.toMutableMap()
                    disk.sessions.forEach { ds ->
                        val cur = byId[ds.id]
                        if (cur == null) { byId[ds.id] = ds; changed = true }
                        else {
                            val ids = cur.messages.map { it.id }.toSet()
                            val extra = if (ds.updatedAt >= cur.updatedAt)
                                ds.messages.filter { it.id !in ids } else emptyList()
                            if (extra.isNotEmpty() || (cur.personaId.isBlank() && ds.personaId.isNotBlank())) {
                                byId[ds.id] = cur.copy(
                                    messages = (cur.messages + extra).sortedBy { it.createdAt },
                                    personaId = cur.personaId.ifBlank { ds.personaId },
                                    updatedAt = maxOf(cur.updatedAt, ds.updatedAt)); changed = true
                            }
                        }
                    }
                    if (changed) state.copy(sessions = state.sessions.map { byId[it.id] ?: it } +
                        byId.values.filter { ds -> state.sessions.none { it.id == ds.id } }) else state
                }
                if (changed) persist()
            } catch (_: Exception) { } finally { mergingDisk = false }
        }
    }
    fun foreground() {
        mergeFromDisk()
        // 回前台立刻查到期主动消息，不等定时 loop。
        if (archiveReady) checkAutonomous()
        if (archiveReady) runCatching { PhoneLock.sync(getApplication(), contextLibrary()) }
        if(!archiveReady || mutable.value.generating)return
        readCachedConfig(getApplication())?.let { config->mutable.update { it.copy(config=config) } }
        if(System.currentTimeMillis()-lastForeground<15_000)return
        lastForeground=System.currentTimeMillis();refreshAccount()
    }
    fun logout() {
        if(mutable.value.generating) { notice("请先停止正在生成的回复再退出。");return }
        val old=auth;val epoch=++accountGeneration;accountJob?.cancel();auth=null
        summaries.identityChanged()
        mutable.update { it.copy(account=null,serverModels=emptyList(),ledger=emptyList(),accountBusy=false,accountStatus="访客 · 聊天只保存在本机") }
        if(mutable.value.preferences.selectedModelId.startsWith("server:"))preferences { it.copy(selectedModelId="") }
        viewModelScope.launch {
            authMutex.withLock {
                if(epoch==accountGeneration)withContext(io) { secrets.saveSession(null);secrets.clearCdnCookies() }
            }
            if(old!=null)try { api.logout(old.token) } catch(_:Exception){}
        }
    }
    fun loadHelp() { viewModelScope.launch { try { val h=api.help();mutable.update { it.copy(help=h) } }catch(e:Exception){notice(safe(e,"暂时无法读取帮助。"))} } }
    fun submitFeedback(content:String,contact:String) {
        if(content.isBlank())return
        viewModelScope.launch {try { val receipt=api.feedback(token(),content.trim(),contact.trim(),newId());notice("反馈已提交：$receipt") }catch(e:Exception){notice(safe(e,"反馈提交未确认，请先核对结果，不要反复提交。"))} }
    }

    /**
     * One-off request from a mini-app's `PolarisRoom.chat` bridge. It never
     * touches sessions, drafts, transcript or the visible conversation.
     */
    /** withPersona=true 时注入当前人设+世界书系统提示（假微信聊天/笔记用）。 */
    suspend fun miniAppReply(history: List<ChatMessage>, withPersona: Boolean = false): String {
        if (history.isEmpty()) return ""
        // withPersona（假微信/笔记）走人设引擎短版；JSON 类任务不开引擎。
        val library = ContextLibrary.decode(mutable.value.preferences.contextJson)
        val engine = withPersona && engineOn(library.selectedPersona)
        val libraryPrompt = if (withPersona) {
            val lastUser = history.lastOrNull { it.role == "user" }?.content.orEmpty()
            library.injectionText(lastUser, mutable.value.sessions,
                mutable.value.currentSessionId, System.currentTimeMillis(),
                engineEnabled = engine)
        } else null
        // 小手机假微信/笔记等不执行锁手机决定，标记一律剥掉。
        return PhoneLock.stripMarkers(oneShotReply(history, libraryPrompt, engine))
    }

    /** 一次性真调当前模型（小手机假微信/笔记/自主模式共用，独立引擎不与主会话抢锁）。 */
    private suspend fun oneShotReply(history: List<ChatMessage>, libraryPrompt: String?,
                                     engine: Boolean = false): String {
        val model = mutable.value.selectedModel ?: throw AppFailure("config", "请先选择可用模型。")
        val credential = if (model.server) token() else withContext(io) { secrets.modelKey(model.id) }.orEmpty()
        if (credential.isBlank()) throw AppFailure("config", "此模型没有已保存的 API Key，请在设置中填写。")
        return sideEngineMutex.withLock {
            collectChatReply(sideEngine, ChatRequest(model, history,
                thinking = false, search = false, libraryPrompt = libraryPrompt,
                personaEngine = engine, maxTokens = if (engine) 1024 else null), credential)
        }
    }

    fun send() {
        val s=mutable.value.current ?: return
        val draft=currentDraft().trim();val files=mutable.value.pendingAttachments
        if(mutable.value.generating || (draft.isEmpty()&&files.isEmpty()))return
        val model=mutable.value.selectedModel
        if(model==null) { notice("请先在设置中添加模型，或登录并选择服务器模型。");return }
        pendingDraft = null; draftSaveJob?.cancel()
        val user=ChatMessage(role="user",content=draft,attachments=files)
        val history=s.messages+user
        updateSession(s.id) { it.copy(messages=history,draft="",draftAttachments=emptyList(),
            personaId=it.personaId.ifBlank { contextLibrary().selectedPersonaId },
            title=if(it.messages.isEmpty())draft.ifBlank { files.firstOrNull()?.name ?: "新对话" }.take(36) else it.title) }
        mutable.update { it.copy(pendingAttachments=emptyList()) }
        if(!mutable.value.accountBusy) summaries.start(s.id,history,model,mutable.value.allModels,mutable.value.preferences,
            extraTokens=ContextCompactor.tokens(s.marketPrompt.orEmpty())+ContextCompactor.tokens(mutable.value.preferences.contextJson))
        generate(s.id,history)
    }
    private fun generate(sessionId: String, history: List<ChatMessage>, resume: ChatMessage? = null, replacement: ChatMessage? = null,
                         hiddenTrigger: ChatMessage? = null, fallbackContent: String? = null) {
        val model=mutable.value.selectedModel ?: run { notice("请先选择可用模型。");return }
        if(mutable.value.generating)return
        val marketPrompt = mutable.value.sessions.firstOrNull { it.id == sessionId }?.marketPrompt
        val stateNow = mutable.value
        // Prompt assembly (context-library JSON decode + injection scan +
        // compaction) runs on the compute dispatcher inside the job below,
        // not on the main thread in the send click path.
        // 抵达文本上限自动压缩：不只发送时，重发/继续/自主触发也检查；
        // coordinator 内有同消息不重复、失败不自动重试的保护。
        if (!stateNow.accountBusy) summaries.start(sessionId, history, model,
            stateNow.allModels, stateNow.preferences,
            extraTokens = ContextCompactor.tokens(marketPrompt.orEmpty()) +
                ContextCompactor.tokens(stateNow.preferences.contextJson))
        // 人设「主动语音」关闭 = 该人设只回文字，全局 AI语音回复开着也不输出；
        // 生成开始时按人设+全局+频率定死本条形态（继续生成也按当前开关重定）。
        val generationPersona = contextLibrary().selectedPersona
        val voiceMode = if (forceVoiceNext) {
            forceVoiceNext = false
            personaVoiceOutputAllowed(generationPersona)
        } else personaVoiceHit(generationPersona,
            stateNow.preferences.aiVoiceReply, kotlin.random.Random.nextDouble())
        val answer = replacement?.copy(voiceReply = voiceMode)
            ?: resume?.copy(status = "streaming", failure = "", voiceReply = voiceMode)
            ?: ChatMessage(role = "assistant", status = "streaming", voiceReply = voiceMode)
        if (resume == null) updateSession(sessionId) { it.copy(messages = history + answer, updatedAt = System.currentTimeMillis()) }
        else message(sessionId, answer.id) { answer }
        val ticket=++liveGeneration
        // 深度思考/智能搜索默认开启，输入框蓝色胶囊可开关
        // （preferences.thinking/search 持久化）；模型不支持时降级为关。
        mutable.update { it.copy(generating=true) }
        leaseBegin { stop() }
        chatJob=viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val content=StringBuilder(answer.content);val reasoning=StringBuilder(answer.reasoning)
            var completed=false;var lastPublish=0L;var lastPersist=0L;var sources=answer.sources
            var mediaAttachments=answer.attachments
            var thinkingStarted=0L;var thinkingElapsed=answer.reasoningMillis
            fun publish(force:Boolean=false) {
                val now=System.currentTimeMillis()
                if(ticket==liveGeneration && (force||now-lastPublish>=90)) {
                    lastPublish=now
                    // UI refresh stays at ~90ms, but persisting the whole archive
                    // that often (JSON encode + atomic write) is throttled to 2s;
                    // the final done/failed write below always persists.
                    val persistNow = force || now-lastPersist>=2_000
                    if (persistNow) lastPersist=now
                    // 流式发布先藏标记（含半截），原文只留在 content 里供完成时解析决定。
                    message(sessionId,answer.id,persistNow) { it.copy(content=PhoneLock.visibleStreamingText(content.toString()),reasoning=PhoneLock.visibleStreamingText(reasoning.toString()),sources=sources,attachments=mediaAttachments,reasoningMillis=thinkingElapsed+if(thinkingStarted>0)now-thinkingStarted else 0L) }
                }
            }
            try {
                val credential=if(model.server)token() else withContext(io) { secrets.modelKey(model.id) }.orEmpty()
                if(credential.isBlank())throw AppFailure("config","此模型没有已保存的 API Key，请在设置中填写。")
                val (outgoing, libraryPrompt, engineOnNow) = withContext(compute) {
                    val library = ContextLibrary.decode(stateNow.preferences.contextJson)
                    val engine = stateNow.preferences.personaEngine &&
                        (library.selectedPersona?.engineEnabled ?: true)
                    val lastUser = hiddenTrigger?.content ?: history.lastOrNull { it.role == "user" }?.content.orEmpty()
                    val prompt = library.injectionText(lastUser, stateNow.sessions, sessionId,
                        System.currentTimeMillis(), engineEnabled = engine,
                        includePhoneLock = true)
                    val summarySettings=if (compressionEnabledOverride == null)
                        SummaryPreferences.settings(stateNow.preferences.summaryJson,model)
                    else SummaryPreferences.settings(stateNow.preferences.summaryJson,model).copy(enabled=compressionEnabledOverride)
                    var out=ChatPolicy.outgoing(ContextCompactor.runtime(history,
                        stateNow.sessions.firstOrNull { it.id==sessionId }?.compaction,summarySettings))
                    if (engine && out.size > PersonaEngine.RECENT_HISTORY) {
                        // 引擎开启省 token：只带关键记忆条（注入里）+ 最近 12 条，
                        // 有压缩摘要时保留摘要头。关引擎则恢复完整历史。
                        val head = out.firstOrNull()
                            ?.takeIf { it.content.startsWith(ContextCompactor.HEADER) }
                        val sliced = out.filter { it !== head }.takeLast(PersonaEngine.RECENT_HISTORY)
                        val cleanTail = sliced.dropWhile { it.role == "assistant" }.ifEmpty { sliced }
                        out = listOfNotNull(head) + cleanTail
                    }
                    // 硬兜底：摘要还没生成好就已接近/超过模型文本上限时，
                    // 本轮先裁最旧原文（原记录保留），不让请求超限报错。
                    if (summarySettings.enabled) {
                        val reserve = ContextCompactor.tokens(prompt.orEmpty()) +
                            ContextCompactor.tokens(marketPrompt.orEmpty()) +
                            (if (engine) ContextCompactor.tokens(PersonaEngine.SHORT_PROMPT) else 0) +
                            model.maxOutput.coerceIn(0, 8192)
                        out = ContextCompactor.fitToCapacity(out, summarySettings.capacity, reserve)
                    }
                    Triple(out, prompt, engine)
                }
                // hiddenTrigger 只进请求不落会话（戳一戳的隐藏触发消息）；系统小条 role=system 已被 outgoing 滤掉。
                val requestHistory = outgoing + listOfNotNull(
                    if (resume == null) null else ChatMessage(role="user", content="请从上一条未完成回复的末尾继续，不要重复已有内容。"),
                    hiddenTrigger)
                val request=ChatRequest(model,requestHistory,
                    stateNow.preferences.thinking && model.thinking,
                    stateNow.preferences.search && model.search,marketPrompt,libraryPrompt,
                    personaEngine = engineOnNow, maxTokens = if (engineOnNow) 2048 else null)
                engine.stream(request,credential) { event ->
                    currentCoroutineContext().ensureActive()
                    if(ticket!=liveGeneration)throw CancellationException()
                    when(event) {
                        is ChatEvent.Text -> {
                            if(thinkingStarted>0){thinkingElapsed+=System.currentTimeMillis()-thinkingStarted;thinkingStarted=0}
                            content.append(event.value);publish()
                        }
                        is ChatEvent.Reasoning -> { if(thinkingStarted==0L)thinkingStarted=System.currentTimeMillis();reasoning.append(event.value);publish() }
                        is ChatEvent.Sources -> { sources=(sources+event.value).distinctBy { it.url }.take(64);publish() }
                        is ChatEvent.Image -> {
                            // 图片模型回复：https 图以 Markdown 写入正文显示；data URI 落盘挂附件。
                            if (event.value.startsWith("https://")) {
                                if (content.isNotBlank() && !content.endsWith("\n")) content.append("\n\n")
                                content.append("![图片](").append(event.value).append(")")
                            } else runCatching {
                                val raw = event.value.substringAfter("base64,", "")
                                val mime = event.value.substringAfter("data:").substringBefore(';')
                                    .ifBlank { "image/png" }
                                val bytes = java.util.Base64.getDecoder().decode(raw)
                                val file = saveMedia(MediaBytes(bytes, mime), "image")
                                mediaAttachments = mediaAttachments + Attachment(
                                    name = "图片回复.${file.extension}", mime = mime,
                                    localPath = file.path, localOnly = true)
                            }
                            publish(true)
                        }
                        is ChatEvent.Audio -> {
                            // 人设关语音输出时模型自带音频也不挂条，只留文字。
                            val freshPersona = generationPersona?.let { p ->
                                contextLibrary().personas.firstOrNull { it.id == p.id } }
                            if ((generationPersona == null || freshPersona != null) &&
                                personaVoiceOutputAllowed(freshPersona)) runCatching {
                                val raw = event.value.substringAfter("base64,", "")
                                val mime = event.value.substringAfter("data:").substringBefore(';')
                                    .ifBlank { "audio/mpeg" }
                                val bytes = java.util.Base64.getDecoder().decode(raw)
                                val file = saveMedia(MediaBytes(bytes, mime), "voice")
                                mediaAttachments = mediaAttachments + Attachment(
                                    name = "语音回复.${file.extension}", mime = mime,
                                    localPath = file.path, localOnly = true)
                            }
                            publish(true)
                        }
                        is ChatEvent.Completed -> {
                            publish(true)
                            if(event.finish!="stop")throw AppFailure(event.finish,when(event.finish) {
                                "length"->"模型达到输出长度限制，可手动继续。"
                                "content_filter"->"上游模型过滤了回复；不代表账号停用。"
                                else->"模型回复尚未正常结束，已有内容已保留。"
                            })
                            completed=true
                        }
                    }
                }
                if(!completed)throw AppFailure("incomplete","连接在回复完成前结束，已有内容已保留，可手动继续。")
                if(content.isBlank() && fallbackContent != null)content.append(fallbackContent)
                // 先等语音合成好（proactive 内 await）再置 done，整条一次发出来，
                // 不先发文本/占位再变语音。done 时保留当前附件（含刚挂的语音条）。
                val rawReplyText = content.toString()
                val cleanedReply = proactiveAfterReply(sessionId, answer.id, rawReplyText, generationPersona)
                    .ifBlank { when {
                        generationPersona?.phoneLockEnabled == true &&
                            PhoneLock.parseDecision(rawReplyText) is PhoneLock.Decision.Lock -> "手机锁住了。"
                        generationPersona?.phoneLockEnabled == true &&
                            PhoneLock.parseDecision(rawReplyText) is PhoneLock.Decision.Unlock -> "手机解锁了。"
                        else -> "（无正文）" } }
                content.setLength(0); content.append(cleanedReply)
                message(sessionId,answer.id) { it.copy(status="done",content=content.toString(),reasoning=PhoneLock.stripMarkers(reasoning.toString()),failure="",sources=sources) }
            }catch(e:CancellationException) {
                if(ticket==liveGeneration)message(sessionId,answer.id) { it.copy(status="failed",content=PhoneLock.stripMarkers(content.toString()),reasoning=PhoneLock.stripMarkers(reasoning.toString()),failure="已停止；已有内容保存在本机。",sources=sources,attachments=mediaAttachments) }
            }catch(e:Exception) {
                if(ticket==liveGeneration) {
                    // 戳一戳等带兜底的请求失败时直接落本地文案，不留失败气泡。
                    if(fallbackContent != null && content.isBlank())
                        message(sessionId,answer.id) { it.copy(status="done",content=fallbackContent,reasoning="",failure="",sources=sources,attachments=mediaAttachments,voiceReply=false) }
                    else message(sessionId,answer.id) { it.copy(status="failed",content=PhoneLock.stripMarkers(content.toString()),reasoning=PhoneLock.stripMarkers(reasoning.toString()),failure=safe(e,"网络请求未完成，已有内容已保留。"),sources=sources,attachments=mediaAttachments) }
                }
            }finally {
                if(ticket==liveGeneration) {
                    if(thinkingStarted>0){thinkingElapsed+=System.currentTimeMillis()-thinkingStarted;thinkingStarted=0}
                    message(sessionId,answer.id) { it.copy(reasoningMillis=thinkingElapsed) }
                    leaseEnd()
                    mutable.update { it.copy(generating=false) };persist()
                    if(model.server)refreshAccount()
                    // 生成期间到期没发的主动消息，生成一结束立刻补查。
                    checkAutonomous()
                }
            }
        }
    }

    private var lastPokeAt = 0L
    private var lastPokeAction = ""

    /**
     * 戳一戳：输入栏像素小人连点 3 下触发。聊天流先插入系统小条，
     * 再走当前模型发一条隐藏触发消息（不落会话）让人设回一句；
     * 无模型/请求失败时本地兜底文案直接作为助手消息。8 秒冷却防刷屏，
     * 生成中不触发。返回是否真的触发（供小人气泡动画判断）。
     */
    fun pokeBuddy(): Boolean {
        // 无当前会话时先建一个，避免小挂件连戳毫无反应（安卓挂件不互动修复）。
        if (mutable.value.current == null) newSession()
        val session = mutable.value.current ?: return false
        val now = System.currentTimeMillis()
        if (mutable.value.generating || now - lastPokeAt < 3_000L) return false
        lastPokeAt = now
        val actions = listOf("戳了戳小人","捏了捏小人的脸","揉了揉小人的头","挠了挠小人痒痒","把小人抱起来晃了晃","让小人转了个圈","戳了戳小人的肚子","摸了摸小人的耳朵","轻轻弹了下小人额头","拉了拉小人的小手")
        var action = actions.random()
        if (action == lastPokeAction) action = actions.filter { it != action }.random()
        lastPokeAction = action
        val strip = ChatMessage(role = "system", content = "小人互动 · $action")
        val history = session.messages + strip
        val fallback = listOf("嗯？","干嘛呀","被你发现啦","别闹~","想我啦？","再来一下？","哼，记下了","好痒！","抱抱？","你手好欠","哎呀！","在呢在呢","戳上瘾了？","陪你闹会儿","轻点嘛","抓到你了").random()
        if (mutable.value.selectedModel == null) {
            updateSession(session.id) { it.copy(messages = history + ChatMessage(role = "assistant", content = fallback),
                updatedAt = now, title = if (it.messages.isEmpty()) "小人互动" else it.title) }
            return true
        }
        updateSession(session.id) { it.copy(title = if (it.messages.isEmpty()) "小人互动" else it.title) }
        val mood = listOf("撒娇","傲娇","逗他","温柔","坏笑","困倦","吃醋","宠溺").random()
        generate(session.id, history,
            hiddenTrigger = ChatMessage(role = "user",
                content = "（小人互动）对方${action}。以你的人设${mood}地回一句，20字内，每次换说法，别提系统/隐藏消息。"),
            fallbackContent = fallback)
        return true
    }

    fun stop() { engine.cancel();chatJob?.cancel() }
    fun regenerate(messageId: String) {
        val state = mutable.value
        val session = state.current ?: return
        if (state.generating || !ChatPolicy.canRegenerate(session.messages, messageId)) return
        generate(session.id, session.messages.dropLast(1), replacement = ChatPolicy.nextReply(session.messages.last()))
    }

    fun switchReplyVersion(messageId: String, offset: Int) {
        val state = mutable.value
        val session = state.current ?: return
        val last = session.messages.lastOrNull() ?: return
        if (state.generating || !ChatPolicy.canRegenerate(session.messages, messageId) || offset !in listOf(-1, 1)) return
        val selected = ChatPolicy.selectReply(last, last.replyVersionIndex + offset) ?: return
        updateSession(session.id) {
            it.copy(messages = it.messages.dropLast(1) + selected, compaction = null, updatedAt = System.currentTimeMillis())
        }
    }

    fun generateForUser(messageId: String) {
        val state = mutable.value
        val session = state.current ?: return
        val last = session.messages.lastOrNull() ?: return
        if (last.id == messageId && last.role == "user" && !state.generating) generate(session.id, session.messages)
    }
    fun continueReply(messageId:String) {
        val s=mutable.value.current ?: return
        val last=s.messages.lastOrNull() ?: return
        if(last.id!=messageId||last.role!="assistant"||last.status!="failed"||mutable.value.generating)return
        if(last.content.isBlank())regenerate(messageId) else generate(s.id,s.messages,last)
    }
    fun reexecute(messageId:String) {
        val s=mutable.value.current ?: return
        if(mutable.value.generating)return
        val branch=ChatPolicy.branch(s,messageId) ?: return
        if (mutable.value.selectedModel == null) { notice("请先选择可用模型。"); return }
        mutable.update { it.copy(sessions = listOf(branch) + it.sessions, currentSessionId = branch.id,
            pendingAttachments = emptyList(), searchTargetMessageId = null) }
        persist(); generate(branch.id, branch.messages)
    }
    fun editUserMessage(messageId: String, text: String, regenerate: Boolean = false): Boolean {
        val state = mutable.value
        if (state.generating) return false
        val session = state.current ?: return false
        val index = session.messages.indexOfFirst { it.id == messageId && it.role == "user" }
        if (index < 0) return false
        val original = session.messages[index]
        val clean = text.trim()
        if ((clean.isEmpty() && original.attachments.isEmpty()) || clean == original.content) return false
        if (regenerate && state.selectedModel == null) {
            notice("请先选择可用模型。")
            return false
        }
        val now = System.currentTimeMillis()
        val snapshot = session.copy(id = newId(), title = session.title.take(110) + " · 编辑前快照",
            updatedAt = now, pinned = false, isEditSnapshot = true)
        val edited = session.copy(messages = session.messages.take(index) + original.copy(content = clean),
            compaction = null, updatedAt = now)
        mutable.update { current -> current.copy(
            sessions = listOf(snapshot) + current.sessions.map { if (it.id == session.id) edited else it },
            searchTargetMessageId = null) }
        persist()
        if (regenerate) generate(edited.id, edited.messages)
        else notice("已保存编辑。完整原对话可在聊天历史的编辑前快照中找回。")
        return true
    }
    fun deleteFrom(messageId:String) {
        if(mutable.value.generating)return
        val s=mutable.value.current ?: return
        val index=s.messages.indexOfFirst { it.id==messageId };if(index>=0)updateSession(s.id) { it.copy(messages=it.messages.take(index)) }
    }

    fun addAttachment(uri:Uri) {
        val sessionId=mutable.value.currentSessionId
        viewModelScope.launch { try {
            val file=repository.attachment(uri)
            val old=mutable.value.sessions.firstOrNull { it.id==sessionId }?.draftAttachments ?: return@launch
            setDraftAttachments(sessionId,old+file)
        }catch(e:Exception){notice(safe(e,"附件无法读取，请使用图片、PDF或UTF-8文本。"))} }
    }
    fun removeAttachment(id:String) { setDraftAttachments(mutable.value.currentSessionId,mutable.value.pendingAttachments.filterNot { it.id==id }) }
    fun setAvatar(uri:Uri) { viewModelScope.launch { try { val path=repository.avatar(uri);preferences { it.copy(avatarPath=path) } }catch(e:Exception){notice(safe(e,"无法设置头像。"))} } }
    fun prepareImport(uri:Uri) {
        viewModelScope.launch {
            val temp=java.io.File.createTempFile("amore-import-", ".zip",
                getApplication<Application>().cacheDir)
            try {
                val preview=withContext(io) {
                    val resolver = getApplication<Application>().contentResolver
                    val filename = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
                    } ?: uri.lastPathSegment.orEmpty()
                    val name = if (!MarkdownHistory.matches(filename) && resolver.getType(uri)?.substringBefore(';') in setOf("text/markdown", "text/x-markdown")) "$filename.md" else filename
                    resolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().buffered().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer); if (n < 0) break
                                out.write(buffer, 0, n)
                            }
                        }
                    } ?: throw AppFailure("file","无法打开导入文件。")
                    repository.prepareImportFile(temp, name, mutable.value.sessions)
                }
                mutable.update { it.copy(importPreview=preview) }
            }catch(e:Exception){notice(safe(e,"导入格式无法识别，原有聊天没有改变。"))}
            finally { temp.delete() }
        }
    }
    fun commitImport() {
        if(mutable.value.generating)return
        val preview=mutable.value.importPreview ?: return
        val known=mutable.value.sessions.map { it.id }.toSet()
        val added=preview.sessions.filterNot { it.id in known }
        mutable.update { it.copy(sessions=added+it.sessions,importPreview=null) };persist()
        notice("已导入 ${added.size} 个会话；重复记录未重复添加。")
    }
    fun prepareImportBytes(bytes:ByteArray,name:String) {
        viewModelScope.launch { try {
            val preview=repository.prepareImport(bytes,name,mutable.value.sessions)
            mutable.update { it.copy(importPreview=preview) }
        }catch(e:Exception){notice(safe(e,"官方ZIP无法校验，原有聊天未改变。"))} }
    }
    // 市场列表短缓存：切 tab 会关闭市场内部窗口并重建页面，60 秒内
    // 回来直接用缓存秒开，不重复拉网络（上传/删除后清缓存）。
    private val marketCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<MarketItem>>>()
    suspend fun marketItems(kind: MarketKind?, query: String): List<MarketItem> {
        val key = "${kind?.api ?: "ALL"}|$query"
        marketCache[key]?.let { (at, items) ->
            if (System.currentTimeMillis() - at < 60_000) return items
        }
        val items = withContext(io) { api.marketItems(kind?.api ?: "ALL", query) }
        marketCache[key] = System.currentTimeMillis() to items
        return items
    }
    suspend fun marketLimit(): Long = withContext(io) { api.marketLimit() }
    suspend fun marketDelete(id: Long): Unit {
        marketCache.clear()
        writeOnce { token -> withContext(io) { api.marketDelete(token, id) } }
    }
    suspend fun marketUpload(uri: Uri, kind: MarketKind, title: String, description: String,
                             meta: MarketUploadMeta = MarketUploadMeta()): MarketItem {
        marketCache.clear()
        if (title.trim().isEmpty() || title.length > 120 || description.length > 1000) throw AppFailure("validation", "标题需为 1–120 字，说明不能超过 1000 字。")
        val context = getApplication<Application>()
        val temp = File.createTempFile("amore-market-", ".upload", context.cacheDir)
        try {
            val name = withContext(io) {
                var value = "市场文件"
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) value = it.getString(0)
                }
                value.filter { it.code >= 32 && it != '/' && it != '\\' }.take(180).ifBlank { "市场文件" }
            }
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in setOf("txt", "text", "md", "markdown", "json", "docx", "doc", "pdf")) throw AppFailure("validation", "只支持 txt、md、text、json、docx、doc、pdf。")
            val max = marketLimit()
            withContext(io) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().buffered().use { out ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while (true) {
                            val n = input.read(buffer); if (n < 0) break
                            total += n
                            if (total > max) throw AppFailure("too_large", "文件超过后台上传上限。")
                            out.write(buffer, 0, n)
                        }
                        if (total <= 0) throw AppFailure("validation", "文件为空。")
                    }
                } ?: throw AppFailure("file", "无法读取所选文件。")
            }
            return writeOnce { token -> withContext(io) { api.marketUpload(token, temp, name, kind, title.trim(), description.trim(), meta) } }
        } finally { temp.delete() }
    }
    /**
     * 表单上传：把人设/世界书表单拼成的文本作 file part，封面居中裁成
     * 3:4 JPEG 作 cover part，tags/gender/intro 走可选字段。
     */
    suspend fun marketUploadForm(kind: MarketKind, title: String, description: String,
                                 text: String, coverUri: Uri?, tags: List<String>,
                                 gender: String, intro: String): MarketUploadResult {
        marketCache.clear()
        if (title.trim().isEmpty() || title.length > 120 || description.length > 1000)
            throw AppFailure("validation", "标题需为 1–120 字，说明不能超过 1000 字。")
        val body = text.trim()
        if (body.isBlank()) throw AppFailure("validation", "设定内容不能为空。")
        val bytes = body.toByteArray(Charsets.UTF_8)
        if (bytes.size > marketLimit()) throw AppFailure("too_large", "内容超过后台上传上限。")
        val context = getApplication<Application>()
        val temp = File.createTempFile("amore-market-", ".txt", context.cacheDir)
        val cover = if (coverUri == null) null
            else File.createTempFile("amore-market-cover-", ".jpg", context.cacheDir)
        try {
            withContext(io) {
                temp.writeBytes(bytes)
                if (coverUri != null && cover != null) prepareMarketCover(context, coverUri, cover)
            }
            val name = title.trim().filter { it.code >= 32 && it != '/' && it != '\\' }
                .take(80).ifBlank { "市场内容" } + ".txt"
            val meta = MarketUploadMeta(coverFile = cover, tags = tags, gender = gender, intro = intro)
            return writeOnce { token -> withContext(io) {
                try {
                    val item = api.marketUpload(token, temp, name, kind, title.trim(), description.trim(), meta)
                    // 后端若忽略 cover 字段，返回里不会有 coverUrl：如实标记未保存。
                    MarketUploadResult(item, coverDropped = cover != null && item.coverUrl.isNullOrBlank())
                } catch (e: AppFailure) {
                    // 旧后端可能拒绝未知 cover/tags/gender/intro 字段（400/422 ->
                    // protocol/validation）：降级为只带基础字段重传一次，
                    // 整单不失败，封面未保存由 UI 明确提示。其它错误原样抛。
                    if (cover == null || e.kind !in setOf("protocol", "validation")) throw e
                    val item = api.marketUpload(token, temp, name, kind, title.trim(),
                        description.trim(), MarketUploadMeta())
                    MarketUploadResult(item, coverDropped = true)
                }
            } }
        } finally { temp.delete(); cover?.delete() }
    }
    /**
     * 封面处理：按 EXIF 方向转正、居中裁剪 3:4、宽上限 900px、JPEG 压缩到
     * 约 1.5MB 内（cover part 文件名 cover.jpg / image/jpeg 见 Network）。
     * 读不了/识别不了直接抛中文错误，不静默丢图。
     */
    private fun prepareMarketCover(context: Application, uri: Uri, output: File) {
        // 宽容解码（HEIC/WebP/PNG/JPG、CMYK/灰度、超大图降采样、EXIF 转正）
        // 见 CoverImage.decodeCoverBitmap；全部路径都解不出才算真损坏。
        val upright = (decodeCoverBitmap(context, uri, 1600)
            ?: throw AppFailure("file", "封面图片无法识别，请换一张图片。"))
            .flattenOnWhite()
        try {
            val targetRatio = 3f / 4f
            val ratio = upright.width.toFloat() / upright.height
            val cropW = (if (ratio > targetRatio) (upright.height * targetRatio).toInt()
                else upright.width).coerceIn(1, upright.width)
            val cropH = (if (ratio > targetRatio) upright.height
                else (upright.width / targetRatio).toInt()).coerceIn(1, upright.height)
            val cropped = android.graphics.Bitmap.createBitmap(upright,
                (upright.width - cropW) / 2, (upright.height - cropH) / 2, cropW, cropH)
            try {
                val scaled = if (cropped.width > 900)
                    android.graphics.Bitmap.createScaledBitmap(cropped, 900, 1200, true) else cropped
                try {
                    var quality = 88
                    while (true) {
                        output.outputStream().buffered().use {
                            if (!scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, it))
                                throw AppFailure("file", "封面处理失败，请换一张图片重试。")
                        }
                        if (output.length() <= 1_500_000L || quality <= 55) break
                        quality -= 11
                    }
                    if (output.length() <= 0L)
                        throw AppFailure("file", "封面处理失败，请换一张图片重试。")
                } finally { if (scaled !== cropped) scaled.recycle() }
            } finally { if (cropped !== upright) cropped.recycle() }
        } finally { upright.recycle() }
    }
    suspend fun marketDownload(item: MarketItem, destination: Uri): String {
        val context = getApplication<Application>()
        val temp = File.createTempFile("amore-market-", ".download", context.cacheDir)
        try {
            withContext(io) { api.marketDownload(item, temp) }
            withContext(io) {
                context.contentResolver.openOutputStream(destination, "wt")?.use { out ->
                    temp.inputStream().buffered().use { it.copyTo(out) }
                } ?: throw AppFailure("file", "无法写入所选位置。")
            }
            return item.fileName
        } finally { temp.delete() }
    }
    suspend fun marketText(item: MarketItem): String {
        val context = getApplication<Application>()
        val temp = File.createTempFile("amore-market-", ".context", context.cacheDir)
        try {
            withContext(io) { api.marketDownload(item, temp) }
            return withContext(io) { MarketDocuments.text(temp, item.fileName) }
        } finally { temp.delete() }
    }
    /**
     * 市场详情一键导入本地库：人设写进人设卡库并选中，世界书写进世界书库
     * 并启用；同名同内容不重复添加。返回中文结果提示，失败抛 AppFailure。
     */
    fun importMarketToLibrary(item: MarketItem, text: String): String {
        val body = text.trim()
        if (body.isBlank()) throw AppFailure("validation", "市场内容为空，无法导入。")
        // 不设 2 MB 上限静默丢弃：人设/世界书全文导入、全文注入。
        val library = contextLibrary()
        val name = item.title.trim().take(80).ifBlank { "市场内容" }
        val intro = item.intro.ifBlank { item.description }.trim().take(500)
        return when (item.kind) {
            MarketKind.PERSONA -> {
                val existing = library.personas.firstOrNull { it.name == name && it.basic == body }
                if (existing != null) {
                    updateContextLibrary(library.copy(selectedPersonaId = existing.id))
                    "已在人设库中，并已设为当前人设。"
                } else {
                    val persona = PersonaProfile(name = name, description = intro, basic = body)
                    updateContextLibrary(library.copy(
                        personas = library.personas + persona, selectedPersonaId = persona.id))
                    "已导入人设库，并设为当前人设，可开始聊天。"
                }
            }
            MarketKind.WORLDBOOK -> {
                // 启用的世界书全部注入；新导入或重新导入的置顶并启用。
                val existing = library.worldBooks.firstOrNull { it.name == name && it.content == body }
                val book = existing?.copy(enabled = true)
                    ?: WorldBook(name = name, description = intro, content = body, enabled = true)
                updateContextLibrary(library.copy(
                    worldBooks = listOf(book) + library.worldBooks.filter { it.id != book.id }))
                if (existing != null) "已在世界书库中，并已启用。" else "已导入世界书库并启用，可开始聊天。"
            }
            MarketKind.OTHER -> throw AppFailure("validation", "该类型不支持导入人设/世界书库，可保存到本地或注入会话。")
        }
    }
    fun injectMarketContext(text: String, title: String, sessionId: String? = null) {
        if (text.isBlank()) { notice("人设或世界书内容为空，无法注入。"); return }
        val target = sessionId ?: mutable.value.currentSessionId.takeIf { it.isNotBlank() }
        if (target == null) { newSessionWithMarket(text, title); return }
        val safeTitle = title.replace('\n', ' ').take(80)
        val block = "【$safeTitle】\n${text.trim()}"
        updateSession(target) { s ->
            val previous = s.marketPrompt?.trim().orEmpty()
            s.copy(marketPrompt = if (previous.isEmpty()) block else previous + "\n\n" + block,
                updatedAt = System.currentTimeMillis())
        }
        notice("已注入市场内容；后续消息会携带该背景。")
    }
    fun newSessionWithMarket(text: String, title: String) {
        if (mutable.value.loading || mutable.value.generating) { notice("请先停止生成或等待载入完成。"); return }
        val safeTitle = title.replace('\n', ' ').take(80)
        val session = ChatSession(title = safeTitle.ifBlank { "新对话" },
            marketPrompt = "【$safeTitle】\n${text.trim()}",
            personaId = contextLibrary().selectedPersonaId)
        mutable.update { it.copy(sessions = listOf(session) + it.sessions, currentSessionId = session.id, pendingAttachments = emptyList()) }
        persist(); notice("已新建会话并注入市场背景。")
    }
    fun clearMarketContext() {
        val id = mutable.value.currentSessionId
        if (id.isNotBlank()) updateSession(id) { it.copy(marketPrompt = null, updatedAt = System.currentTimeMillis()) }
    }

    fun dismissImport() {
        val preview=mutable.value.importPreview
        mutable.update { it.copy(importPreview=null) }
        if(preview!=null)viewModelScope.launch { repository.discardImport(preview) }
    }
    fun exportTo(uri:Uri) {
        val snapshot=archive()
        viewModelScope.launch {try {
            val bytes=repository.export(snapshot)
            withContext(io) { getApplication<Application>().contentResolver.openOutputStream(uri,"wt")?.use { it.write(bytes) } ?: throw AppFailure("file","无法写入导出位置。") }
            notice("已导出本机聊天文字。不会导出登录凭据或 API Key；附件原文件不包含在导出中。")
        }catch(e:Exception){notice(safe(e,"导出失败，请检查文件位置。"))} }
    }
    override fun onCleared() { stopRemoteSpeech();engine.cancel();summaryEngine.cancel();saves.close();super.onCleared() }
}
