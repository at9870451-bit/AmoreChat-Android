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

/**
 * 锁手机权利：人设开关开启只是授权，绝不立刻锁。
 * 只有 AI 在回复里写 [[锁手机:分钟]] 标记、App 解析到决定后，
 * 才进入锁定期（activeUntil）；到期自动解，[[解锁手机]] 提前解，
 * 用户关掉人设开关也立刻解锁。状态镜像到 SharedPreferences 供服务读取。
 */
internal object PhoneLock {
    private const val PREFS = "amore_phone_lock"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * 同步授权状态。授权本身不启动拦截；只有锁定期内才启动服务。
     * 多人设都授权时，卡片名字/白名单只认正在锁的那个（activePersonaId），
     * 绝不拿第一个授权人设覆盖；没在锁时名字/白名单清空，等谁决定锁谁写入。
     */
    fun sync(context: Context, library: ContextLibrary) {
        val prefs = prefs(context)
        val activeId = prefs.getString("activePersonaId", "").orEmpty()
        val activePersona = library.personas.firstOrNull {
            it.id == activeId && it.phoneLockEnabled }
        val anyGranted = library.personas.any { it.phoneLockEnabled }
        val edit = prefs.edit()
            .putBoolean("granted", anyGranted)
            .putString("grantedPersonaId", activePersona?.id.orEmpty())
            .putString("persona", activePersona?.name.orEmpty())
            .putStringSet("allowed",
                activePersona?.phoneLockAllowedPackages.orEmpty().toSet())
        // 正在锁的人设权利被收回（关开关/删人设）：立刻解锁。
        // 其他人设关授权不影响正在锁的这个。
        if (activeId.isNotBlank() && activePersona == null) {
            edit.putLong("activeUntil", 0L).putString("activePersonaId", "")
                .putString("lockBody", "")
        }
        edit.apply()
        refreshService(context)
    }

    /** 锁定期内才启动前台服务；没锁就停服务，打开其他 App 不受任何影响。 */
    private fun refreshService(context: Context) {
        if (active(context) && hasUsageAccess(context) && Settings.canDrawOverlays(context)) {
            runCatching {
                val intent = Intent(context, PhoneLockService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        } else {
            runCatching { context.stopService(Intent(context, PhoneLockService::class.java)) }
        }
    }

    /** 权限开齐才能真正拦其他 App；没开齐时 AI 决定了也拦不住，要提示用户。 */
    fun canEnforce(context: Context): Boolean =
        hasUsageAccess(context) && Settings.canDrawOverlays(context)

    fun granted(context: Context): Boolean = prefs(context).getBoolean("granted", false)

    fun activeUntil(context: Context): Long = prefs(context).getLong("activeUntil", 0L)

    /** 是否正处于 AI 决定的锁定期（到期自动清掉）。 */
    fun active(context: Context): Boolean {
        val until = activeUntil(context)
        if (until <= 0L) return false
        if (System.currentTimeMillis() >= until) {
            prefs(context).edit().putLong("activeUntil", 0L)
                .putString("activePersonaId", "").putString("lockBody", "").apply()
            return false
        }
        return granted(context)
    }

    /** 兼容旧调用名：enabled 现在只代表「正在锁」，不是「已授权」。 */
    fun enabled(context: Context): Boolean = active(context)

    fun lockBody(context: Context): String = prefs(context).getString("lockBody", "").orEmpty()

    /**
     * 解析 AI 回复里的锁/解锁决定并执行，返回去掉标记的正文。
     * 没授权的人设标记一律忽略（只剥标记不锁）。锁定时长夹在 5..60 分钟。
     */
    fun applyDecision(context: Context, persona: PersonaProfile?, reply: String): String {
        val cleaned = stripMarkers(reply)
        persona ?: return cleaned
        if (!persona.phoneLockEnabled) return cleaned
        val activeId = prefs(context).getString("activePersonaId", "").orEmpty()
        val locking = active(context)
        when (val decision = parseDecision(reply)) {
            is Decision.Lock -> {
                // 已有别的人设在锁：不覆盖他的锁定期/名字/白名单。
                if (locking && activeId.isNotBlank() && activeId != persona.id)
                    return cleaned
                prefs(context).edit()
                    .putBoolean("granted", true)
                    .putString("grantedPersonaId", persona.id)
                    .putString("persona", persona.name)
                    .putStringSet("allowed", persona.phoneLockAllowedPackages.toSet())
                    .putString("activePersonaId", persona.id)
                    .putLong("activeUntil",
                        System.currentTimeMillis() + decision.minutes * 60_000L)
                    .putString("lockBody", cleaned.take(160))
                    .apply()
                refreshService(context)
            }
            Decision.Unlock -> {
                // 只有正在锁的那个能提前解，别的人设解锁标记忽略。
                if (locking && activeId.isNotBlank() && activeId != persona.id)
                    return cleaned
                prefs(context).edit().putLong("activeUntil", 0L)
                    .putString("activePersonaId", "").putString("lockBody", "").apply()
                refreshService(context)
            }
            null -> Unit
        }
        return cleaned
    }

    sealed interface Decision {
        data class Lock(val minutes: Int) : Decision
        data object Unlock : Decision
    }

    // 容忍全角冒号/空格/「分钟」后缀，模型写法稍有出入也能执行且不漏标记。
    private val lockMarker = Regex("\\[\\[\\s*锁手机\\s*(?:[:：]\\s*(\\d{1,3})\\s*(?:分钟)?)?\\s*]]")
    private val unlockMarker = Regex("\\[\\[\\s*解锁手机\\s*]]")

    /** 纯解析（可单测）：最后一个标记为准；锁定时长夹 5..60，缺省 10。
     *  fix38 下沉 amore_core C++，失败回退原正则实现。 */
    fun parseDecision(reply: String): Decision? {
        AmoreCore.lockParse(reply)?.let { parsed ->
            return when (parsed[0]) {
                1 -> Decision.Lock(parsed[1])
                2 -> Decision.Unlock
                else -> null
            }
        }
        return parseDecisionFallback(reply)
    }
    private fun parseDecisionFallback(reply: String): Decision? {
        // 只认独占一行的标记，引用/举例/代码里写标记不误锁。
        val lines = reply.lines().map { it.trim() }
        val lock = lines.mapNotNull { lockMarker.matchEntire(it) }.lastOrNull()
        val unlock = lines.mapNotNull { unlockMarker.matchEntire(it) }.lastOrNull()
        val lockAt = lines.indexOfLast { lockMarker.matches(it) }
        val unlockAt = lines.indexOfLast { unlockMarker.matches(it) }
        return when {
            lock != null && (unlock == null || lockAt > unlockAt) ->
                Decision.Lock((lock.groupValues[1].toIntOrNull() ?: 10).coerceIn(5, 60))
            unlock != null -> Decision.Unlock
            else -> null
        }
    }

    fun stripMarkers(reply: String): String {
        AmoreCore.transform(AmoreCore.OP_LOCK_STRIP, reply)?.let { return it }
        return stripMarkersFallback(reply)
    }
    private fun stripMarkersFallback(reply: String): String {
        if (!lockMarker.containsMatchIn(reply) && !unlockMarker.containsMatchIn(reply))
            return reply
        // 只去掉标记本身，段落空行保留（标记独占一行时不留多余空行）。
        return reply.replace(lockMarker, "").replace(unlockMarker, "")
            .lines().joinToString("\n") { it.trimEnd() }
            .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /**
     * 流式显示用：完整标记剥掉，尾部还没写完的半截标记（如「[[锁手」）
     * 先藏起来，避免生成中途把标记闪给用户看。原文仍保留供完成时解析决定。
     */
    fun visibleStreamingText(reply: String): String {
        AmoreCore.transform(AmoreCore.OP_LOCK_VISIBLE, reply)?.let { return it }
        val text = stripMarkersFallback(reply)
        val at = text.lastIndexOf('[')
        if (at < 0) return text
        val frag = text.substring(at)
        // 尾巴是半截标记（[[锁手 / [[锁手机:1 / [[解锁手机] 等）才藏，普通 [文字 不藏。
        val partial = Regex("^\\[\\[?(?:锁|解|锁手|解锁|锁手机|解锁手机)?\\s*(?:[:：]\\s*\\d{0,3}\\s*(?:分|分钟)?)?\\]?$")
        return if (frag.length <= 16 && partial.matches(frag))
            text.substring(0, at).trimEnd() else text
    }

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
 * 前台服务只在 AI 决定的锁定期内运行：前台包名不是 AmoreChat
 * （白名单/系统设置除外）就出锁屏卡片拦回。没锁时服务根本不启动，
 * 打开其他 App 不受影响。到期自动解锁并停服务。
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
        if (!PhoneLock.active(this)) { removeOverlay(); stopSelf(); return }
        val pkg = foregroundPackage(now) ?: return
        if (pkg == packageName || pkg in ALLOWED || pkg in PhoneLock.allowedPackages(this)) {
            // 已回到 AmoreChat/白名单/设置：卡片自动收起，不再盖屏。
            if (overlay != null) removeOverlay()
            return
        }
        if (overlay != null) return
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
                text = "手机锁住了"; textSize = 20f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#1F2A3D"))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(28), 0, 0)
            }
            card.addView(title)
            val body = TextView(this).apply {
                // 文案就是 AI 决定锁手机时在会话里说的原话，不再二次生成。
                text = PhoneLock.lockBody(this@PhoneLockService)
                    .ifBlank { "$name 决定先把手机锁一会儿。" }
                textSize = 16f; gravity = Gravity.CENTER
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
            // 倒计时到 AI 定的解锁时刻；归零自动解开，之后打开其他 App 不再拦。
            lateinit var tick: Runnable
            tick = Runnable {
                if (overlay !== root) return@Runnable
                val remainMs = PhoneLock.activeUntil(this@PhoneLockService) -
                    System.currentTimeMillis()
                if (remainMs <= 0) {
                    gracePkg = pkg; graceUntil = System.currentTimeMillis() + 60_000L
                    removeOverlay(); stopSelf(); return@Runnable
                }
                val remainMin = ((remainMs + 59_999) / 60_000).toInt()
                countdown.text = "还有 $remainMin 分钟 自动解开"
                mainHandler.postDelayed(tick, 1000)
            }
            mainHandler.post(tick)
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
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "锁手机（TA 决定时）",
            NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val name = PhoneLock.personaName(this).ifBlank { "TA" }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("$name 锁了手机")
            .setContentText("锁定期内打开未勾选的 App 会被拦回 AmoreChat，到期自动解开")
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
