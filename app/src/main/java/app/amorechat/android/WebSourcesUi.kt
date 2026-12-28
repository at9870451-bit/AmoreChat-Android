package app.amorechat.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URI

internal data class SafeWebSource(val title: String?, val url: String, val host: String)

/** Mirrors iOS WebSource.sanitized: http(s) only, dedup by URL, no remote favicons. */
internal fun sanitizedWebSources(sources: List<WebSource>): List<SafeWebSource> {
    val seen = HashSet<String>()
    val result = ArrayList<SafeWebSource>()
    for (source in sources) {
        val raw = source.url.trim()
        if (raw.isEmpty()) continue
        val parsed = try { URI(raw) } catch (_: Exception) { continue }
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") continue
        val host = parsed.host?.trim().orEmpty()
        if (host.isEmpty() || parsed.userInfo != null) continue
        val title = source.title.trim().ifEmpty { null }
        val key = title.orEmpty() + "\u001F" + raw
        if (seen.add(key)) result += SafeWebSource(title, raw, host)
    }
    return result
}

@Composable
internal fun WebSourcesChip(sources: List<WebSource>) {
    val safe = remember(sources) { sanitizedWebSources(sources) }
    if (safe.isEmpty()) return
    val context = LocalContext.current
    var showSheet by remember { mutableStateOf(false) }
    val previewSites = remember(safe) {
        val seen = HashSet<String>()
        safe.map { it.host }.filter { seen.add(it) }.take(4)
    }
    val canvas = MaterialTheme.colorScheme.surfaceVariant
    val surface = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(canvas)
                .border(0.7.dp, line, RoundedCornerShape(50))
                .clickable { showSheet = true }
                .padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
                previewSites.forEachIndexed { index, site ->
                    val letter = site.replace("www.", "", ignoreCase = true).take(1).uppercase()
                    val tint = listOf(
                        Color(0x66_3B82F6), Color(0x66_A855F7),
                        Color(0x66_14B8A6), Color(0x66_F97316)
                    )[index % 4]
                    Text(
                        letter,
                        modifier = Modifier
                            .size(23.dp)
                            .clip(CircleShape)
                            .background(tint)
                            .border(1.5.dp, surface, CircleShape)
                            .padding(2.dp),
                        color = text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 19.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            Text("${safe.size} 个网页", fontSize = 14.sp, color = muted)
        }
    }
    if (showSheet) {
        AlertDialog(
            onDismissRequest = { showSheet = false },
            title = { Text("网页来源（${safe.size}）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    safe.forEach { source ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSheet = false
                                    val uri = runCatching { Uri.parse(source.url) }.getOrNull()
                                    if (uri != null && (uri.scheme == "https" || uri.scheme == "http") && !uri.host.isNullOrBlank()) {
                                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                    }
                                }
                                .padding(vertical = 4.dp)
                        ) {
                            Text(
                                source.title ?: source.host,
                                color = text,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(
                                source.host,
                                color = muted,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        "来源由当前模型接口返回，点按后才会打开对应网页。",
                        color = muted,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSheet = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("完成", color = accent)
                }
            }
        )
    }
}
