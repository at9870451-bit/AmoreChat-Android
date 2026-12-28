package app.amorechat.android

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

/** Source text is the key. Unknown text is kept intact, never machine-rewrites user content. */
object Localization {
    var language by mutableStateOf("system")
        private set
    // Cached resolve(): tr() runs in almost every composable, and resolving
    // hit Locale.getDefault() on every single call.
    var resolved by mutableStateOf(resolve("system"))
        private set
    fun applyLanguage(value: String) {
        val next = normalize(value)
        if (next != language || resolved != resolve(next)) { language = next; resolved = resolve(next) }
    }
    fun normalize(value: String) = value.takeIf { it in setOf("system", "zh-Hans", "zh-Hant", "en") } ?: "system"
    fun resolve(value: String, locale: Locale = Locale.getDefault()): String = when (normalize(value)) {
        // The product's UI source is Chinese; "system" keeps Chinese buttons on both
        // Chinese and English Android locales instead of turning controls into English.
        "system" -> if (locale.language == "zh" && (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO"))) "zh-Hant" else "zh-Hans"
        else -> normalize(value)
    }
    fun translate(text: String, language: String): String = when (resolve(language)) {
        "en" -> english[text] ?: text
        "zh-Hant" -> traditional[text] ?: text
        else -> text
    }
    // Maps below are static UI catalogues. Chat/server/model/user text must not be passed to tr().
    internal val english: Map<String, String> = baseEnglish + AndroidUiTranslations.english + UiTranslations.english
    internal val traditional: Map<String, String> = baseTraditional + AndroidUiTranslations.traditional + UiTranslations.traditional
}

fun tr(text: String): String = when (Localization.resolved) {
    "en" -> Localization.english[text] ?: text
    "zh-Hant" -> Localization.traditional[text] ?: text
    else -> text
}

/** Reading snapshot + configuration makes language/system-locale changes recompose immediately. */
@Composable
fun T(text: String, modifier: Modifier = Modifier) {
    LocalConfiguration.current
    Text(tr(text), modifier)
}

@Composable
fun AppLanguage(language: String, content: @Composable () -> Unit) {
    LocalConfiguration.current
    // Root can wrap its whole UI without editing chat files. No activity restart or persistence here.
    Localization.applyLanguage(language)
    content()
}

private val baseEnglish = mapOf(
    "语言" to "Language", "跟随系统" to "System", "简体中文" to "Simplified Chinese", "繁體中文" to "Traditional Chinese",
    "系统语言" to "System language", "语音" to "Voice", "系统语音" to "System voice", "系统默认语音" to "System default voice",
    "朗读语音" to "Reading voice", "试听" to "Preview", "确认保存" to "Save selection", "取消" to "Cancel",
    "静音" to "Mute", "默认不自动朗读；试听仅在点击后播放。" to "No automatic speech. Preview plays only when tapped.",
    "只列出本机可用、无需网络的系统 TTS 语音。不调用外部语音服务。" to "Only installed offline system TTS voices are listed. No external voice service is used.",
    "未找到可用的离线系统语音，请在 Android 系统设置安装语音数据。" to "No offline voice is installed. Install voice data in Android system settings.",
    "语音引擎初始化失败。" to "The speech engine could not start.",
    "你好，这是语音试听。" to "Hello, this is a voice preview.",
    "后台刷新" to "Background refresh", "允许匿名后台刷新" to "Allow anonymous background refresh",
    "仅刷新公开配置；不读取账号、凭据、Cookie、聊天，不生成回复或产生模型费用。" to "Refresh public configuration only. No account, credentials, cookies or chats; no generation or model charges.",
    "由 Android 尽力安排，最短间隔 15 分钟，单次最多 20 秒；不是后台聊天保活。关闭会取消任务。" to "Android schedules this best effort, at least 15 minutes apart and at most 20 seconds per run. This does not keep chats alive. Turning it off cancels the task.",
    "公开缓存最多保留 7 天，只有回到前台后才可能采用。" to "Public cache is valid for up to 7 days and may be adopted only in the foreground.",
    "当前设备无法安排后台刷新，未启用。" to "Background scheduling is unavailable on this device. It remains off.",
    "语言切换立即应用于已接入的页面；部分页面与服务端内容尚未翻译。" to "Language changes apply immediately to integrated pages. Some screens and server content are not translated yet.",
    "检查更新" to "Check for updates", "Android 版本" to "Android version", "打开官方网站" to "Open official website",
    "当前公开版本目录是 iOS 发布包，不能作为 Android 更新，也不会下载或安装 IPA。Android 新版本请以官网单独公布的 APK 为准。" to "The public release catalogue currently lists iOS packages, not Android updates. No IPA is downloaded or installed. Use only an Android APK explicitly published on the official site.",
    "DeepSeek 官网导入" to "Import from DeepSeek website", "选择 DeepSeek ZIP" to "Choose DeepSeek ZIP", "返回" to "Back",
    "目录导入" to "Import folder", "选择目录" to "Choose folder", "从 JSON 或 DeepSeek ZIP 导入" to "Import JSON or DeepSeek ZIP",
    "选择文件并预览" to "Choose file and preview", "关闭" to "Close", "获取官网导出并预览" to "Get official export and preview",
    "我已了解，打开独立登录页面" to "Open isolated sign-in page", "登录需你手动完成。只有点击获取后才请求官方导出，得到 ZIP 后仅生成本机预览，仍需你确认导入。" to "Sign in manually. Export starts only when you tap Get. The ZIP is prepared as a local preview; importing still requires your confirmation.",
    "此设备的 WebView 不支持安全的独立临时 Profile 或同源消息通道，未打开登录页。请在浏览器自行登录官网导出原始 ZIP，再使用文件选择器导入。" to "This WebView does not support an isolated temporary profile or an origin-aware message channel. No sign-in page was opened. Export the original ZIP in your browser, then choose it here.",
    "未导入任何聊天。官网接口变化、下载重定向或跨域限制都会安全停止，可改用原始 ZIP。" to "No chats have been imported. API changes, redirects or CORS restrictions stop this safely. You can use the original ZIP instead.",
    "打开 DeepSeek 官网" to "Open DeepSeek website", "独立临时网页登录数据会在关闭时删除；不会读取或清理网络验证页面的 Cookie。" to "The temporary sign-in profile is deleted on close. Other verification cookies are never read or cleared.",
    "正在准备临时网页…" to "Preparing isolated page…", "等待手动登录" to "Waiting for manual sign-in", "正在等待官网导出…" to "Waiting for official export…",
    "正在接收 ZIP…" to "Receiving ZIP…", "安全校验失败，请使用原始 ZIP 导入。" to "Security validation failed. Please import the original ZIP.",
    "获取失败或官网不支持直接下载，请使用原始 ZIP 导入。" to "Export failed or the website does not support direct download. Please import the original ZIP.",
    "下载超时，已停止获取。" to "The download timed out and was stopped.", "网页已变化，已停止获取。" to "The page changed. Export was stopped.",
    "图片预览" to "Image preview", "加载中…" to "Loading…", "图片获取失败，未重试。" to "The image could not be fetched. No retry was made.",
    "仅在点击后匿名获取官方公开图片，不发送账号或聊天，不跟随重定向。" to "Official public images are fetched anonymously only after a tap, without account/chat data or redirects."
)

private val baseTraditional = mapOf(
    "语言" to "語言", "跟随系统" to "跟隨系統", "简体中文" to "簡體中文", "系统语言" to "系統語言",
    "语音" to "語音", "系统语音" to "系統語音", "系统默认语音" to "系統預設語音", "朗读语音" to "朗讀語音",
    "试听" to "試聽", "确认保存" to "確認儲存", "取消" to "取消", "静音" to "靜音",
    "后台刷新" to "背景更新", "允许匿名后台刷新" to "允許匿名背景更新", "检查更新" to "檢查更新",
    "打开官方网站" to "開啟官方網站", "DeepSeek 官网导入" to "DeepSeek 官網匯入", "选择 DeepSeek ZIP" to "選擇 DeepSeek ZIP",
    "目录导入" to "目錄匯入", "选择目录" to "選擇目錄", "从 JSON 或 DeepSeek ZIP 导入" to "從 JSON 或 DeepSeek ZIP 匯入",
    "选择文件并预览" to "選擇檔案並預覽", "关闭" to "關閉", "返回" to "返回", "图片预览" to "圖片預覽",
    "获取官网导出并预览" to "取得官網匯出並預覽", "打开 DeepSeek 官网" to "開啟 DeepSeek 官網",
    "我已了解，打开独立登录页面" to "我已瞭解，開啟獨立登入頁面", "等待手动登录" to "等待手動登入",
    "正在等待官网导出…" to "正在等待官網匯出…", "正在接收 ZIP…" to "正在接收 ZIP…", "加载中…" to "載入中…"
)

private object AndroidUiTranslations {
    val english = mapOf(
        "你好，我能帮什么忙吗？" to "Hello, how can I help?",
        "设置" to "Settings",
        "关闭设置" to "Close settings",
        "账户管理" to "Account",
        "数据管理" to "Data",
        "应用" to "App",
        "语言" to "Language",
        "外观" to "Appearance",
        "字体大小" to "Text Size",
        "个性化" to "Personalization",
        "语音" to "Voice",
        "朗读音色" to "Read-Aloud Voice",
        "关于" to "About",
        "检查更新" to "Check for Updates",
        "服务协议" to "Terms of Service",
        "帮助与反馈" to "Help and Feedback",
        "退出登录" to "Sign Out",
        "退出登录不可用" to "Sign Out Unavailable",
        "新建对话" to "New Chat",
        "打开历史对话" to "Open Chats",
        "关闭侧边栏" to "Close Sidebar",
        "搜索对话内容…" to "Search chats...",
        "快捷提问" to "Quick Prompts",
        "管理对话" to "Manage Chats",
        "完成管理" to "Done Managing",
        "置顶" to "Pinned",
        "今天" to "Today",
        "昨天" to "Yesterday",
        "7 天内" to "Last 7 Days",
        "30 天内" to "Last 30 Days",
        "更早" to "Earlier",
        "暂无历史对话" to "No chats yet",
        "没有匹配的对话" to "No matching chats",
        "仅保存在本机" to "Stored on this device",
        "访客" to "Guest",
        "打开设置" to "Open Settings",
        "深度思考" to "Deep Thinking",
        "智能搜索" to "Web Search",
        "发消息或按住说话" to "Message or hold to speak",
        "消息" to "Messages",
        "拍照" to "Camera",
        "相册" to "Photos",
        "文件" to "Files",
        "添加附件" to "Add Attachment",
        "收起附件选项" to "Close Attachments",
        "语音输入" to "Voice Input",
        "发送消息" to "Send Message",
        "停止生成" to "Stop Generating",
        "未连接后端" to "Backend not connected",
        "关闭" to "Close",
        "开启" to "Enable",
        "取消" to "Cancel",
        "保存" to "Save",
        "删除" to "Delete",
        "重命名" to "Rename",
        "系统" to "System",
        "浅色" to "Light",
        "深色" to "Dark",
        "朗读回复" to "Read Aloud",
        "开启朗读" to "Unmute Reading",
        "静音朗读" to "Mute Reading",
        "完成" to "Done",
        "拍照添加附件" to "Take Photo",
        "从相册选取照片" to "Choose Photo",
        "从文件选取附件" to "Choose File",
        "当前设备没有可用相机。" to "Camera unavailable on this device.",
        "重命名对话" to "Rename Chat",
        "删除对话" to "Delete Chat",
        "本机记录" to "Local Data",
        "导出" to "Export",
        "清理" to "Cleanup",
        "会话" to "Chats",
        "本机版本" to "Installed Version",
        "重新检查" to "Check Again",
        "尚无正式发布版本。" to "No public release yet.",
        "分享会话 JSON" to "Share Chats JSON",
        "准备会话 JSON" to "Prepare Chats JSON",
        "清除本机所有会话和附件" to "Delete All Local Chats and Attachments",
        "永久清除" to "Delete Permanently",
        "试听" to "Preview Voice",
        "停止试听" to "Stop Preview",
        "系统默认" to "System Default",
        "AI 模型" to "AI Models",
        "添加模型 / 服务商" to "Add Model / Provider",
        "模型与服务商" to "Models & Providers",
        "添加模型" to "Add Model",
        "模型 ID" to "Model ID",
        "服务商" to "Provider",
        "API 密钥" to "API Key",
        "连接地址" to "Endpoint",
        "已保存的模型" to "Saved Models",
        "当前使用" to "Active Model",
        "未配置" to "Not Configured",
        "选择模型" to "Choose Model",
        "联网搜索可能产生额外费用" to "Web Search May Cost Extra",
        "开启联网搜索" to "Enable Web Search",
        "请先在设置中添加可用的 AI 模型。" to "Add an AI model in Settings first.",
        "加载更早的消息" to "Load Earlier Messages",
        "从此处删除" to "Delete from Here",
        "重新生成" to "Regenerate"
    )
    val traditional = mapOf(
        "你好，我能帮什么忙吗？" to "你好，我能幫什麼忙嗎？",
        "设置" to "設定",
        "关闭设置" to "關閉設定",
        "账户管理" to "帳號管理",
        "数据管理" to "資料管理",
        "应用" to "應用",
        "语言" to "語言",
        "外观" to "外觀",
        "字体大小" to "字體大小",
        "个性化" to "個人化",
        "语音" to "語音",
        "朗读音色" to "朗讀音色",
        "关于" to "關於",
        "检查更新" to "檢查更新",
        "服务协议" to "服務協議",
        "帮助与反馈" to "幫助與回饋",
        "退出登录" to "登出",
        "退出登录不可用" to "無法登出",
        "新建对话" to "建立對話",
        "打开历史对话" to "開啟歷史對話",
        "关闭侧边栏" to "關閉側邊欄",
        "搜索对话内容…" to "搜尋對話內容…",
        "快捷提问" to "快捷提問",
        "管理对话" to "管理對話",
        "完成管理" to "完成管理",
        "置顶" to "釘選",
        "今天" to "今天",
        "昨天" to "昨天",
        "7 天内" to "7 天內",
        "30 天内" to "30 天內",
        "更早" to "更早",
        "暂无历史对话" to "暫無歷史對話",
        "没有匹配的对话" to "沒有符合的對話",
        "仅保存在本机" to "僅儲存於本機",
        "访客" to "訪客",
        "打开设置" to "開啟設定",
        "深度思考" to "深度思考",
        "智能搜索" to "智慧搜尋",
        "发消息或按住说话" to "傳訊息或按住說話",
        "消息" to "訊息",
        "拍照" to "拍照",
        "相册" to "相簿",
        "文件" to "檔案",
        "添加附件" to "新增附件",
        "收起附件选项" to "收起附件選項",
        "语音输入" to "語音輸入",
        "发送消息" to "傳送訊息",
        "停止生成" to "停止生成",
        "未连接后端" to "尚未連接後端",
        "关闭" to "關閉",
        "开启" to "開啟",
        "取消" to "取消",
        "保存" to "儲存",
        "删除" to "刪除",
        "重命名" to "重新命名",
        "系统" to "系統",
        "浅色" to "淺色",
        "深色" to "深色",
        "朗读回复" to "朗讀回覆",
        "开启朗读" to "開啟朗讀",
        "静音朗读" to "靜音朗讀",
        "完成" to "完成",
        "拍照添加附件" to "拍照新增附件",
        "从相册选取照片" to "從相簿選取照片",
        "从文件选取附件" to "從檔案選取附件",
        "当前设备没有可用相机。" to "目前裝置無法使用相機。",
        "重命名对话" to "重新命名對話",
        "删除对话" to "刪除對話",
        "本机记录" to "本機記錄",
        "导出" to "匯出",
        "清理" to "清理",
        "会话" to "對話",
        "本机版本" to "本機版本",
        "重新检查" to "重新檢查",
        "尚无正式发布版本。" to "尚無正式發佈版本。",
        "分享会话 JSON" to "分享對話 JSON",
        "准备会话 JSON" to "準備對話 JSON",
        "清除本机所有会话和附件" to "清除本機所有對話與附件",
        "永久清除" to "永久清除",
        "试听" to "試聽",
        "停止试听" to "停止試聽",
        "系统默认" to "系統預設",
        "AI 模型" to "AI 模型",
        "添加模型 / 服务商" to "新增模型／服務商",
        "模型与服务商" to "模型與服務商",
        "添加模型" to "新增模型",
        "模型 ID" to "模型 ID",
        "服务商" to "服務商",
        "API 密钥" to "API 密鑰",
        "连接地址" to "連線位址",
        "已保存的模型" to "已儲存的模型",
        "当前使用" to "目前使用",
        "未配置" to "未設定",
        "选择模型" to "選擇模型",
        "联网搜索可能产生额外费用" to "網路搜尋可能產生額外費用",
        "开启联网搜索" to "開啟網路搜尋",
        "请先在设置中添加可用的 AI 模型。" to "請先在設定中新增可用的 AI 模型。",
        "加载更早的消息" to "載入更早的訊息",
        "从此处删除" to "從這裡刪除",
        "重新生成" to "重新生成"
    )
}
