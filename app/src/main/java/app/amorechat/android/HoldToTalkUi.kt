package app.amorechat.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 按住说话发语音条：MediaRecorder 录 m4a 到本机媒体目录，同时系统
 * SpeechRecognizer 识别文字稿（存附件 text，点「转文字」查看，AI 按稿理解）。
 * 松开即发送语音条；识别失败不拦发送，稿为空时转文字走后端 STT 重试。
 * 录音太短（<1 秒）取消并提示。
 */
@Composable
internal fun HoldToTalkInput(vm: AmoreViewModel, state: AppState, onDraft: (String) -> Unit,
                             onListeningChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recording by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var transcript by remember { mutableStateOf("") }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var startedAt by remember { mutableLongStateOf(0L) }
    var seconds by remember { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        status = if (granted) "已允许麦克风，请再次按住说话发语音条。"
            else "未授予麦克风权限；仍可使用键盘输入。"
    }
    fun stopRecorder(): File? {
        val file = recordFile
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null; recordFile = null
        return file?.takeIf { it.isFile && it.length() > 0L }
    }
    fun cancel() {
        recording = false
        runCatching { recognizer?.cancel() }
        stopRecorder()?.delete()
    }
    DisposableEffect(context, owner) {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { transcript = it }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onError(error: Int) = Unit
                override fun onResults(results: Bundle?) {
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { transcript = it }
                }
            })
            recognizer = sr
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && recording) cancel()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            cancel()
            runCatching { recognizer?.destroy() }; recognizer = null
        }
    }
    LaunchedEffect(state.currentSessionId, state.generating) { if (recording) cancel() }
    LaunchedEffect(recording) {
        onListeningChange(recording)
        if (recording) {
            seconds = 0
            while (recording) {
                delay(500)
                seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                if (seconds >= 60) break
            }
        }
    }
    Column {
        Box(Modifier.fillMaxWidth().heightIn(min = 36.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp))
            .pointerInput(state.currentSessionId, state.generating) {
                detectTapGestures(onPress = {
                    if (state.generating) return@detectTapGestures
                    if (ContextCompat.checkSelfPermission(context,
                            Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                        return@detectTapGestures
                    }
                    val dir = File(context.noBackupFilesDir, "amore-local/media")
                        .apply { mkdirs() }
                    val file = File(dir, "voice-${newId()}.m4a")
                    transcript = ""; status = ""
                    val started = runCatching {
                        @Suppress("DEPRECATION")
                        val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context)
                            else MediaRecorder()
                        rec.setAudioSource(MediaRecorder.AudioSource.MIC)
                        rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                        rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        rec.setAudioEncodingBitRate(64_000)
                        rec.setAudioSamplingRate(44_100)
                        rec.setOutputFile(file.path)
                        rec.prepare(); rec.start()
                        recorder = rec; recordFile = file
                    }.isSuccess
                    if (!started) {
                        file.delete()
                        status = "录音无法启动，请检查麦克风后重试。"
                        return@detectTapGestures
                    }
                    startedAt = System.currentTimeMillis()
                    recording = true
                    // 同时系统识别文字稿（失败不拦语音条发送）。
                    runCatching {
                        recognizer?.startListening(
                            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                                    when (state.preferences.language) {
                                        "en" -> "en-US"; "zh-Hant" -> "zh-TW"
                                        "zh-Hans" -> "zh-CN"
                                        else -> java.util.Locale.getDefault().toLanguageTag()
                                    })
                            })
                    }
                    val released = tryAwaitRelease()
                    val durationSec = ((System.currentTimeMillis() - startedAt) / 1000)
                        .toInt().coerceAtLeast(0)
                    recording = false
                    runCatching { recognizer?.stopListening() }
                    val saved = stopRecorder()
                    if (!released || durationSec < 1 || saved == null) {
                        saved?.delete()
                        if (released) status = "说话太短，已取消。"
                        return@detectTapGestures
                    }
                    // 等识别结果落定（最多约 1.2 秒），拿到稿再发。
                    scope.launch {
                        var waited = 0
                        while (transcript.isBlank() && waited < 1200) {
                            delay(150); waited += 150
                        }
                        if (!vm.sendVoiceMessage(saved, durationSec, transcript)) {
                            // 发送被拦（无模型等）：文字稿进草稿不丢，录音文件保留待重试提示。
                            if (transcript.isNotBlank()) onDraft(transcript)
                            status = "语音条未发送，文字稿已放入输入框。"
                        } else status = ""
                    }
                })
            }, contentAlignment = Alignment.Center) {
            Text(tr(if (recording) "松开发送语音条 ${seconds.coerceAtLeast(1)}\""
                    else "按住说话发语音条"))
        }
        if (status.isNotEmpty()) MutedNote(tr(status), Modifier.padding(top = 4.dp))
    }
}
