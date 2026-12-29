package app.amorechat.android

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun VoiceSettingsUi(vm: AmoreViewModel, state: AppState) {
    val context = LocalContext.current.applicationContext
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var voices by remember { mutableStateOf<List<Voice>>(emptyList()) }
    var selected by remember(state.preferences.voiceName) { mutableStateOf(state.preferences.voiceName) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    DisposableEffect(context) {
        var alive = true
        lateinit var tts: TextToSpeech
        tts = TextToSpeech(context) { status ->
            Handler(Looper.getMainLooper()).post {
                if (alive) {
                    if (status == TextToSpeech.SUCCESS) {
                        voices = runCatching { tts.voices.orEmpty().filter {
                            !it.isNetworkConnectionRequired && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                        }.sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name })) }.getOrDefault(emptyList())
                        ready = true
                    } else error = tr("语音引擎初始化失败。")
                }
            }
        }
        engine = tts
        onDispose { alive = false; tts.stop(); tts.shutdown(); engine = null }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard(tr("系统语音")) {
            CapabilitySwitch(tr("AI语音回复"), tr("默认开启：你发文字，AI每条回复也自动合成语音条（人设音色优先）。人设里关掉「语音输出」的人设只回文字，不受此开关影响；关掉此开关后，人设开启语音的按其频率回语音。"), state.preferences.aiVoiceReply) { value ->
                vm.preferences { it.copy(aiVoiceReply = value) }
            }
            CapabilitySwitch(tr("静音"), tr("默认不自动朗读；试听仅在点击后播放。静音时语音条只挂上不自动播放。"), state.preferences.muted) { value ->
                engine?.stop(); vm.preferences { it.copy(muted = value) }
            }
        }
        SectionCard(tr("远程音色")) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                MutedNote(tr("人设可选自己的音色；这里选的是全局默认，人设未选时用它。合成失败会自动改用系统朗读。"))
                RemoteVoicePicker(vm, state.preferences.remoteVoiceId,
                    tr("不使用远程音色（系统朗读）")) { voiceId ->
                    vm.preferences { it.copy(remoteVoiceId = voiceId) }
                }
            }
        }
        MutedNote(tr("系统音色只列出本机可用、无需网络的 TTS 语音；远程音色合成时才联网。"))
        if (!ready && error.isBlank()) CircularProgressIndicator()
        if (ready && voices.isEmpty()) MutedNote(tr("未找到可用的离线系统语音，请在 Android 系统设置安装语音数据。"))
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = "" }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected.isEmpty(), onClick = { selected = "" })
            Column(Modifier.weight(1f)) { Text(tr("跟随系统默认语音")); Text(tr("使用 Android 当前文字转语音设置"), style = MaterialTheme.typography.bodySmall) }
        }
        voices.forEach { voice ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = voice.name }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == voice.name, onClick = { selected = voice.name })
                Column(Modifier.weight(1f)) {
                    Text(voice.locale.getDisplayName(voice.locale))
                    Text(voice.name, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedButton(onClick = {
            val voice = voices.firstOrNull { it.name == selected }
                ?: engine?.defaultVoice?.takeIf { !it.isNetworkConnectionRequired } ?: voices.firstOrNull()
            if (voice != null) {
                engine?.stop(); engine?.voice = voice
                val sample = when (voice.locale.language) { "zh" -> "你好，这是语音试听。"; else -> "Hello, this is a voice preview." }
                if (engine?.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "amore.voice.preview") == TextToSpeech.ERROR) error = tr("语音引擎初始化失败。")
            }
        }, enabled = ready && voices.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("试听") }
        Button(onClick = {
            engine?.stop()
            vm.preferences { it.copy(voiceName = selected) }
        }, enabled = ready && (selected.isEmpty() || voices.any { it.name == selected }), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("确认保存") }
        if (error.isNotBlank()) Text(tr(error), color = MaterialTheme.colorScheme.error)
    }
}
