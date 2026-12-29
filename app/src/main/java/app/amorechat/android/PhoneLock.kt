package app.amorechat.android

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.provider.Settings
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 人设锁手机：任一人设开启即生效；状态镜像到 SharedPreferences 供服务读取。 */
internal object PhoneLock {
    private const val PREFS = "amore_phone_lock"

    fun sync(context: Context, library: ContextLibrary) {
        val persona = library.personas.firstOrNull { it.phoneLockEnabled }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", persona != null)
            .putString("persona", persona?.name.orEmpty())
            .putStringSet("allowed", persona?.phoneLockAllowedPackages.orEmpty().toSet()).apply()
        if (persona != null && hasUsageAccess(context) && Settings.canDrawOverlays(context)) {
            runCatching {
                val intent = Intent(context, PhoneLockService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        } else {
            runCatching { context.stopService(Intent(context, PhoneLockService::class.java)) }
        }
    }

    fun enabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("enabled", false)

    fun personaName(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("persona", "").orEmpty()

    fun allowedPackages(context: Context): Set<String> =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet("allowed", emptySet()).orEmpty()

    /** 可勾选的已安装 App（有桌面入口、排除 AmoreChat 自己），按名称排序。 */
    fun launchableApps(context: Context): List<Pair<String, String>> = runCatching {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != context.packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())

    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun openUsageSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun openOverlaySettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/**
 * 前台服务轮询使用情况：前台包名不是 AmoreChat（系统设置/系统界面除外，
 * 保证能回去关权限）就立刻把 AmoreChat 拉回前台。悬浮窗权限是安卓
 * 后台拉起 Activity 的豁免条件，两项权限缺一不启动。
 */
class PhoneLockService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var lastLaunchAt = 0L
    private var overlay: View? = null
    private var overlayPkg: String? = null
    private var gracePkg: String? = null
    private var graceUntil = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!PhoneLock.enabled(this) || !PhoneLock.hasUsageAccess(this) ||
            !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification())
        if (job?.isActive != true) {
            job = scope.launch {
                while (isActive) {
                    if (!PhoneLock.enabled(this@PhoneLockService)) break
                    checkForeground()
                    delay(600)
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    private fun checkForeground() {
        val now = System.currentTimeMillis()
        if (overlay != null) return
        val pkg = foregroundPackage(now) ?: return
        if (pkg == packageName || pkg in ALLOWED || pkg in PhoneLock.allowedPackages(this)) return
        if (pkg == gracePkg && now < graceUntil) return
        lastLaunchAt = now
        showLockCard(pkg)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 打开未勾选 App：全屏深色底+白卡（头像/名字/AI 真输出/倒计时/回到 AmoreChat）。 */
    private fun showLockCard(pkg: String) {
        mainHandler.post {
            if (overlay != null) return@post
            val name = PhoneLock.personaName(this).ifBlank { "TA" }
            val appLabel = runCatching {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            val root = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#141E2E"))
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(28), dp(36), dp(28), dp(28))
                background = GradientDrawable().apply {
                    setColor(Color.WHITE); cornerRadius = dp(32).toFloat()
                }
            }
            val avatar = TextView(this).apply {
                text = name.take(1); textSize = 34f; gravity = Gravity.CENTER
                setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#2B3446"))
                }
            }
            card.addView(avatar, LinearLayout.LayoutParams(dp(96), dp(96)))
            card.addView(TextView(this).apply {
                text = name; textSize = 16f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#D9A441"))
                setPadding(0, dp(14), 0, 0)
            })
            val title = TextView(this).apply {
                text = "…"; textSize = 20f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#1F2A3D"))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(28), 0, 0)
            }
            card.addView(title)
            val body = TextView(this).apply {
                text = "正在生成…"; textSize = 16f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#5A6B82"))
                setPadding(0, dp(18), 0, 0)
            }
            card.addView(body)
            val countdown = TextView(this).apply {
                textSize = 13f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#9AA7B8"))
                setPadding(0, dp(22), 0, 0)
            }
            card.addView(countdown)
            card.addView(Button(this).apply {
                text = "回到 AmoreChat"; textSize = 16f
                setTextColor(Color.parseColor("#1F2A3D"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EEF1F5")); cornerRadius = dp(18).toFloat()
                }
                setOnClickListener {
                    removeOverlay()
                    runCatching {
                        startActivity(Intent(this@PhoneLockService, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    }
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(60)).apply {
                topMargin = dp(36)
            })
            root.addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                leftMargin = dp(24); rightMargin = dp(24)
            })
            val type = if (Build.VERSION.SDK_INT >= 26)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, type,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT)
            runCatching {
                (getSystemService(WINDOW_SERVICE) as WindowManager).addView(root, params)
                overlay = root; overlayPkg = pkg
            }.onFailure {
                // 悬浮窗加不上时退回原行为：直接拉回 AmoreChat。
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
                return@post
            }
            // 10 分钟倒计时，归零自动解开并放行该 App 10 分钟。
            var remain = 10 * 60
            lateinit var tick: Runnable
            tick = Runnable {
                if (overlay !== root) return@Runnable
                countdown.text = "还有 ${remain / 60} 分钟 自动解开"
                if (remain <= 0) {
                    gracePkg = pkg; graceUntil = System.currentTimeMillis() + 10 * 60_000L
                    removeOverlay(); return@Runnable
                }
                remain--; mainHandler.postDelayed(tick, 1000)
            }
            mainHandler.post(tick)
            generateCardText(name, appLabel, title, body)
        }
    }

    private fun removeOverlay() {
        mainHandler.post {
            overlay?.let { view ->
                runCatching {
                    (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view)
                }
            }
            overlay = null; overlayPkg = null
        }
    }

    /** 卡片文案真调当前模型（带人设注入），不写模板；失败显示原因。 */
    private fun generateCardText(name: String, appLabel: String,
                                 title: TextView, body: TextView) {
        scope.launch {
            try {
                val archive = LocalArchiveRepository(this@PhoneLockService).load()
                val library = ContextLibrary.decode(archive.preferences.contextJson)
                val persona = library.personas.firstOrNull { it.phoneLockEnabled }
                    ?: throw AppFailure("config", "锁手机人设已关闭。")
                val secrets = AndroidSecretStore(this@PhoneLockService)
                val selectedId = archive.preferences.selectedModelId
                var model = archive.models.firstOrNull { it.id == selectedId }
                var credential = model?.let { secrets.modelKey(it.id) }.orEmpty()
                if (model == null) {
                    val token = secrets.loadSession()?.token.orEmpty()
                    if (token.isBlank()) throw AppFailure("config", "请先登录并选择可用模型。")
                    model = HttpAmoreApi(this@PhoneLockService).serverModels(token)
                        .firstOrNull { it.id == selectedId }
                        ?: throw AppFailure("config", "请先选择可用模型。")
                    credential = token
                }
                if (credential.isBlank())
                    throw AppFailure("config", "此模型没有已保存的 API Key。")
                val engineOn = archive.preferences.personaEngine && persona.engineEnabled
                val prompt = "用户刚打开了「$appLabel」，被你锁手机拦下了。" +
                    "以你的口吻写锁屏卡片：第一行一个短标题（不超过12字），" +
                    "第二行一句话（不超过40字）。只输出这两行，不要解释。"
                val libraryPrompt = ContextLibrary(
                    personas = listOf(persona), worldBooks = library.worldBooks,
                    selectedPersonaId = persona.id,
                ).injectionText(prompt, archive.sessions, archive.selectedSessionId,
                    System.currentTimeMillis(), engineEnabled = engineOn)
                val text = collectChatReply(HttpChatEngine(this@PhoneLockService),
                    ChatRequest(model, listOf(ChatMessage(role = "user", content = prompt)),
                        thinking = false, search = false, libraryPrompt = libraryPrompt,
                        personaEngine = engineOn, maxTokens = 200), credential).trim()
                val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
                if (lines.isEmpty()) throw AppFailure("empty", "模型没有输出。")
                mainHandler.post {
                    title.text = lines.first().take(24)
                    body.text = lines.drop(1).joinToString(" ").ifBlank { lines.first() }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    title.text = name
                    body.text = "生成失败：${e.message ?: "未知错误"}"
                }
            }
        }
    }

    private fun foregroundPackage(now: Long): String? {
        val manager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return null
        var latest: String? = null
        var latestAt = 0L
        runCatching {
            val events = manager.queryEvents(now - 10_000, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if ((event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) &&
                    event.timeStamp >= latestAt) {
                    latestAt = event.timeStamp
                    latest = event.packageName
                }
            }
        }
        if (latest != null) return latest
        // 事件窗口没抓到时退回最近使用统计（部分机型事件延迟）。
        return runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000, now)
                .maxByOrNull { it.lastTimeUsed }?.packageName
        }.getOrNull()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "锁手机",
            NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val name = PhoneLock.personaName(this).ifBlank { "TA" }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("锁手机已开启")
            .setContentText("$name 锁着手机，打开未勾选的 App 会返回 AmoreChat")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private companion object {
        const val CHANNEL = "phone_lock"
        const val NOTIFICATION_ID = 42020
        // 系统设置必须放行：否则没法回去关使用情况/悬浮窗权限。
        val ALLOWED = setOf(
            "com.android.settings", "com.android.systemui",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
        )
    }
}
