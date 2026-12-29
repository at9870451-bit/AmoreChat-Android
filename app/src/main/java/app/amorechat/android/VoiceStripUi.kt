@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.amorechat.android

import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 语音条气泡（仿微信）：喇叭图标 + 秒数，宽度随秒数增长。
 * 点按播放/暂停（暂停可续播），长按或点「转文字」显示文字稿；
 * 无文字稿时点转文字走 onTranscribe（后端 STT），失败中文提示。
 */
@Composable
internal fun VoiceStrip(
    item: Attachment,
    file: File?,
    modifier: Modifier = Modifier,
    onTranscribe: (suspend () -> String)? = null,
) {
    var player by remember(item.id) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf("") }
    var showText by remember(item.id) { mutableStateOf(false) }
    var transcript by remember(item.id, item.text) { mutableStateOf(item.text) }
    var transcribing by remember(item.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val probedSec by produceState(item.durationSec, file?.path) {
        if (item.durationSec > 0 || file == null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    val ms = retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    ((ms + 500) / 1000).toInt()
                } finally { runCatching { retriever.release() } }
            }.getOrDefault(0)
        }
    }
    val seconds = (if (item.durationSec > 0) item.durationSec else probedSec).coerceAtLeast(1)
    DisposableEffect(item.id) {
        onDispose { runCatching { player?.release() }; player = null }
    }
    fun togglePlay() {
        error = ""
        val target = file ?: run { error = tr("本机音频文件缺失，无法播放。"); return }
        val current = player
        if (current != null && playing) {
            runCatching { current.pause() }; playing = false; return
        }
        if (current != null) {
            runCatching { current.start(); playing = true }
                .onFailure { error = tr("音频播放失败，请稍后重试。") }
            return
        }
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(target.path)
                setOnPreparedListener { it.start(); playing = true }
                setOnCompletionListener {
                    playing = false
                    runCatching { it.release() }
                    if (player === it) player = null
                }
                setOnErrorListener { _, _, _ ->
                    playing = false; error = tr("音频播放失败，请稍后重试。"); true
                }
                prepareAsync()
            }
        }.onFailure { error = tr("音频播放失败，请稍后重试。") }
    }
    fun toggleText() {
        showText = !showText
        if (showText && transcript.isBlank() && onTranscribe != null && !transcribing) {
            transcribing = true; error = ""
            scope.launch {
                runCatching { onTranscribe() }
                    .onSuccess { transcript = it }
                    .onFailure { error = tr("转文字失败，语音识别暂时不可用，请稍后再试。") }
                transcribing = false
            }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val dark = MaterialTheme.colorScheme.surface.luminanceDark()
        Row(
            Modifier.width((130 + seconds.coerceAtMost(30) * 4).dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                    bottomEnd = 18.dp, bottomStart = 5.dp))
                .background(if (dark) Color(0xFF2C2C2C) else Color(0xFFEDEDED))
                .combinedClickable(onClick = { togglePlay() }, onLongClick = { toggleText() })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.VolumeUp,
                contentDescription = tr(if (playing) "暂停语音" else "播放语音"),
                modifier = Modifier.size(22.dp),
                tint = if (dark) Color.White else Color(0xFF333333))
            Text("$seconds\"",
                fontSize = 17.sp, fontWeight = FontWeight.Medium,
                color = if (dark) Color.White else Color(0xFF333333))
        }
        TextButton(onClick = { toggleText() }, enabled = !transcribing,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
            Text(tr(when {
                transcribing -> "转文字中…"
                showText -> "收起文字"
                else -> "转文字"
            }), fontSize = 13.sp)
        }
        if (showText) {
            Surface(shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(max = 320.dp)) {
                Text(
                    when {
                        transcript.isNotBlank() -> transcript
                        transcribing -> tr("正在识别…")
                        else -> tr("暂无文字稿，点「转文字」重试。")
                    },
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (file == null) MutedNote(tr("本机音频文件缺失，无法播放。"))
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
}

private fun Color.luminanceDark(): Boolean =
    (0.299f * red + 0.587f * green + 0.114f * blue) < 0.5f
