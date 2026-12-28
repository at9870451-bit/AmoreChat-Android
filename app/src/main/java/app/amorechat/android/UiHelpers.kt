package app.amorechat.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun ActionIcon(icon: ImageVector, label: String, enabled: Boolean = true,
                        tint: androidx.compose.ui.graphics.Color = androidx.compose.material3.LocalContentColor.current,
                        onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(23.dp), tint = tint)
    }
}

@Composable
internal fun PageHeader(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Icons.Outlined.ArrowBack, tr("返回"), onClick = onBack)
            Text(title, Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            trailing()
        }
    }
}

@Composable
internal fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    val style = amoreStyle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (style != null) Icon(Icons.Filled.Favorite, null, Modifier.size(13.dp),
                tint = if (style.dark) style.accentText else style.primary)
            Text(title, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ThemeSurface(ThemeManager.config.cards, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.surfaceContainer, 22f,
            dashed = style != null) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun SettingsRow(icon: ImageVector, title: String, value: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 58.dp)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MutedNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ConfirmAction(title: String, body: String, confirm: String, onDismiss: () -> Unit,
                           destructive: Boolean = false, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }, dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("取消")) }
        })
}

internal fun copyText(context: Context, text: String, label: String = "AmoreChat") {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, tr("已复制"), Toast.LENGTH_SHORT).show()
}

internal fun shareText(context: Context, text: String) {
    runCatching {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }, tr("分享消息")))
    }.onFailure { Toast.makeText(context, tr("没有可用的分享应用"), Toast.LENGTH_SHORT).show() }
}

internal fun openHttps(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) {
        Toast.makeText(context, tr("只打开有效的 HTTPS 链接"), Toast.LENGTH_SHORT).show()
        return
    }
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { Toast.makeText(context, tr("无法打开链接"), Toast.LENGTH_SHORT).show() }
}

private val avatarCache = object : android.util.LruCache<String, ImageBitmap>(2 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width.toLong() * value.height * 4 / 1024).toInt().coerceAtLeast(1)
}

@Composable
internal fun LocalAvatar(path: String, size: Dp = 34.dp, shape: androidx.compose.ui.graphics.Shape? = null) {
    val image by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (path.isBlank() || !File(path).isFile) return@runCatching null
                // Key includes mtime+length so a replaced avatar is not served stale.
                val file = File(path)
                val key = "$path:${file.lastModified()}:${file.length()}"
                avatarCache.get(key)?.let { return@runCatching it }
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, options)
                var sample = 1
                while (options.outWidth / sample > 256 || options.outHeight / sample > 256) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()?.also { avatarCache.put(key, it) }
            }.getOrNull()
        }
    }
    val avatar = ThemeManager.config.cards.child("avatar")
    Box(Modifier.size(size).clip(shape ?: avatar.radius?.let { RoundedCornerShape(it.dp) } ?: CircleShape)
        .background(avatar.color("bg", MaterialTheme.colorScheme.primaryContainer)),
        contentAlignment = Alignment.Center) {
        if (image != null) Image(image!!, tr("本机头像"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.AccountCircle, tr("默认头像"), Modifier.size(size * 0.75f),
            tint = avatar.color("fg", MaterialTheme.colorScheme.primary))
    }
}
