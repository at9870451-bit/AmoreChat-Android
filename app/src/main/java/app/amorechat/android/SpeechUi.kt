package app.amorechat.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

/** Only installed, offline Android voices. Never checks/downloads voice data or calls a service API. */
data class SystemSpeechVoice(val name: String, val locale: String)

class SpeechController private constructor(context: Context) : AutoCloseable {
    companion object { fun create(context: Context) = SpeechController(context.applicationContext) }
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var closed = false
    private var preferredVoice = ""
    private var token = 0L
    private var utterance = ""
    private var text = ""
    private var offset = 0
    var ready by mutableStateOf(false); private set
    var voices by mutableStateOf<List<SystemSpeechVoice>>(emptyList()); private set
    var speakingId by mutableStateOf<String?>(null); private set
    var error by mutableStateOf(""); private set
    var muted by mutableStateOf(true); private set

    init {
        engine = TextToSpeech(context.applicationContext) { status -> main.post {
            if (closed) { engine?.shutdown(); return@post }
            if (status != TextToSpeech.SUCCESS) { error = tr("系统文字转语音服务不可用。"); return@post }
            voices = runCatching { engine?.voices.orEmpty().filter {
                !it.isNetworkConnectionRequired && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }.sortedWith(compareBy({ it.locale.language != Locale.getDefault().language }, { it.name }))
                .map { SystemSpeechVoice(it.name, it.locale.toLanguageTag()) } }.getOrDefault(emptyList())
            ready = voices.isNotEmpty()
            if (!ready) error = tr("没有已安装的离线音色，请在系统文字转语音设置中安装。")
        } }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { main.post { if (!closed && id == utterance) next() } }
            @Deprecated("Android callback")
            override fun onError(id: String?) { main.post {
                if (!closed && id == utterance) { stop(); error = tr("系统朗读失败，请检查已安装的音色。") }
            } }
        })
    }

    fun configure(muted: Boolean, voiceName: String) {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (this.muted != muted || preferredVoice != voiceName) stop()
        this.muted = muted; preferredVoice = voiceName
    }

    fun speak(messageId: String, content: String) {
        check(Looper.myLooper() == Looper.getMainLooper())
        stop()
        if (closed || muted || content.isBlank()) return
        if (!ready) { error = tr("系统离线朗读尚不可用，请检查文字转语音设置。"); return }
        val tts = engine ?: return
        val name = voices.firstOrNull { it.name == preferredVoice }?.name
            ?: voices.firstOrNull { it.name == tts.defaultVoice?.name }?.name ?: voices.first().name
        val voice = tts.voices.orEmpty().firstOrNull { it.name == name && !it.isNetworkConnectionRequired }
        if (voice == null || tts.setVoice(voice) == TextToSpeech.ERROR) {
            error = tr("所选系统音色不可用。"); return
        }
        error = ""; text = content; offset = 0; speakingId = messageId; token++
        next()
    }

    private fun next() {
        if (closed || muted || offset >= text.length) { stop(); return }
        val end = textSliceEnd(text, offset, minOf(3500, TextToSpeech.getMaxSpeechInputLength()))
        val part = text.substring(offset, end)
        offset = end; utterance = "$token:$offset"
        if (engine?.speak(part, TextToSpeech.QUEUE_FLUSH, null, utterance) == TextToSpeech.ERROR) {
            stop(); error = tr("系统朗读失败。")
        }
    }

    fun dismissError() { error = "" }
    fun stop() {
        token++; utterance = ""; text = ""; offset = 0; speakingId = null
        engine?.stop()
    }
    override fun close() {
        if (closed) return
        stop(); closed = true; ready = false; engine?.shutdown(); engine = null
    }
}

val LocalSpeechController = staticCompositionLocalOf<SpeechController?> { null }

/** Settings can reuse this factory; disposal/backgrounding always stops playback. Call on main. */
@Composable
fun rememberSpeechController(preferences: Preferences, sessionId: String = "settings"): SpeechController {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val controller = remember(context.applicationContext) { SpeechController.create(context) }
    SideEffect { controller.configure(preferences.muted, preferences.voiceName) }
    LaunchedEffect(sessionId) { controller.stop() }
    DisposableEffect(controller, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) controller.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); controller.close() }
    }
    return controller
}

@Composable
fun VoiceSettingsUi(vm: AmoreViewModel, state: AppState, onClose: () -> Unit) {
    val local = LocalSpeechController.current
    val speech = local ?: rememberSpeechController(state.preferences)
    androidx.activity.compose.BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize()) {
        PageHeader(tr("语音与朗读"), onClose)
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                CapabilitySwitch(tr("静音"), tr("开启后停止朗读；关闭后可点消息的朗读按钮。"), state.preferences.muted) { value ->
                    vm.preferences { it.copy(muted = value) }
                }
                MutedNote(tr("仅使用系统已安装的离线音色，不下载音色，不向网络发送消息。"))
                androidx.compose.material3.TextButton(onClick = { vm.preferences { it.copy(voiceName = "") } }) {
                    androidx.compose.material3.Text(if (state.preferences.voiceName.isEmpty()) tr("✓ 系统默认离线音色") else tr("系统默认离线音色"))
                }
            }
            items(speech.voices.size, key = { speech.voices[it].name }) { index ->
                val voice = speech.voices[index]
                androidx.compose.material3.TextButton(onClick = { vm.preferences { it.copy(voiceName = voice.name) } }) {
                    androidx.compose.material3.Text((if (voice.name == state.preferences.voiceName) "✓ " else "") + voice.name + " · " + voice.locale)
                }
            }
            item {
                if (speech.voices.isEmpty()) MutedNote(tr("没有可用的已安装离线音色。可在 Android 系统设置 → 文字转语音中安装，返回后重新打开本页。"))
                androidx.compose.material3.TextButton(enabled = speech.ready && !state.preferences.muted,
                    onClick = { if (speech.speakingId == "voice-preview") speech.stop()
                        else speech.speak("voice-preview", tr("你好，欢迎使用 AmoreChat。")) }) {
                    androidx.compose.material3.Text(if (speech.speakingId == "voice-preview") tr("停止试听") else tr("试听所选音色"))
                }
                if (speech.error.isNotBlank()) MutedNote(speech.error)
            }
        }
    }
    DisposableEffect(speech) { onDispose { speech.stop() } }
}
