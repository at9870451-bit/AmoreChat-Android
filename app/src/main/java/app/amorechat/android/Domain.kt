package app.amorechat.android

import androidx.compose.runtime.Immutable
import java.io.File
import java.util.UUID

const val BACKEND_ORIGIN = "https://ww.uc0.cn"
const val BACKUP_BACKEND_ORIGIN = "https://www.daykai.asia"
const val API_BACKEND_ORIGIN = "https://api.daykai.asia"
const val APP_VERSION = "0.4.0"
fun newId(): String = UUID.randomUUID().toString()

@Immutable
data class Attachment(
    val id: String = newId(), val name: String, val mime: String,
    val localPath: String = "", val text: String = "", val missing: Boolean = false,
    val localOnly: Boolean = false,
    /** 语音条时长（秒，0=未知，播放时按文件探测）；text 存转文字稿。 */
    val durationSec: Int = 0,
)
@Immutable
data class ChatMessage(
    val id: String = newId(), val role: String, val content: String = "",
    val reasoning: String = "", val createdAt: Long = System.currentTimeMillis(),
    val status: String = "done", val failure: String = "",
    val attachments: List<Attachment> = emptyList(), val sources: List<WebSource> = emptyList(),
    val vote: Int = 0, val reasoningMillis: Long = 0L,
    // The displayed version lives in the regular message fields. These are the other
    // versions in order, with the displayed version inserted at replyVersionIndex.
    val otherReplyVersions: List<ReplyVersion> = emptyList(), val replyVersionIndex: Int = 0,
    // 输出模式在生成开始时定死：true=语音条，false=文本，中途不互转。
    val voiceReply: Boolean = false,
) {
    val replyVersionCount: Int get() = otherReplyVersions.size + 1
}
@Immutable
data class ReplyVersion(
    val content: String, val reasoning: String, val createdAt: Long,
    val status: String, val failure: String, val attachments: List<Attachment>,
    val sources: List<WebSource>, val vote: Int, val reasoningMillis: Long,
    val voiceReply: Boolean = false,
)
@Immutable
data class WebSource(val title: String, val url: String)
@Immutable
data class ChatSession(
    val id: String = newId(), val title: String = "新对话",
    val messages: List<ChatMessage> = emptyList(), val updatedAt: Long = System.currentTimeMillis(),
    val draft: String = "", val pinned: Boolean = false,
    val compaction: CompactionState? = null, val draftAttachments: List<Attachment> = emptyList(),
    val marketPrompt: String? = null,
    val isEditSnapshot: Boolean = false,
    /** 会话所属人设；空=旧存档未归属，记忆注入时不跨人设使用。 */
    val personaId: String = "",
)
@Immutable
data class CompactionState(val summary: String, val coveredIds: List<String>, val digest: String, val lastUserId: String,
    val sourceIds: List<String> = emptyList(), val sourceDigest: String = "", val modelId: String = "", val createdAt: Long = 0)

@Immutable
data class ModelProfile(
    val id: String = newId(), val name: String, val baseUrl: String, val model: String,
    val server: Boolean = false, val thinking: Boolean = true, val search: Boolean = false,
    val maxOutput: Int = 4096, val thinkingProtocol: String = "auto", val stableModel: String = "", val appendV1:Boolean=true,
    /** 接口 capabilities 原始值（图片/音色/搜索/推理识别优先用它，见 ModelsUi）。 */
    val capabilities: List<String> = emptyList(),
)

/** 远程音色（GET /api/v1/public/voices，字段容错解析见 Network）。 */
@Immutable
data class RemoteVoice(
    val id: String, val name: String, val provider: String = "",
    val previewUrl: String = "", val gender: String = "", val language: String = "",
)

/** 远程公告（GET /api/v1/public/announcements）。 */
@Immutable
data class Announcement(
    val id: String, val title: String, val body: String = "",
    val level: String = "info", val url: String = "",
)

/** TTS / 生图返回的媒体字节（mime 已归一化，如 audio/mpeg、image/png）。 */
class MediaBytes(val bytes: ByteArray, val mime: String)
@Immutable
data class Account(
    val id: Long, val username: String, val balance: Long, val inviteCode: String,
    val inviteCount: Int, val enabled: Boolean = true,
    val membershipExpiresAt: String? = null, val membershipPlan: String? = null,
)
data class AuthSession(
    val token: String, val refreshToken: String?, val expiresAt: Long, val account: Account,
    val renewalRequired: Boolean = false, val refreshPending: Boolean = false,
)
data class MembershipPlan(
    val id: Long, val name: String, val description: String, val priceCents: Long,
    val mode: String, val durationDays: Int, val quotaTokens: Long, val enabled: Boolean, val sortOrder: Int,
) { val isTime get() = mode == "TIME" }
data class MembershipProvider(val id: Long, val code: String, val name: String, val channel: String, val enabled: Boolean)
data class MembershipOrder(
    val orderNo: String, val planName: String, val amountCents: Long, val mode: String,
    val durationDays: Int, val quotaTokens: Long, val provider: String, val status: String,
    val payUrl: String?, val createdAt: String, val paidAt: String?, val expiresAt: String,
) { val isPaid get() = status == "PAID" }
data class LedgerEntry(val id: Long, val delta: Long, val balanceAfter: Long, val reason: String, val createdAt: String)
data class LedgerPage(val balance: Long, val items: List<LedgerEntry>)
data class PublicConfig(val signupBonus: Long = 0, val inviteBonus: Long = 0,
    val adEnabled:Boolean=false,val adTitle:String="",val adLink:String="",val adImageUrl:String="")
data class HelpPage(val title: String = "帮助与反馈", val body: String = "", val images: List<String> = emptyList(), val qqGroup: String = "", val qqLink: String = "")
enum class MarketKind(val api: String, val label: String) {
    PERSONA("PERSONA", "人设"), WORLDBOOK("WORLDBOOK", "世界书"), OTHER("OTHER", "其他");
    companion object { fun from(value: String) = entries.firstOrNull { it.api == value } ?: OTHER }
}
data class MarketItem(
    val id: Long, val kind: MarketKind, val title: String, val description: String,
    val fileName: String, val contentType: String, val sizeBytes: Long, val sha256: String,
    val owner: String, val createdAt: String, val downloadUrl: String,
    // 可选新字段：旧后端不返回时为 null/空，解析不崩。
    val coverUrl: String? = null, val tags: List<String> = emptyList(),
    val gender: String = "", val intro: String = "",
)
/** 上传可选字段：封面图文件（image/jpeg）+ 标签/性别/简介。 */
/** 表单上传结果：coverDropped=true 表示后端未保存封面（拒绝或忽略 cover 字段）。 */
data class MarketUploadResult(val item: MarketItem, val coverDropped: Boolean = false)
data class MarketUploadMeta(
    val coverFile: File? = null, val tags: List<String> = emptyList(),
    val gender: String = "", val intro: String = "",
)
@Immutable
data class Preferences(
    val appearance: String = "system", val fontScale: Float = 1f,
    // thinking/search 内置默认开启且发送时强制（见 AmoreViewModel.generate），
    // 字段保留兼容旧存档，不再有 UI 开关。
    val foldReasoning: Boolean = true, val thinking: Boolean = true,
    val search: Boolean = true, val selectedModelId: String = "",
    val avatarPath: String = "", val language: String = "zh-Hans",
    val voiceName: String = "", val muted: Boolean = true, val backgroundRefresh: Boolean = false,
    val selectedServerModel: String = "",
    val contextJson: String = "", val summaryJson: String = "",
    /** 主题动态背景（粒子）开关，默认开，设置-外观里可关。 */
    val themeAmbient: Boolean = true,
    /** 全局远程音色 id（人设未选音色时用它；空 = 系统朗读）。 */
    val remoteVoiceId: String = "",
    /** 已读公告 id 列表（逗号分隔），已读不重复弹。 */
    val announcementsRead: String = "",
    /** 人设引擎全局开关（活人感+记忆短版注入），默认开启，设置里可关。 */
    val personaEngine: Boolean = true,
    /** 通知模式：自主动态/回复完成走系统通知栏（安卓无灵动岛，用高优先级悬浮通知）。默认开。 */
    val notifications: Boolean = true,
    /** AI每条回复自动回语音条（TTS人设音色），默认开，设置-语音里可关；关掉不再自动合成语音条。 */
    val aiVoiceReply: Boolean = true,
)
data class Archive(
    val sessions: List<ChatSession> = emptyList(), val models: List<ModelProfile> = emptyList(),
    val selectedSessionId: String = "", val preferences: Preferences = Preferences(),
)
@Immutable
data class ImportPreview(val sessions: List<ChatSession>, val duplicates: Int = 0, val warnings: List<String> = emptyList())
@Immutable
data class AppState(
    val sessions: List<ChatSession> = emptyList(), val currentSessionId: String = "",
    val models: List<ModelProfile> = emptyList(), val serverModels: List<ModelProfile> = emptyList(),
    val preferences: Preferences = Preferences(), val account: Account? = null,
    val accountStatus: String = "访客 · 聊天只保存在本机", val ledger: List<LedgerEntry> = emptyList(),
    val config: PublicConfig = PublicConfig(), val help: HelpPage = HelpPage(),
    val generating: Boolean = false, val loading: Boolean = true, val accountBusy: Boolean = false,
    val notice: String = "", val importPreview: ImportPreview? = null,
    val pendingAttachments: List<Attachment> = emptyList(), val lastAccountSync: Long = 0L,
    val searchTargetMessageId: String? = null,
    val summaryStatus: Map<String, String> = emptyMap(), val summaryRunning: Set<String> = emptySet(),
    val announcements: List<Announcement> = emptyList(),
    /** 正在远程 TTS 播放的消息 id（空 = 没在播）。 */
    val remoteSpeakingId: String = "",
    /** 自主模式刚生成内容的横幅提示（点开进小手机对应页）。 */
    val autonomousBanner: AutonomousBanner? = null,
    /** 跳进小手机指定页的深链（横幅点开时设置，PhoneScreen 消费）。 */
    val phoneDeepLink: PhoneDeepLink? = null,
    /** AI 想检查用户小手机的待确认请求（人设 id/名），弹窗同意/拒绝。 */
    val phoneCheckPersonaId: String = "",
    val phoneCheckPersonaName: String = "",
    /** 查手机动画阶段：0无 1请求卡 2拿走手机 3正在操作。 */
    val phoneCheckStage: Int = 0,
) {
    val current: ChatSession? get() = sessions.firstOrNull { it.id == currentSessionId }
    val allModels: List<ModelProfile> get() = serverModels + models
    val selectedModel: ModelProfile? get() = allModels.firstOrNull { it.id == preferences.selectedModelId }
    val currentMarketTitle: String? get() = current?.marketPrompt?.lineSequence()?.firstOrNull()
        ?.trim()?.trim('【', '】')?.takeIf { it.isNotBlank() }
}

/** 自主模式横幅：文案 + 小手机目标路由（taDiary/taFeed/ai:<appId>）+ 假微信联系人。 */
@Immutable
data class AutonomousBanner(val text: String, val route: String,
                            val contact: String? = null, val at: Long = System.currentTimeMillis(),
                            val personaId: String = "")
@Immutable
data class PhoneDeepLink(val route: String, val mine: Boolean,
                         val contact: String? = null, val nonce: Long = System.currentTimeMillis(),
                         val personaId: String = "")

sealed interface ChatEvent {
    data class Text(val value: String) : ChatEvent
    data class Reasoning(val value: String) : ChatEvent
    data class Sources(val value: List<WebSource>) : ChatEvent
    /** 图片模型回复的图片（https URL 或 data:image/...;base64,...）。 */
    data class Image(val value: String) : ChatEvent
    /** 音色模型回复的音频（data:audio/...;base64,...）。 */
    data class Audio(val value: String) : ChatEvent
    data class Completed(val finish: String, val balance: Long? = null) : ChatEvent
}
data class ChatRequest(val model: ModelProfile, val messages: List<ChatMessage>, val thinking: Boolean, val search: Boolean, val marketPrompt: String? = null, val libraryPrompt: String? = null, val summaryOnly: Boolean = false,
    /** 人设引擎短版提示词注入（主聊天/自主/假微信/笔记），JSON 类任务不开。 */
    val personaEngine: Boolean = false,
    /** 本轮输出上限（空 = 用模型 maxOutput）；引擎开启时收紧省 token、快响应。 */
    val maxTokens: Int? = null)
class AppFailure(val kind: String, override val message: String) : Exception(message)

// No response bodies, passwords, tokens or chat contents belong in exception messages/logs.
interface AmoreApi {
    suspend fun login(username: String, password: String): AuthSession
    suspend fun register(username: String, password: String, inviteCode: String): AuthSession
    suspend fun me(token: String): Account
    suspend fun refresh(refreshToken: String): AuthSession
    suspend fun logout(token: String)
    suspend fun serverModels(token: String): List<ModelProfile>
    suspend fun ledger(token: String): LedgerPage
    suspend fun publicConfig(): PublicConfig
    suspend fun help(): HelpPage
    suspend fun feedback(token: String, content: String, contact: String, requestId: String): String
    suspend fun marketItems(kind: String, query: String): List<MarketItem> = emptyList()
    suspend fun marketLimit(): Long = 0
    suspend fun marketDownload(item: MarketItem, destination: File) = Unit
    suspend fun marketUpload(token: String, file: File, name: String, kind: MarketKind, title: String, description: String,
                             meta: MarketUploadMeta = MarketUploadMeta()): MarketItem =
        throw AppFailure("protocol", "市场未实现")
    suspend fun marketDelete(token: String, id: Long) = Unit
    suspend fun membershipPlans(): List<MembershipPlan> = emptyList()
    suspend fun membershipProviders(): List<MembershipProvider> = emptyList()
    suspend fun createMembershipOrder(token: String, planId: Long, provider: String): MembershipOrder =
        throw AppFailure("protocol", "会员未实现")
    suspend fun membershipOrder(token: String, orderNo: String): MembershipOrder =
        throw AppFailure("protocol", "会员未实现")
    suspend fun themeGallery(): List<ThemeSummary> = emptyList()
    suspend fun themeConfig(id: Long): ThemeConfig = throw AppFailure("protocol", "主题暂不可用")
    suspend fun discover(baseUrl:String,apiKey:String,appendV1:Boolean):List<String> = discover(baseUrl,apiKey)
    suspend fun discover(baseUrl: String, apiKey: String): List<String>
    /** 以下走现有后端 base（BackendRoutes），未上线时抛错由调用方降级，不硬编码域名。 */
    suspend fun remoteVoices(): List<RemoteVoice> = emptyList()
    suspend fun announcements(): List<Announcement> = emptyList()
    suspend fun tts(text: String, voice: String, model: String, token: String?): MediaBytes =
        throw AppFailure("protocol", "远程音色暂不可用。")
    suspend fun generateImage(prompt: String, model: String, token: String?): MediaBytes =
        throw AppFailure("protocol", "图片生成暂不可用。")
    /** 语音转文字（后端 /api/v1/stt，未上线时抛错由调用方提示）。 */
    suspend fun transcribe(file: File, mime: String, token: String?): String =
        throw AppFailure("protocol", "语音转文字暂不可用。")
}
interface ChatEngine {
    suspend fun stream(request: ChatRequest, credential: String, onEvent: suspend (ChatEvent) -> Unit)
    fun cancel()
}
interface SecretStore {
    fun loadSession(): AuthSession?
    fun saveSession(value: AuthSession?)
    fun modelKey(id: String): String?
    fun saveModelKey(id: String, key: String?)
    fun clearCdnCookies()
}
interface ArchiveRepository {
    suspend fun load(): Archive
    suspend fun save(archive: Archive)
    suspend fun prepareImport(bytes: ByteArray, name: String, existing: List<ChatSession>): ImportPreview
    suspend fun prepareImportFile(file: File, name: String, existing: List<ChatSession>): ImportPreview =
        prepareImport(file.readBytes(), name, existing)
    suspend fun export(archive: Archive): ByteArray
    suspend fun attachment(uri: android.net.Uri): Attachment
    suspend fun avatar(uri: android.net.Uri): String
    suspend fun discardImport(preview: ImportPreview) {}
    suspend fun prune(archive: Archive) {}
    suspend fun importFolder(uri: android.net.Uri): List<Attachment> = emptyList()
}
