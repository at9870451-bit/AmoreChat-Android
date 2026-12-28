package app.amorechat.android

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** 后端音色接口未上线/拉取失败时的降级默认列表（中文提示见调用处）。 */
internal val DEFAULT_REMOTE_VOICES = listOf(
    RemoteVoice(id = "default", name = "默认音色", provider = "默认", language = "zh"),
    RemoteVoice(id = "female", name = "温柔女声", provider = "默认", gender = "female", language = "zh"),
    RemoteVoice(id = "male", name = "沉稳男声", provider = "默认", gender = "male", language = "zh"),
)

/** 简单媒体播放器：试听 URL / 本机音频附件共用，点同一项停止。 */
internal class MediaPreviewPlayer {
    private var player: MediaPlayer? = null
    var playingKey by mutableStateOf("")
        private set

    fun toggle(key: String, source: String, onError: (String) -> Unit) {
        if (playingKey == key) { stop(); return }
        stop()
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(source)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); onError(tr("音频播放失败，请稍后重试。")); true }
                prepareAsync()
            }
            playingKey = key
        }.onFailure { stop(); onError(tr("音频播放失败，请稍后重试。")) }
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playingKey = ""
    }
}

@Composable
internal fun rememberMediaPreviewPlayer(): MediaPreviewPlayer {
    val player = remember { MediaPreviewPlayer() }
    DisposableEffect(player) { onDispose { player.stop() } }
    return player
}

/**
 * 远程音色选择：拉 GET /api/v1/public/voices；失败/未上线降级默认列表并中文提示。
 * selected 为空表示跟随全局/系统（由调用处文案说明）。试听优先 previewUrl，
 * 没有试听地址时用 TTS 合成一句样本（失败中文提示，不崩）。
 */
@Composable
internal fun RemoteVoicePicker(vm: AmoreViewModel, selected: String, emptyLabel: String,
                               onSelect: (String) -> Unit) {
    var voices by remember { mutableStateOf<List<RemoteVoice>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var degraded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val player = rememberMediaPreviewPlayer()
    LaunchedEffect(Unit) {
        loading = true
        runCatching { vm.remoteVoices() }
            .onSuccess { list ->
                if (list.isEmpty()) { voices = DEFAULT_REMOTE_VOICES; degraded = true }
                else voices = list
            }
            .onFailure { voices = DEFAULT_REMOTE_VOICES; degraded = true }
        loading = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (loading) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            MutedNote(tr("正在拉取远程音色…"))
        }
        if (degraded && !loading)
            MutedNote(tr("远程音色接口暂未上线或拉取失败，已降级为默认音色列表；选好后合成失败会改用系统朗读。"))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .clickable { onSelect("") }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected.isEmpty(), onClick = { onSelect("") })
            Text(emptyLabel, Modifier.weight(1f))
        }
        voices.forEach { voice ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .clickable { onSelect(voice.id) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == voice.id, onClick = { onSelect(voice.id) })
                Column(Modifier.weight(1f)) {
                    Text(voice.name)
                    val meta = listOf(voice.provider, voice.gender, voice.language)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = {
                    error = ""
                    if (voice.previewUrl.isNotBlank())
                        player.toggle(voice.id, voice.previewUrl) { error = it }
                    else scope.launch {
                        if (!vm.speakRemoteText("preview:${voice.id}",
                                tr("你好，这是音色试听。"), voice.id))
                            error = tr("远程音色试听失败，接口可能暂未上线。")
                    }
                }) {
                    Icon(if (player.playingKey == voice.id) Icons.Outlined.StopCircle
                        else Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(if (player.playingKey == voice.id) "停止" else "试听"))
                }
            }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
}

/** 公告横幅（info 级）：可关闭，关闭即记已读不重复。 */
@Composable
internal fun AnnouncementBanner(announcement: Announcement, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Campaign, null, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(announcement.title, style = MaterialTheme.typography.titleSmall)
                if (announcement.body.isNotBlank())
                    Text(announcement.body, style = MaterialTheme.typography.bodySmall)
                if (announcement.url.isNotBlank())
                    TextButton(onClick = { openHttps(context, announcement.url) },
                        contentPadding = PaddingValues(0.dp)) { Text(tr("查看详情")) }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, tr("关闭公告"), Modifier.size(18.dp))
            }
        }
    }
}

/** 公告弹窗（important/warning/error 级）：关闭即记已读不重复。 */
@Composable
internal fun AnnouncementDialog(announcement: Announcement, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(announcement.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (announcement.body.isNotBlank()) Text(announcement.body)
                if (announcement.url.isNotBlank())
                    TextButton(onClick = { openHttps(context, announcement.url) }) {
                        Text(tr("查看详情"))
                    }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(tr("知道了"))
            }
        })
}

/** 提取正文里的图片地址（Markdown 图片 + 裸 https 图片链接 + data URI）。 */
internal fun extractImageUrls(content: String): List<String> {
    if (content.isBlank()) return emptyList()
    val out = LinkedHashSet<String>()
    Regex("""!\[[^\]]*]\((https://[^)\s]+|data:image/[^)\s]+)\)""")
        .findAll(content).forEach { out.add(it.groupValues[1]) }
    Regex("""https://[^\s)\]}"']+\.(?:png|jpe?g|webp|gif)(?:\?[^\s)\]}"']*)?""", RegexOption.IGNORE_CASE)
        .findAll(content).forEach { out.add(it.value) }
    return out.take(8)
}

/** 图片回复显示：https 远程图（限大小、无 Cookie）或 data URI，失败中文占位不崩。 */
@Composable
internal fun RemoteImage(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, url) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = when {
                    url.startsWith("data:image/") -> {
                        val raw = url.substringAfter("base64,", "")
                        if (raw.isBlank() || raw.length > 22_000_000) null
                        else Base64.decode(raw, Base64.DEFAULT)
                    }
                    url.startsWith("https://") -> {
                        val client = isolatedClient()
                        try {
                            useCall(client.newCall(Request.Builder().url(url)
                                .header("Accept", "image/*").build())) { response ->
                                if (!response.isSuccessful) null
                                else response.body?.byteStream()?.use { input ->
                                    val out = java.io.ByteArrayOutputStream()
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val n = input.read(buffer)
                                        if (n < 0) break
                                        if (out.size() + n > 16 * 1024 * 1024) return@use null
                                        out.write(buffer, 0, n)
                                    }
                                    out.toByteArray().takeIf { it.isNotEmpty() }
                                }
                            }
                        } finally {
                            client.dispatcher.executorService.shutdown()
                            client.connectionPool.evictAll()
                        }
                    }
                    else -> null
                } ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..16384 || bounds.outHeight !in 1..16384) return@runCatching null
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
        if (loaded == null) failed = true
        value = loaded
    }
    when {
        image != null -> Image(image!!, tr("图片回复"),
            modifier.fillMaxWidth().heightIn(max = 360.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { if (url.startsWith("https://")) openHttps(context, url) },
            contentScale = ContentScale.Fit)
        failed -> MutedNote(tr("图片加载失败，可点按正文里的链接查看。"), modifier)
        else -> Row(modifier, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            MutedNote(tr("图片加载中…"))
        }
    }
}

/** 本机音频附件播放行（TTS/音色模型回复）。 */
@Composable
internal fun AudioAttachmentRow(name: String, file: File?, modifier: Modifier = Modifier) {
    val player = rememberMediaPreviewPlayer()
    var error by remember { mutableStateOf("") }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.GraphicEq, null, Modifier.size(20.dp))
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(enabled = file != null, onClick = {
                error = ""
                file?.let { player.toggle(it.path, it.path) { message -> error = message } }
            }) {
                Icon(if (player.playingKey.isNotBlank()) Icons.Outlined.StopCircle
                    else Icons.Outlined.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(tr(if (player.playingKey.isNotBlank()) "停止" else "播放语音"))
            }
        }
        if (file == null) MutedNote(tr("本机音频文件缺失，无法播放。"))
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
}
