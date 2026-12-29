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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 语音条气泡（仿微信）：喇叭 + 波纹 + 秒数，宽度按时长/字数增长且有上限。
 * 气泡跟随主题：底色/字色取对应侧气泡样式（自定义气泡色），无则取当前
 * 主题 primaryContainer/text，形状与角挂件与文本气泡一致。
 * 默认不显示转文字：长按弹出菜单，点「转文字」才显示；波纹未播放静态，
 * 播放时按进度点亮，播完回归静态。无文字稿走 onTranscribe（后端 STT）。
 */
@Composable
internal fun VoiceStrip(
    item: Attachment,
    file: File?,
    modifier: Modifier = Modifier,
    user: Boolean = false,
    onTranscribe: (suspend () -> String)? = null,
) {
    var player by remember(item.id) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf("") }
    var showText by remember(item.id) { mutableStateOf(false) }
    var transcript by remember(item.id, item.text) { mutableStateOf(item.text) }
    var transcribing by remember(item.id) { mutableStateOf(false) }
    var menu by remember(item.id) { mutableStateOf(false) }
    var progress by remember(item.id) { mutableStateOf(0f) }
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
                    playing = false; progress = 0f
                    runCatching { it.release() }
                    if (player === it) player = null
                }
                setOnErrorListener { mp, _, _ ->
                    playing = false; progress = 0f
                    runCatching { mp.release() }
                    if (player === mp) player = null
                    error = tr("音频播放失败，请稍后重试。"); true
                }
                prepareAsync()
            }
        }.onFailure { error = tr("音频播放失败，请稍后重试。") }
    }
    LaunchedEffect(playing, player) {
        while (playing) {
            val cur = player
            if (cur != null) runCatching {
                val dur = cur.duration
                val pos = cur.currentPosition
                if (dur > 0) progress = (pos.toFloat() / dur).coerceIn(0f, 1f)
                // 播完兜底：个别机型 completion 不回调时，到尾/已停就复位波纹。
                if (dur > 0 && (pos >= dur - 60 || !cur.isPlaying)) {
                    playing = false; progress = 0f
                    runCatching { cur.release() }
                    if (player === cur) player = null
                }
            }
            delay(80)
        }
        if (!playing && player == null) progress = 0f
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
        // 语音气泡加入主题：与同侧文本气泡同底色/字色，波纹点亮用主题强调色。
        val style = amoreStyle()
        val bubbleStyle = if (user) renderTheme().userBubble else renderTheme().assistantBubble
        val bubbleBg = bubbleStyle.color("bg", style?.primaryContainer
            ?: MaterialTheme.colorScheme.primaryContainer)
        val bubbleFg = bubbleStyle.color("fg", style?.text
            ?: MaterialTheme.colorScheme.onSurface)
        val waveLit = style?.accentText ?: MaterialTheme.colorScheme.primary
        val waveIdle = bubbleFg.copy(alpha = 0.45f)
        // 宽度按时长与字数增长，上限 260dp；波纹条数跟随气泡宽度。
        val bubbleDp = (120 + seconds.coerceAtMost(60) * 2 +
            transcript.length.coerceAtMost(160) / 2).coerceIn(120, 260)
        val barCount = ((bubbleDp - 96) / 7).coerceIn(6, 24)
        Box {
        Row(
            Modifier.width(bubbleDp.dp)
                .clip(style?.amoreShape(18.dp) ?: RoundedCornerShape(topStart = 18.dp,
                    topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 5.dp))
                .background(bubbleBg)
                .then(style?.let { Modifier.amoreThemedDashed(it, 18.dp) }
                    ?: Modifier)
                .combinedClickable(onClick = { togglePlay() }, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.VolumeUp,
                contentDescription = tr(if (playing) "暂停语音" else "播放语音"),
                modifier = Modifier.size(22.dp),
                tint = bubbleFg)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val seed = item.id.hashCode()
                repeat(barCount) { i ->
                    val h = 6 + ((seed ushr (i % 24)) + i * 7) % 13
                    val lit = playing && (i + 1).toFloat() / barCount <= progress
                    Box(Modifier.width(3.dp).height(h.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (lit) waveLit else waveIdle))
                }
            }
            Text("$seconds\"",
                fontSize = 17.sp, fontWeight = FontWeight.Medium,
                color = bubbleFg)
        }
        // 气泡角小挂件，与文本气泡一致（用户右上、AI 左上）。
        style?.let { AmoreThemeOrnament(it, Modifier.align(
            if (user) Alignment.TopEnd else Alignment.TopStart)
            .offset(x = if (user) 5.dp else (-5).dp, y = (-5).dp)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(tr(when {
                    transcribing -> "转文字中…"
                    showText -> "收起文字"
                    else -> "转文字"
                })) },
                enabled = !transcribing,
                onClick = { menu = false; toggleText() })
        }
        }
        if (showText) {
            Surface(shape = style?.amoreShape(14.dp) ?: RoundedCornerShape(14.dp),
                color = style?.let { it.card.copy(alpha = it.cardAlpha) }
                    ?: MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.widthIn(max = 320.dp)) {
                Text(
                    when {
                        transcript.isNotBlank() -> transcript
                        transcribing -> tr("正在识别…")
                        else -> tr("暂无文字稿，长按语音条点「转文字」重试。")
                    },
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
        }
        if (file == null) MutedNote(tr("本机音频文件缺失，无法播放。"))
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
}

