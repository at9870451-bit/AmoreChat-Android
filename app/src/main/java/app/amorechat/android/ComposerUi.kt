package app.amorechat.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
internal fun Composer(vm: AmoreViewModel, state: AppState, onModels: () -> Unit) {
    var attachments by remember { mutableStateOf(false) }
    var voiceMode by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var searchConsent by remember { mutableStateOf(false) }
    var feeConsent by remember { mutableStateOf(false) }
    var approvedTarget by rememberSaveable { mutableStateOf("") }
    var cameraPath by rememberSaveable { mutableStateOf("") }
    var cameraBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val dark = when (state.preferences.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val composerBg = ThemeManager.inputBg ?: if (dark) Color(0xFF28282A) else Color(0xFFF2F2F5)
    val composerLine = ThemeManager.inputBorder ?: if (dark) Color(0xFF4D4D4D) else Color(0xFFCCCCCC)
    val composerRadius = ThemeManager.inputRadius.dp
    val composerBorder = ThemeManager.inputBorderWidth.dp
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.importFolder(uri)
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val captured = localAttachmentFile(context, cameraPath)
        cameraPath = ""
        if (!success || captured == null || captured.length() == 0L) {
            captured?.delete(); cameraBusy = false
            if (success) error = tr("相机没有返回有效照片。")
        } else {
            val before = vm.state.value
            val ids = before.pendingAttachments.map { it.id }.toSet()
            // addAttachment is asynchronous. Deleting immediately here races its repository copy.
            val uri = runCatching { localAttachmentUri(context, captured) }.getOrNull()
            if (uri == null) { captured.delete(); cameraBusy = false; error = tr("相机文件无法访问，请检查 FileProvider 配置。") }
            else {
                vm.addAttachment(uri)
                lifecycle.lifecycleScope.launch {
                    val completed = withTimeoutOrNull(120_000L) {
                        vm.state.first { next -> next.pendingAttachments.any { it.id !in ids && it.name == captured.name } ||
                            next.notice != before.notice }
                    }
                    // On timeout retain for the next stale-cache sweep rather than breaking an active copy.
                    if (completed != null) withContext(Dispatchers.IO) { captured.delete() }
                    cameraBusy = false
                }
            }
        }
    }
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
    val ready = !state.loading && !state.generating && !cameraBusy
    val canSend = ready && model != null && (draft.isNotBlank() || state.pendingAttachments.isNotEmpty())
    val costTarget = "${model?.id}:${state.account?.id}:${state.preferences.search}:${state.preferences.thinking}"
    var previewAttachment by remember { mutableStateOf<Attachment?>(null) }
    LaunchedEffect(state.currentSessionId, model?.id, state.account?.id) { searchConsent = false; error = "" }
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
        .clip(RoundedCornerShape(composerRadius)).background(composerBg)
        .border(composerBorder, composerLine, RoundedCornerShape(composerRadius))
        .padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 8.dp)) {
        if (error.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                ActionIcon(Icons.Outlined.Close, tr("关闭附件提示")) { error = "" }
            }
        }
        if (state.pendingAttachments.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.pendingAttachments.forEach { item ->
                    InputChip(selected = false, onClick = { previewAttachment = item },
                        enabled = !state.loading, modifier = Modifier.heightIn(min = 48.dp),
                        label = { Text(item.name.take(28)) }, leadingIcon = {
                            Icon(if (item.mime.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description,
                                null, Modifier.size(18.dp))
                        }, trailingIcon = {
                            IconButton(onClick = { vm.removeAttachment(item.id) }, enabled = ready, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Outlined.Close, "移除 ${item.name}", Modifier.size(16.dp))
                            }
                        })
                }
            }
        }
        if(voiceMode)HoldToTalkInput(vm,state) else BasicTextField(value = draft, onValueChange = vm::updateDraft,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .semantics { contentDescription = tr("消息草稿") },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.5.sp, color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), maxLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Box { if (draft.isEmpty()) Text(tr("发消息或按住说话"), fontSize = 16.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant); inner() }
            })
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                BluePill(tr("深度思考"), Icons.Outlined.AutoAwesome, state.preferences.thinking && model?.thinking == true,
                    enabled = !state.loading && model?.thinking == true) { vm.preferences { it.copy(thinking = !it.thinking) } }
                BluePill(tr("智能搜索"), Icons.Outlined.Language, state.preferences.search && model?.search == true,
                    enabled = !state.loading && model?.search == true) {
                        if (state.preferences.search) vm.preferences { it.copy(search = false) } else searchConsent = true
                    }
            }
            OutlineRoundButton(if (attachments) Icons.Outlined.Close else Icons.Outlined.Add,
                tr(if (attachments) "收起附件选项" else "添加附件"), enabled = ready) {
                focus.clearFocus(); keyboard?.hide(); attachments = !attachments
            }
            OutlineRoundButton(if(voiceMode)Icons.Outlined.Keyboard else Icons.Outlined.Mic,
                tr(if(voiceMode)"键盘输入" else "按住说话"), enabled=!state.loading&&!state.generating) { voiceMode=!voiceMode }
            if (state.generating || canSend) RoundSendAction(generating = state.generating, onClick = {
                if (state.generating) vm.stop() else { focus.clearFocus(); keyboard?.hide(); vm.send() }
            })
        }
        if (attachments) {
            Spacer(Modifier.height(15.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AttachmentTile("拍照", Icons.Outlined.PhotoCamera, Modifier.weight(1f)) {
                    attachments = false; cameraBusy = true
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) { newCameraFile(context) }
                            cameraPath = file.path
                            camera.launch(localAttachmentUri(context, file))
                        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                        catch (_: Exception) {
                            if (cameraPath.isNotBlank()) File(cameraPath).delete()
                            cameraPath = ""; cameraBusy = false
                            error = tr("无法启动系统相机，请检查相机应用与 FileProvider 配置。")
                        }
                    }
                }
                AttachmentTile("相册", Icons.Outlined.PhotoLibrary, Modifier.weight(1f)) {
                    attachments = false
                    runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        .onFailure { error = tr("无法打开照片选择器，请改用文件选择。") }
                }
                AttachmentTile("文件", Icons.Outlined.AttachFile, Modifier.weight(1f)) {
                    attachments = false
                    runCatching { filePicker.launch(arrayOf("*/*")) }
                        .onFailure { error = tr("设备没有可用的文件选择器。") }
                }
            }
            TextButton(onClick = {
                attachments = false
                runCatching { folderPicker.launch(null) }.onFailure { error = tr("设备没有可用的文件夹选择器。") }
            }, modifier = Modifier.align(Alignment.End).heightIn(min = 38.dp)) {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                Text(tr("本机导入文件夹"), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (searchConsent) ConfirmAction(tr("开启智能搜索？"), tr("搜索会随消息发送给当前模型接口，可能额外计费。服务商需实际支持搜索；可随时关闭。"), tr("开启"),
        onDismiss = { searchConsent = false }) { searchConsent = false; vm.preferences { it.copy(search = true) } }
}

/** iOS mode chip: blue outline pill, tinted when on, disabled dimmed; 44dp touch area. */
@Composable
private fun BluePill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean,
                     enabled: Boolean, onClick: () -> Unit) {
    val blue = MaterialTheme.colorScheme.primary
    val darkBg = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Box(Modifier.heightIn(min = 44.dp).clickable(enabled = enabled, onClick = onClick).then(if (!enabled) Modifier.alpha(0.42f) else Modifier), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(50), color = if (on) (if (darkBg) Color(0xFF303F5E) else Color(0xFFD1E3FF)) else Color.Transparent,
            border = androidx.compose.foundation.BorderStroke(0.8.dp, if (on) (if (darkBg) Color(0xFF33528A) else Color(0xFF8CABED)) else (if (darkBg) Color(0xFF4D4D4D) else Color(0xFFCCCCCC)))) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.width(19.dp).height(20.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(16.dp),
                        tint = (if (on) blue else MaterialTheme.colorScheme.onSurface).copy(alpha = if (enabled) 1f else 0.42f))
                }
                Text(label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.5.sp),
                    color = (if (on) blue else MaterialTheme.colorScheme.onSurface).copy(alpha = if (enabled) 1f else 0.42f))
            }
        }
    }
}

@Composable
private fun AttachmentTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier,
                           onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(modifier.height(86.dp).clip(RoundedCornerShape(19.dp))
        .background(if (dark) Color(0xFF333333) else Color(0xFFEBEBEB)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(7.dp))
        Text(label, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    }
}

/** Black 1.4dp outline circle with glyph, matching the composer's plus/voice buttons. */
@Composable
private fun OutlineRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                               enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(30.dp).clip(CircleShape)
            .border(1.4.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.35f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.35f))
        }
    }
}

@Composable
private fun RoundSendAction(generating: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF3B63D6)), contentAlignment = Alignment.Center) {
            Icon(if (generating) Icons.Filled.Stop else Icons.Outlined.ArrowUpward,
                if (generating) "停止生成" else "发送消息", Modifier.size(if (generating) 14.dp else 17.dp),
                tint = Color.White)
        }
    }
}
