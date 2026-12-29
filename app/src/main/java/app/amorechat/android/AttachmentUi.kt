package app.amorechat.android

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Never exports file://, foreign content://, absolute arbitrary paths, or remote attachment URLs. */
internal fun localAttachmentFile(context: Context, path: String): File? = runCatching {
    if (path.isBlank()) return@runCatching null
    val file = File(path).canonicalFile
    val roots = listOf(File(context.noBackupFilesDir, "amore-local/media"), File(context.cacheDir, "camera"))
    file.takeIf { it.isFile && roots.any { root -> it.path.startsWith(root.canonicalPath + File.separator) } }
}.getOrNull()

internal fun localAttachmentUri(context: Context, file: File): Uri {
    val safe = localAttachmentFile(context, file.path) ?: error("Not app-owned media")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", safe)
}

internal fun newCameraFile(context: Context): File {
    val root = File(context.cacheDir, "camera").apply { check(mkdirs() || isDirectory) }
    // Only our obsolete capture/share files; never touch imported media or a fresh capture.
    root.listFiles()?.filter { it.isFile && (it.name.startsWith("capture-") || it.name.startsWith("message-")) &&
        System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L }?.forEach { it.delete() }
    return File.createTempFile("capture-", ".jpg", root)
}

private fun attachmentAction(context: Context, item: Attachment, share: Boolean) {
    try {
        val file = localAttachmentFile(context, item.localPath) ?: error("Missing local file")
        val uri = localAttachmentUri(context, file)
        val mime = item.mime.takeIf { it.contains('/') && !it.contains('\n') } ?: "application/octet-stream"
        val intent = Intent(if (share) Intent.ACTION_SEND else Intent.ACTION_VIEW).apply {
            if (share) { type = mime; putExtra(Intent.EXTRA_STREAM, uri) } else setDataAndType(uri, mime)
            clipData = ClipData.newRawUri(item.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, if (share) tr("分享本机附件") else tr("打开本机附件")))
    } catch (_: Exception) { Toast.makeText(context, tr("附件已缺失、未配置文件访问，或没有可用应用。"), Toast.LENGTH_LONG).show() }
}

@Composable
internal fun AttachmentUi(item: Attachment, modifier: Modifier = Modifier,
                          user: Boolean = false,
                          onTranscribe: (suspend () -> String)? = null) {
    val context = LocalContext.current
    var preview by remember(item.id) { mutableStateOf(false) }
    val file by produceState<File?>(null, item.localPath, item.missing) {
        value = withContext(Dispatchers.IO) { if (item.missing) null else localAttachmentFile(context, item.localPath) }
    }
    // 图片/音频附件直接在气泡里显示/播放（图片回复、TTS 与音色模型回复）。
    if (item.mime.startsWith("image/") && !item.missing) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val bitmap by produceState<ImageBitmap?>(null, file?.path) {
                value = withContext(Dispatchers.IO) {
                    val target = file ?: return@withContext null
                    runCatching {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(target.path, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
                        BitmapFactory.decodeFile(target.path,
                            BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                    }.getOrNull()
                }
            }
            if (bitmap != null) Image(bitmap!!, tr("图片回复"),
                Modifier.fillMaxWidth().heightIn(max = 360.dp)
                    .clip(RoundedCornerShape(14.dp)).clickable { preview = true },
                contentScale = ContentScale.Fit)
            else MutedNote(tr("图片加载中…"))
        }
    } else if (item.mime.startsWith("audio/")) {
        VoiceStrip(item, file, modifier, user, onTranscribe)
    } else Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.clickable { preview = true }) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (item.mime.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description, null, Modifier.size(20.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(item.name, style = MaterialTheme.typography.bodyMedium)
                MutedNote(if (item.missing) tr("本机文件缺失") else if (item.localOnly) tr("仅保留本机 · 点击预览") else tr("本机附件 · 点击预览"))
            }
        }
    }
    if (preview) {
        var selection by remember { mutableStateOf(false) }
        val image by produceState<ImageBitmap?>(null, file?.path) {
            value = withContext(Dispatchers.IO) {
                if (!item.mime.startsWith("image/") || file == null) null else runCatching {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file!!.path, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                    BitmapFactory.decodeFile(file!!.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }.getOrNull()
            }
        }
        AlertDialog(onDismissRequest = { preview = false }, title = { Text(item.name) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (image != null) Image(image!!, tr("本机附件预览"), Modifier.fillMaxWidth().heightIn(max = 360.dp), contentScale = ContentScale.Fit)
                if (file == null) MutedNote(tr("本机原文件缺失或不在允许的媒体目录中，不能预览或分享。"))
                if (item.mime == ZipAttachmentText.MIME && file != null && !item.localOnly) {
                    TextButton(onClick = {
                        val text = runCatching { ZipAttachmentText.ownedText(File(context.noBackupFilesDir, "amore-local/media"), item) }.getOrNull()
                        if (text != null) attachmentAction(context, item.copy(localPath=text.path, name=item.name+".txt", mime="text/plain"), false)
                    }) { Text(tr("查看解压后的完整正文")) }
                }
                if (item.text.isNotEmpty()) TextButton(onClick = { selection = true }) { Text(tr("查看并选择完整提取文本")) }
                if (file != null) TextButton(onClick = { attachmentAction(context, item, false) }) { Text(tr("用本机应用打开")) }
                if (item.localOnly) MutedNote(tr("原附件仅保存在本机；只向模型发送已提取的文本（若有）。"))
            }
        }, confirmButton = { TextButton(onClick = { preview = false }) { Text(tr("完成")) } }, dismissButton = {
            TextButton(enabled = file != null, onClick = { attachmentAction(context, item, true) }) { Text(tr("分享原文件")) }
        })
        if (selection) FullTextSelection(item.text) { selection = false }
    }
}
