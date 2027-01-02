package app.amorechat.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

/**
 * fix47 语音通话全屏页：会话顶栏电话图标打开。
 *
 * 复用现有管线，不另写模型/TTS 请求：
 * - 说话：系统 SpeechRecognizer 识别（同按住说话的识别路），也可打字；
 *   文字经 vm.sendCallText 进当前会话同一条聊天管线（当前模型、人设/
 *   记忆注入、线路切换都在里面），通话内容同步留在会话记录里。
 * - 回复：generate 强制语音形态，proactiveAfterReply 按人设音色远程
 *   TTS 合成并播放；人设关语音输出时只回文字，这里只显示字幕不出声。
 *   远程 TTS 没合成出音频时（无音色/接口失败）降级系统离线朗读。
 * - 静音 = 麦克风静音（不识别）；免提 = AudioManager 扬声器开关，
 *   挂断/离开时恢复进入前的音频模式与扬声器状态。
 */
@Composable
internal fun VoiceCallScreen(vm: AmoreViewModel, state: AppState, onHangUp: () -> Unit) {
    val context = LocalContext.current
    val speech = LocalSpeechController.current
    val persona = remember(state.preferences.contextJson) {
        ContextLibrary.decode(state.preferences.contextJson).selectedPersona
    }
    val voiceAllowed = personaVoiceOutputAllowed(persona)
    val calleeName = persona?.name?.takeIf { it.isNotBlank() }
        ?: state.current?.title?.takeIf { it.isNotBlank() && it != "新对话" }
        ?: "AmoreChat"

    val startedAt = remember { System.currentTimeMillis() }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
        }
    }

    var micMuted by remember { mutableStateOf(false) }
    var speakerOn by remember { mutableStateOf(true) }
    var listening by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var statusNote by remember { mutableStateOf("") }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }

    // 免提路由：进入时记下原模式/扬声器，挂断恢复，不污染通话外播放。
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    DisposableEffect(audio) {
        val prevMode = audio.mode
        @Suppress("DEPRECATION") val prevSpeaker = audio.isSpeakerphoneOn
        onDispose {
            @Suppress("DEPRECATION") audio.isSpeakerphoneOn = prevSpeaker
            audio.mode = prevMode
        }
    }
    LaunchedEffect(speakerOn) {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION") audio.isSpeakerphoneOn = speakerOn
    }

    fun hangUp() {
        runCatching { recognizer?.cancel() }
        vm.stopRemoteSpeech()
        speech?.stop()
        onHangUp()
    }
    BackHandler { hangUp() }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        statusNote = if (granted) "已允许麦克风，点麦克风说话。"
            else "未授予麦克风权限；仍可打字通话。"
    }

    DisposableEffect(context) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { heard = it }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(error: Int) {
                    listening = false
                    if (heard.isBlank()) statusNote = "没听清，再点麦克风说一次，或打字。"
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotBlank()) {
                        heard = text
                        statusNote = ""
                        vm.sendCallText(text)
                    } else statusNote = "没听清，再点麦克风说一次，或打字。"
                }
            })
            recognizer = sr
        }
        onDispose {
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }

    fun toggleListening() {
        if (micMuted) { statusNote = "麦克风已静音，先点静音按钮取消。"; return }
        if (state.generating) { statusNote = "对方正在回复，等它说完再说。"; return }
        if (listening) {
            runCatching { recognizer?.stopListening() }
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val sr = recognizer
        if (sr == null) { statusNote = "这台设备没有系统语音识别；可打字通话。"; return }
        // 说话前停掉对方朗读，避免识别把 TTS 录进去。
        vm.stopRemoteSpeech(); speech?.stop()
        heard = ""; statusNote = ""
        listening = true
        runCatching {
            sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, when (state.preferences.language) {
                    "en" -> "en-US"; "zh-Hant" -> "zh-TW"; "zh-Hans" -> "zh-CN"
                    else -> java.util.Locale.getDefault().toLanguageTag()
                })
            })
        }.onFailure {
            listening = false
            statusNote = "语音识别启动失败；可打字通话。"
        }
    }

    val messages = state.current?.messages.orEmpty()
    val lastUser = messages.lastOrNull { it.role == "user" }
    val lastAssistant = messages.lastOrNull { it.role == "assistant" }

    // 远程 TTS 没出音频时的系统朗读兜底：只读通话期间新完成、且人设
    // 允许语音、全局未静音的回复；有音频附件说明远程已合成并播放，不重复。
    var spokenId by remember { mutableStateOf("") }
    LaunchedEffect(lastAssistant?.id, lastAssistant?.status) {
        val m = lastAssistant ?: return@LaunchedEffect
        if (m.status == "done" && m.createdAt >= startedAt && m.id != spokenId &&
            voiceAllowed && !state.preferences.muted && m.content.isNotBlank() &&
            m.attachments.none { it.mime.startsWith("audio/") }) {
            spokenId = m.id
            speech?.speak("call:${m.id}", m.content)
        }
    }

    val status = when {
        listening -> "正在听…说完自动发送"
        state.generating -> "对方正在回复…"
        state.remoteSpeakingId.isNotBlank() || speech?.speakingId != null -> "对方说话中"
        !voiceAllowed -> "已接通 · 人设已关语音，只显示文字"
        statusNote.isNotBlank() -> statusNote
        else -> "已接通 · 点麦克风说话"
    }

    Surface(Modifier.fillMaxSize().testTag("voice.call"), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            amoreStyle()?.let { AmoreThemedBackground(it, Modifier.fillMaxSize()) }
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().imePadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(28.dp))
                // 头像：鲸鱼融合 logo 圆底（人设无头像字段，与空状态同图）。
                Box(
                    Modifier.size(128.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) { WhaleMark(84.dp) }
                Spacer(Modifier.height(18.dp))
                Text(calleeName, fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(
                    "%02d:%02d".format(seconds / 60, seconds % 60),
                    fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("voice.call.timer"),
                )
                Text(status, fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(18.dp))
                // 字幕区：最近一轮你说/对方回（人设关语音时靠这里看文字）。
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val mine = heard.ifBlank { lastUser?.content.orEmpty() }
                    if (mine.isNotBlank()) Text("你：$mine", fontSize = 15.sp)
                    val theirs = lastAssistant?.content.orEmpty()
                    if (theirs.isNotBlank()) Text("$calleeName：$theirs", fontSize = 15.sp)
                    if (mine.isBlank() && theirs.isBlank())
                        Text("点下方麦克风开始说话，或打字发送。",
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it },
                        modifier = Modifier.weight(1f).testTag("voice.call.input"),
                        placeholder = { Text("打字也可以") },
                        singleLine = true, shape = RoundedCornerShape(24.dp),
                    )
                    FilledIconButton(
                        onClick = {
                            if (vm.sendCallText(draft)) draft = ""
                        },
                        enabled = draft.isNotBlank() && !state.generating,
                        modifier = Modifier.size(48.dp).testTag("voice.call.send"),
                    ) { Icon(Icons.Outlined.Send, tr("发送")) }
                }
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CallControl(
                        icon = if (micMuted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                        label = if (micMuted) "已静音" else "静音",
                        active = micMuted, tag = "voice.call.mute",
                    ) {
                        micMuted = !micMuted
                        if (micMuted && listening) {
                            runCatching { recognizer?.cancel() }; listening = false
                        }
                    }
                    CallControl(
                        icon = Icons.Outlined.Call,
                        label = if (listening) "说完点我" else "说话",
                        active = listening, tag = "voice.call.talk",
                    ) { toggleListening() }
                    // 挂断：红色大圆，居中偏右，与接听类界面一致。
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FilledIconButton(
                            onClick = { hangUp() },
                            modifier = Modifier.size(68.dp).testTag("voice.call.hangup"),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = Color(0xFFE53935), contentColor = Color.White),
                        ) { Icon(Icons.Filled.CallEnd, tr("挂断"), Modifier.size(30.dp)) }
                        Text("挂断", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    CallControl(
                        icon = if (speakerOn) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff,
                        label = if (speakerOn) "免提开" else "免提",
                        active = speakerOn, tag = "voice.call.speaker",
                    ) { speakerOn = !speakerOn }
                }
            }
        }
    }
}

@Composable
private fun CallControl(icon: ImageVector, label: String, active: Boolean,
                        tag: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(56.dp).testTag(tag),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (active) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (active) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface),
        ) { Icon(icon, tr(label), Modifier.size(25.dp)) }
        Text(label, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
