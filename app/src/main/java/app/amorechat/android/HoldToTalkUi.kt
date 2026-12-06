package app.amorechat.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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

/** Android system recognition only. A result is a draft edit, never a send action or saved recording. */
@Composable
internal fun HoldToTalkInput(vm:AmoreViewModel,state:AppState,onListeningChange:(Boolean)->Unit = {}) {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var listening by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var accepting by remember { mutableStateOf(false) }
    var targetSession by remember { mutableStateOf("") }
    var originalDraft by remember { mutableStateOf("") }
    var originalAccount by remember { mutableStateOf<Long?>(null) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        status=if(granted)"已允许麦克风，请再次按住说话。" else "未授予麦克风权限；仍可使用键盘输入。"
    }
    fun cancel() { accepting=false;listening=false;recognizer?.cancel() }
    DisposableEffect(context,owner) {
        if(SpeechRecognizer.isRecognitionAvailable(context)) {
            val sr=SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object:RecognitionListener {
                override fun onReadyForSpeech(params:Bundle?) { status="正在听，请说话…" }
                override fun onBeginningOfSpeech()=Unit
                override fun onRmsChanged(rmsdB:Float)=Unit
                override fun onBufferReceived(buffer:ByteArray?)=Unit
                override fun onEndOfSpeech() { listening=false }
                override fun onPartialResults(partialResults:Bundle?)=Unit
                override fun onEvent(eventType:Int,params:Bundle?)=Unit
                override fun onError(error:Int) {
                    listening=false;accepting=false
                    status=when(error){SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT->"未识别到文字，请重试。";SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS->"请允许麦克风权限。";else->"系统听写未完成，可改用键盘输入。"}
                }
                override fun onResults(results:Bundle?) {
                    val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    val current=vm.state.value
                    if(accepting && current.currentSessionId==targetSession && current.account?.id==originalAccount && !current.generating && text.isNotBlank()) {
                        val draft=current.current?.draft.orEmpty()
                        vm.updateDraft(draft+if(draft.isBlank())text else " $text")
                        status="识别文字已加入草稿，请检查后手动发送。"
                    }
                    accepting=false;listening=false
                }
            })
            recognizer=sr
        }else status="未安装系统语音识别服务；请使用键盘语音输入。"
        val observer=LifecycleEventObserver { _,event->if(event==Lifecycle.Event.ON_STOP)cancel() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer);accepting=false;recognizer?.cancel();recognizer?.destroy();recognizer=null }
    }
    LaunchedEffect(state.currentSessionId,state.account?.id,state.generating) { cancel() }
    LaunchedEffect(listening) { onListeningChange(listening) }
    Column {
        Box(Modifier.fillMaxWidth().heightIn(min=52.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh,RoundedCornerShape(18.dp))
            .pointerInput(state.currentSessionId,state.generating,recognizer) {
                detectTapGestures(onPress={
                    if(state.generating)return@detectTapGestures
                    if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
                        permission.launch(Manifest.permission.RECORD_AUDIO);return@detectTapGestures
                    }
                    val sr=recognizer ?: return@detectTapGestures
                    targetSession=vm.state.value.currentSessionId;originalAccount=vm.state.value.account?.id
                    originalDraft=vm.state.value.current?.draft.orEmpty();accepting=true;listening=true;status=""
                    try {
                        sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,false)
                            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE,when(state.preferences.language){"en"->"en-US";"zh-Hant"->"zh-TW";"zh-Hans"->"zh-CN";else->java.util.Locale.getDefault().toLanguageTag()})
                        })
                        if(tryAwaitRelease()){listening=false;sr.stopListening()}else cancel()
                    }catch(_:Exception){cancel();status="系统听写无法启动，可改用键盘。"}
                })
            },contentAlignment=Alignment.Center) {
            Text(tr(if(listening)"松开结束" else "按住说话"))
        }
        if(status.isNotEmpty())MutedNote(tr(status),Modifier.padding(top=4.dp))
    }
}
