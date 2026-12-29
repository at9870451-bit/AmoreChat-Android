package app.amorechat.android

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.widget.ImageView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 其他应用后台在线状态。Android 不允许普通应用直接读取其他应用进程，
 * 这里基于「使用情况访问」权限的最近活跃时间推测，不冒充进程实测。 */
internal enum class BackgroundAppStatus { Foreground, BackgroundOnline, Recent }

internal fun backgroundAppStatus(lastUsedAt: Long, now: Long, isForeground: Boolean): BackgroundAppStatus = when {
    isForeground -> BackgroundAppStatus.Foreground
    lastUsedAt > 0 && now - lastUsedAt <= 30 * 60_000L -> BackgroundAppStatus.BackgroundOnline
    else -> BackgroundAppStatus.Recent
}

internal data class BackgroundAppInfo(
    val label: String,
    val packageName: String,
    val lastUsedAt: Long,
    val foregroundMs: Long,
    val status: BackgroundAppStatus,
)

internal object BackgroundApps {
    fun detect(context: Context, now: Long = System.currentTimeMillis()): List<BackgroundAppInfo> {
        if (!PhoneLock.hasUsageAccess(context)) return emptyList()
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val pm = context.packageManager
        val launcher = runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        }.getOrDefault(emptyMap())
        // 最近切到前台的应用（2 分钟内有 resumed 事件才算当前前台）。
        var foregroundPkg: String? = null
        var foregroundAt = 0L
        runCatching {
            val events = manager.queryEvents(now - 2 * 60_000L, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if ((event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                        event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) &&
                    event.timeStamp >= foregroundAt) {
                    foregroundAt = event.timeStamp
                    foregroundPkg = event.packageName
                }
            }
        }
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 24 * 60 * 60_000L, now)
        }.getOrDefault(emptyList())
        return stats
            .filter { it.packageName != context.packageName && it.packageName in launcher && it.lastTimeUsed > 0 }
            .groupBy { it.packageName }
            .map { (pkg, rows) ->
                val lastUsed = rows.maxOf { it.lastTimeUsed }
                BackgroundAppInfo(
                    label = launcher[pkg] ?: pkg,
                    packageName = pkg,
                    lastUsedAt = lastUsed,
                    foregroundMs = rows.sumOf { it.totalTimeInForeground },
                    status = backgroundAppStatus(lastUsed, now, pkg == foregroundPkg),
                )
            }
            .sortedWith(compareBy<BackgroundAppInfo> { it.status.ordinal }
                .thenByDescending { it.lastUsedAt })
    }
}

private fun lastUsedText(lastUsedAt: Long, now: Long): String {
    val diffMin = ((now - lastUsedAt) / 60_000L).coerceAtLeast(0)
    return when {
        diffMin < 1 -> "刚刚活跃"
        diffMin < 60 -> "$diffMin 分钟前活跃"
        diffMin < 24 * 60 -> "${diffMin / 60} 小时前活跃"
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(lastUsedAt))
    }
}

@Composable
internal fun BackgroundAppsUi() {
    val context = LocalContext.current
    var permitted by remember { mutableStateOf(PhoneLock.hasUsageAccess(context)) }
    var apps by remember { mutableStateOf<List<BackgroundAppInfo>>(emptyList()) }
    var refreshedAt by remember { mutableLongStateOf(0L) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        permitted = PhoneLock.hasUsageAccess(context)
        if (permitted) {
            apps = withContext(Dispatchers.IO) { BackgroundApps.detect(context) }
            refreshedAt = System.currentTimeMillis()
        }
    }
    // 页面打开期间每 10 秒自动刷新一次在线状态。
    LaunchedEffect(Unit) {
        while (true) { delay(10_000); tick++ }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!permitted) {
            MutedNote("需要「使用情况访问」权限才能检测其他应用是否在后台活跃。点下面按钮去系统设置里给 AmoreChat 打开，回来自动刷新。")
            Button(onClick = { PhoneLock.openUsageSettings(context) },
                modifier = Modifier.heightIn(min = 48.dp)) { Text("去打开使用情况访问") }
            return@Column
        }
        val online = apps.count { it.status != BackgroundAppStatus.Recent }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("后台在线 $online 个", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { tick++ }) { Text("刷新") }
        }
        MutedNote("Android 不允许普通应用直接读取其他应用进程；这里按最近活跃时间推测：30 分钟内活跃过算后台在线，每 10 秒自动刷新。" +
            if (refreshedAt > 0) " 上次检测 " +
                SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(refreshedAt)) else "")
        if (apps.isEmpty()) {
            MutedNote("最近 24 小时没有检测到其他应用活跃。")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(apps, key = { it.packageName }) { app ->
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                AndroidView(factory = { ctx ->
                                    ImageView(ctx).apply {
                                        runCatching {
                                            setImageDrawable(ctx.packageManager
                                                .getApplicationIcon(app.packageName))
                                        }
                                    }
                                }, modifier = Modifier.size(40.dp))
                                if (app.status != BackgroundAppStatus.Recent) {
                                    Surface(shape = CircleShape, color = Color(0xFF2ECC71),
                                        modifier = Modifier.size(11.dp).align(Alignment.BottomEnd)) {}
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.label, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(lastUsedText(app.lastUsedAt, System.currentTimeMillis()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(when (app.status) {
                                BackgroundAppStatus.Foreground -> "前台"
                                BackgroundAppStatus.BackgroundOnline -> "后台在线"
                                BackgroundAppStatus.Recent -> "最近使用"
                            }, style = MaterialTheme.typography.bodySmall,
                                color = if (app.status == BackgroundAppStatus.Recent)
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}
