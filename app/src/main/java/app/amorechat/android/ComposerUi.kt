package app.amorechat.android

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun Composer(vm: AmoreViewModel, state: AppState, onModels: () -> Unit) {
    var attachments by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var searchConsent by remember { mutableStateOf(false) }
    val draft = state.current?.draft.orEmpty()
    val latestDraft by rememberUpdatedState(draft)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addAttachment(uri)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.addAttachment(uri)
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (text.isNotBlank()) vm.updateDraft(latestDraft + if (latestDraft.isBlank()) text else " $text")
        }
    }
    val model = state.selectedModel
    val ready = !state.loading && !state.generating
    val canSend = ready && model != null && (draft.isNotBlank() || state.pendingAttachments.isNotEmpty())
    LaunchedEffect(state.currentSessionId, model?.id, state.account?.id) { searchConsent = false; error = "" }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
        .clip(RoundedCornerShape(29.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
        .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(29.dp))
        .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)) {
        if (error.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                ActionIcon(Icons.Outlined.Close, "关闭附件提示") { error = "" }
            }
        }
        if (state.pendingAttachments.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.pendingAttachments.forEach { item ->
                    InputChip(selected = false, onClick = { vm.removeAttachment(item.id) },
                        enabled = ready, modifier = Modifier.heightIn(min = 48.dp),
                        label = { Text(item.name.take(28)) }, leadingIcon = {
                            Icon(if (item.mime.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description,
                                null, Modifier.size(18.dp))
                        }, trailingIcon = { Icon(Icons.Outlined.Close, "移除 ${item.name}", Modifier.size(16.dp)) })
                }
            }
        }
        BasicTextField(value = draft, onValueChange = vm::updateDraft,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp)
                .semantics { contentDescription = "消息草稿" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), maxLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Box { if (draft.isEmpty()) Text("发消息…", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() }
            })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = state.preferences.thinking && model?.thinking == true,
                    onClick = { vm.preferences { it.copy(thinking = !it.thinking) } },
                    enabled = ready && model?.thinking == true, modifier = Modifier.heightIn(min = 48.dp),
                    label = { Text("深度思考") }, leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp)) })
                FilterChip(selected = state.preferences.search && model?.search == true,
                    onClick = {
                        if (state.preferences.search) vm.preferences { it.copy(search = false) } else searchConsent = true
                    }, enabled = ready && model?.search == true, modifier = Modifier.heightIn(min = 48.dp),
                    label = { Text("智能搜索") }, leadingIcon = { Icon(Icons.Outlined.Language, null, Modifier.size(16.dp)) })
            }
            Box {
                ActionIcon(Icons.Outlined.AddCircleOutline, "添加照片、文件或语音文字", enabled = ready) { attachments = true }
                DropdownMenu(attachments, { attachments = false }) {
                    DropdownMenuItem(text = { Text("照片选择器") }, onClick = {
                        attachments = false
                        runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            .onFailure { error = "无法打开照片选择器，请改用文件选择。" }
                    }, leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) })
                    DropdownMenuItem(text = { Text("图片 / 文本文件") }, onClick = {
                        attachments = false
                        runCatching { filePicker.launch(arrayOf("image/*", "text/*", "application/json")) }
                            .onFailure { error = "设备没有可用的文件选择器。" }
                    }, leadingIcon = { Icon(Icons.Outlined.AttachFile, null) })
                    DropdownMenuItem(text = { Text("系统语音转文字") }, onClick = {
                        attachments = false
                        runCatching { speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "识别结果只追加草稿，不自动发送")
                        }) }.onFailure { error = "未安装系统语音识别服务；可使用键盘语音输入。" }
                    }, leadingIcon = { Icon(Icons.Outlined.Mic, null) })
                }
            }
            FilledIconButton(onClick = { if (state.generating) vm.stop() else vm.send() },
                enabled = state.generating || canSend, modifier = Modifier.size(48.dp), shape = CircleShape) {
                Icon(if (state.generating) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                    contentDescription = if (state.generating) "停止生成" else "发送消息", modifier = Modifier.size(23.dp))
            }
        }
        if (model == null && !state.loading) TextButton(onClick = onModels, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("选择服务端模型，或添加自己的 API 模型")
        }
    }
    if (searchConsent) ConfirmAction("开启智能搜索？", "搜索会随消息发送给当前模型接口，可能额外计费。服务商需实际支持搜索；可随时关闭。", "开启",
        onDismiss = { searchConsent = false }) { searchConsent = false; vm.preferences { it.copy(search = true) } }
}
