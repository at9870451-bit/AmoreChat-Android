package app.amorechat.android

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal const val TEXT_SLICE_CHARS = 8192

/** UTF-16 offsets remain stable. No trim/normalization; a surrogate pair is never split. */
internal fun textSliceEnd(text: String, start: Int, limit: Int = TEXT_SLICE_CHARS): Int {
    var end = minOf(text.length, start + limit.coerceAtLeast(2))
    if (end < text.length && end > start && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    return end
}

internal fun textSlices(text: String): List<IntRange> = buildList {
    var start = 0
    while (start < text.length) {
        val end = textSliceEnd(text, start)
        add(start until end); start = end
    }
}

/** Binder-safe sharing: large messages become a complete UTF-8 file, never a truncated EXTRA_TEXT. */
internal suspend fun shareFullText(context: Context, text: String) {
    if (text.length <= 32_768) { shareText(context, text); return }
    try {
        val uri = withContext(Dispatchers.IO) {
            val directory = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File.createTempFile("message-", ".txt", directory)
            file.writeText(text, Charsets.UTF_8)
            localAttachmentUri(context, file)
        }
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri("AmoreChat", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, tr("分享完整消息")))
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (_: Exception) { Toast.makeText(context, tr("无法分享完整消息，请检查存储空间或分享应用。"), Toast.LENGTH_LONG).show() }
}

@Composable
internal fun FullTextSelection(content: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val slices = remember(content) { textSlices(content).ifEmpty { listOf(IntRange.EMPTY) } }
    var page by rememberSaveable { mutableIntStateOf(0) }
    page = page.coerceIn(0, slices.lastIndex)
    var from by rememberSaveable { mutableStateOf("0") }
    var to by rememberSaveable { mutableStateOf(content.length.toString()) }
    val begin = from.toIntOrNull()
    val end = to.toIntOrNull()
    val valid = begin != null && end != null && begin in 0..content.length && end in begin..content.length
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("选择完整文本")) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MutedNote(tr("原文未截断。长消息分段选择；跨段可按字符位置复制，或分享完整 UTF-8 文本。"))
            Row {
                TextButton(onClick = { page-- }, enabled = page > 0) { Text(tr("上一段")) }
                Text("${page + 1}/${slices.size}", Modifier.weight(1f).padding(top = 12.dp))
                TextButton(onClick = { page++ }, enabled = page < slices.lastIndex) { Text(tr("下一段")) }
            }
            key(page) {
                SelectionContainer {
                    val range = slices[page]
                    Text(if (range.isEmpty()) "" else content.substring(range),
                        Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(from, { from = it.filter(Char::isDigit).take(10) }, label = { Text(tr("起点（含）")) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                OutlinedTextField(to, { to = it.filter(Char::isDigit).take(10) }, label = { Text(tr("终点（不含）")) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            }
            Row {
                TextButton(enabled = valid, onClick = { copyText(context, content.substring(begin!!, end!!)) }) { Text(tr("复制范围")) }
                TextButton(onClick = { copyText(context, content) }) { Text(tr("复制全部")) }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(tr("完成")) } }, dismissButton = {
        TextButton(onClick = { scope.launch { shareFullText(context, content) } }) { Text(tr("分享全部")) }
    })
}
