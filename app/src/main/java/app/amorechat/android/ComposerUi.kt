package app.amorechat.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    // Pink theme is forced light (see AmoreTheme); do not paint a dark composer under it.
    val dark = if (AmorePink.isActive) false else when (state.preferences.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    // Always keep the input container visible; a theme may override it, but its
    // absence must not make the composer disappear in light or dark mode.
    val composerBg = if (dark) Color(0xFF1A1A1A) else Color(0xFFFFFFFF)
    val composerLine = if (dark) Color(0xFF303030) else Color(0xFFE4E4E4)
    var focused by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var lines by remember { mutableIntStateOf(1) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
    val cfg = renderTheme()
    val o=cfg.operit
    val classic=o.inputLayout==OperitInputLayout.CLASSIC
    val agent=o.inputLayout==OperitInputLayout.AGENT
    // cfg.input() merges JSON documents field by field; recomputing it on every
    // keystroke/stream tick is wasted work. Only the state flags below change it.
    val expanded = attachments || lines > 1
    val typing = draft.isNotBlank()
    val style = remember(cfg, recording, voiceMode, state.generating, expanded, typing, focused, keyboardOpen) {
        cfg.input(*listOfNotNull(
            "recording".takeIf { recording && voiceMode }, "sending".takeIf { state.generating },
            "expanded".takeIf { expanded }, "typing".takeIf { typing },
            "focus".takeIf { focused }, "keyboard".takeIf { keyboardOpen },
        ).toTypedArray())
    }
    val controls = remember(style) { style.child("buttons") }
    val labels = remember(style) { style.child("labels") }
    val pink = AmorePink.isActive(cfg)
    val padX = (style.number("paddingX", 0f..64f) ?: 16f).coerceAtMost(32f).dp
    val padY = style.number("paddingY", 0f..64f)?.coerceAtMost(24f)?.dp
    val outer=o.inputOuterInset.dp
    Box(Modifier.fillMaxWidth()) {
    ThemeSurface(style, Modifier.testTag("composer.surface").fillMaxWidth().padding(start = outer, end = outer,
        bottom = (style.number("bottomInset", 0f..64f) ?: 12f).dp),
        composerBg,28f,composerLine,0.65f, dashed = pink) {
      Column(Modifier.fillMaxWidth().heightIn(min = (style.number("height", 32f..220f) ?: 0f).dp)
          .padding(start = padX, end = padX, top = padY ?: 12.dp, bottom = padY ?: 8.dp)) {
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
        if (state.pendingAttachments.any { it.mime == ZipAttachmentText.MIME }) {
            MutedNote("将发送 ZIP 中文件名和 UTF-8 正文。可在首行写 @zip 1/4 只发送第 1 段。")
        }
        @Composable fun AttachButton() {
            ThemeControlButton(controls.child("attach"),if(attachments)Icons.Outlined.Close else Icons.Outlined.Add,
                tr(if(attachments)"收起附件选项" else "添加附件"),ready,paint=Color.Transparent,
                tint=MaterialTheme.colorScheme.onSurface,glyphSize=26f,onClick={
                    focus.clearFocus();keyboard?.hide();attachments=!attachments
                })
        }
        @Composable fun VoiceButton() {
            ThemeControlButton(controls.child("voice"),if(voiceMode)Icons.Outlined.Keyboard else Icons.Outlined.Mic,
                tr(if(voiceMode)"键盘输入" else "按住说话"),!state.loading&&!state.generating,
                onClick={voiceMode=!voiceMode},paint=Color.Transparent,tint=MaterialTheme.colorScheme.onSurface,glyphSize=25f)
        }
        @Composable fun SendButton() {
            if(state.generating||canSend)ThemeControlButton(controls.child("send"),
                if(state.generating)Icons.Filled.Stop else Icons.Outlined.ArrowUpward,
                tr(if(state.generating)"停止生成" else "发送消息"),true,onClick={
                    if(state.generating)vm.stop() else {focus.clearFocus();keyboard?.hide();vm.send()}
                },paint=style.color("sendBg",Color(0xFF3B63D6)),tint=style.color("sendFg",Color.White),stroke=0f,glyphSize=if(state.generating)14f else 17f)
        }
        @Composable fun DraftField(modifier:Modifier=Modifier) {
            if(voiceMode)HoldToTalkInput(vm,state){recording=it}
            else ThemeInputField(draft,vm::updateDraft,style,modifier.testTag("composer.draft").semantics { contentDescription=tr("消息草稿") },
                focusChanged={focused=it},linesChanged={lines=it},drawInnerBackground=false)
        }
        if(agent)Row(Modifier.testTag("composer.agent.model").fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick=onModels,modifier=Modifier.weight(1f)) {
                Text(model?.name?:"选择模型",maxLines=1)
                Icon(Icons.Outlined.ExpandMore,null,Modifier.size(18.dp))
            }
            IconButton(onClick=onModels) { Icon(Icons.Outlined.Tune,"模型设置") }
        }
        if(classic)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            AttachButton();Box(Modifier.weight(1f)){DraftField()};VoiceButton();SendButton()
        } else DraftField()
        Row(Modifier.testTag("composer.actions").fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                ThemeModeChip(tr("深度思考"), Icons.Outlined.AutoAwesome, state.preferences.thinking && model?.thinking == true,
                    enabled = !state.loading && model?.thinking == true, theme = labels.child("thinking"), button = controls.child("thinking")) { vm.preferences { it.copy(thinking = !it.thinking) } }
                ThemeModeChip(tr("智能搜索"), Icons.Outlined.Language, state.preferences.search && model?.search == true,
                    enabled = !state.loading && model?.search == true, theme = labels.child("search"), button = controls.child("search")) {
                        if (state.preferences.search) vm.preferences { it.copy(search = false) } else searchConsent = true
                    }
            }
            if(!classic) { AttachButton();VoiceButton();SendButton() }
            else IconButton(onClick=onModels) { Icon(Icons.Outlined.Tune,"模型设置") }
        }
        if (attachments) {
            Spacer(Modifier.height(15.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AttachmentTile("拍照", Icons.Outlined.PhotoCamera, Modifier.weight(1f), controls.child("image")) {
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
                AttachmentTile("相册", Icons.Outlined.PhotoLibrary, Modifier.weight(1f), controls.child("image")) {
                    attachments = false
                    runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        .onFailure { error = tr("无法打开照片选择器，请改用文件选择。") }
                }
                AttachmentTile("文件", Icons.Outlined.AttachFile, Modifier.weight(1f), controls.child("file")) {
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
    }
    if (pink) {
        // 输入卡贴纸（对照 iOS）：蝴蝶结在卡片上沿之外，不挡 placeholder；
        // 草莓右上、猫脸左下，均不拦截触摸。
        AmoreSticker(R.drawable.amore_bow_input, 56.dp,
            Modifier.align(Alignment.TopStart).offset(x = outer + 2.dp, y = (-38).dp))
        AmoreSticker(R.drawable.amore_strawberry_input, 36.dp,
            Modifier.align(Alignment.TopEnd).offset(x = -(outer + 2.dp), y = (-24).dp))
        AmoreSticker(R.drawable.amore_cat_input, 38.dp,
            Modifier.align(Alignment.BottomStart).offset(x = outer - 6.dp, y = (-14).dp))
    }
    }
    if (searchConsent) ConfirmAction(tr("开启智能搜索？"), tr("搜索会随消息发送给当前模型接口，可能额外计费。服务商需实际支持搜索；可随时关闭。"), tr("开启"),
        onDismiss = { searchConsent = false }) { searchConsent = false; vm.preferences { it.copy(search = true) } }
}

@Composable
private fun AttachmentTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier,
                           style: ThemeStyle, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val fallback = if (dark) Color(0xFF333333) else Color(0xFFEBEBEB)
    val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val look = if (pressed) style.child("pressed").over(style) else style
    val shape = RoundedCornerShape((style.radius ?: 19f).dp)
    val stroke = style.number("borderWidth", 0f..8f) ?: 0f
    Column(modifier.heightIn(min = maxOf(64f, style.number("minSize", 36f..64f) ?: 64f).dp)
        .alpha(look.alpha ?: 1f).clip(shape).background(look.color("bg", fallback))
        .then(if (stroke > 0f) Modifier.border(stroke.dp, style.color("borderColor", MaterialTheme.colorScheme.outline), shape) else Modifier)
        .clickable(interactionSource = touch, indication = null, onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(style.glyph(icon), null, Modifier.size((style.number("iconSize", 10f..32f) ?: style.number("size", 10f..32f) ?: 22f).dp),
            tint = look.color("icon", MaterialTheme.colorScheme.onSurface))
        Spacer(Modifier.height(7.dp))
        Text(tr(label), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    }
}
