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
import kotlinx.coroutines.delay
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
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
    var cameraPath by rememberSaveable { mutableStateOf("") }
    var cameraBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // 角色主题强制浅/深色（见 AmoreTheme），DeepSeek 按三档选浅/深变体，
    // 输入栏跟随不串色。
    val appliedStyle = amoreStyle()
    val dark = appliedStyle?.dark
        ?: when (state.preferences.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    // Always keep the input container visible; a theme may override it, but its
    // absence must not make the composer disappear in light or dark mode.
    val composerBg = when { appliedStyle?.dark == true -> appliedStyle.card; dark -> Color(0xFF1A1A1A); else -> Color(0xFFFFFFFF) }
    val composerLine = when { appliedStyle?.dark == true -> appliedStyle.dash; dark -> Color(0xFF303030); else -> Color(0xFFE4E4E4) }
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
    // Local draft: seeded from the session, written back through the
    // ViewModel's debounced pending draft. Only DraftField reads the text;
    // the rest of the composer sees the derived typing flag below.
    val draftState = remember(state.currentSessionId) { mutableStateOf(vm.currentDraft()) }
    val typing by remember(state.currentSessionId) { derivedStateOf { draftState.value.isNotBlank() } }
    fun setDraft(text: String) { draftState.value = text; vm.updateDraft(text) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addAttachment(uri)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.addAttachment(uri)
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (text.isNotBlank()) setDraft(draftState.value + if (draftState.value.isBlank()) text else " $text")
        }
    }
    val model = state.selectedModel
    val ready = !state.loading && !state.generating && !cameraBusy
    var previewAttachment by remember { mutableStateOf<Attachment?>(null) }
    LaunchedEffect(state.currentSessionId, model?.id, state.account?.id) { error = "" }
    val cfg = renderTheme()
    val o=cfg.operit
    // cfg.input() merges JSON documents field by field; recomputing it on every
    // keystroke/stream tick is wasted work. Only the state flags below change it.
    val expanded = attachments || lines > 1
    val style = remember(cfg, recording, voiceMode, state.generating, expanded, typing, focused, keyboardOpen) {
        cfg.input(*listOfNotNull(
            "recording".takeIf { recording && voiceMode }, "sending".takeIf { state.generating },
            "expanded".takeIf { expanded }, "typing".takeIf { typing },
            "focus".takeIf { focused }, "keyboard".takeIf { keyboardOpen },
        ).toTypedArray())
    }
    val controls = remember(style) { style.child("buttons") }
    val style2 = AmoreStyles.forConfig(cfg, LocalAmoreDark.current)
    val compact = style2 != null
    val padX = (style.number("paddingX", 0f..64f) ?: if (compact) 6f else 8f).coerceAtMost(32f).dp
    val padY = style.number("paddingY", 0f..64f)?.coerceAtMost(24f)?.dp
    val outer = if (compact) 20.dp else o.inputOuterInset.dp
    Box(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth()) {
    // 输入栏上方像素小人挂件行：小尺寸趴在胶囊上方左侧，不挡 +/麦克风/发送。
    Row(Modifier.fillMaxWidth().height(40.dp).padding(start = outer + 10.dp),
        verticalAlignment = Alignment.Bottom) {
        PokeBuddy(vm, style2)
    }
    ThemeSurface(style, Modifier.testTag("composer.surface").fillMaxWidth().padding(start = outer, end = outer,
        bottom = ((style.number("bottomInset", 0f..64f) ?: if (compact) 6f else 12f)
            .let { if (compact) it.coerceAtMost(8f) else it }).dp),
        composerBg,24f,composerLine,0.65f, dashed = compact, capsule = true) {
      // 单行胶囊高约 44dp（36 触控行 + 上下 4），左右边距 20dp；多行时随行数长高。
      Column(Modifier.fillMaxWidth().heightIn(min = (style.number("height", 32f..220f) ?: 0f).dp)
          .padding(start = padX, end = padX, top = padY ?: 4.dp, bottom = padY ?: 4.dp)) {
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
                tint=MaterialTheme.colorScheme.onSurface,glyphSize=20f,hitSizeDp=36f,capHit=true,onClick={
                    focus.clearFocus();keyboard?.hide();attachments=!attachments
                })
        }
        @Composable fun VoiceButton() {
            ThemeControlButton(controls.child("voice"),if(voiceMode)Icons.Outlined.Keyboard else Icons.Outlined.Mic,
                tr(if(voiceMode)"键盘输入" else "按住说话"),!state.loading&&!state.generating,
                onClick={voiceMode=!voiceMode},paint=Color.Transparent,tint=MaterialTheme.colorScheme.onSurface,glyphSize=20f,hitSizeDp=36f,capHit=true)
        }
        @Composable fun SendButton() {
            ThemeControlButton(controls.child("send"),
                if(state.generating)Icons.Filled.Stop else Icons.Outlined.ArrowUpward,
                tr(if(state.generating)"停止生成" else "发送消息"),state.generating||ready,onClick={
                    if(state.generating)vm.stop() else {
                    focus.clearFocus();keyboard?.hide();vm.send()
                    // Clear locally only when the send actually went through
                    // (a missing model keeps the draft for the user to fix).
                    if (model != null && (draftState.value.isNotBlank() || state.pendingAttachments.isNotEmpty()))
                        draftState.value = ""
                }
                },paint=style.color("sendBg",Color(0xFF3B63D6)),tint=style.color("sendFg",Color.White),stroke=0f,glyphSize=if(state.generating)13f else 16f,hitSizeDp=36f,capHit=true)
        }
        @Composable fun DraftField(modifier:Modifier=Modifier) {
            if(voiceMode)HoldToTalkInput(vm,state,onDraft={ setDraft(it) }){recording=it}
            else ThemeInputField(draftState.value,{ setDraft(it) },style,modifier.testTag("composer.draft").semantics { contentDescription=tr("消息草稿") },
                focusChanged={focused=it},linesChanged={lines=it},drawInnerBackground=false,minHeightDp=36f)
        }
        if (style2?.category == "amore-deepseek") {
            // DeepSeek 输入框（截图同款）：上行输入，下行左 +、深度思考/
            // 智能搜索蓝色胶囊（默认开、点按开关并持久化，发送时按开关走，
            // 见 AmoreViewModel.generate）、右麦克风/发送。
            Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) { DraftField() }
            Row(Modifier.testTag("composer.actions").fillMaxWidth().heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AttachButton()
                ThemeModeChip(tr("深度思考"), Icons.Outlined.AutoAwesome,
                    state.preferences.thinking, ready,
                    style.child("labels").child("thinking"), controls.child("thinking")) {
                    vm.preferences { it.copy(thinking = !it.thinking) }
                }
                ThemeModeChip(tr("智能搜索"), Icons.Outlined.Language,
                    state.preferences.search, ready,
                    style.child("labels").child("search"), controls.child("search")) {
                    vm.preferences { it.copy(search = !it.search) }
                }
                Spacer(Modifier.weight(1f))
                if (!voiceMode && (state.generating || typing || state.pendingAttachments.isNotEmpty()))
                    SendButton()
                else VoiceButton()
            }
        } else {
            // 其余主题单行胶囊：左 +、中间输入、右麦克风（有字/有附件变发送）。
            Row(Modifier.testTag("composer.actions").fillMaxWidth().heightIn(min = 36.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AttachButton()
                Box(Modifier.weight(1f)) { DraftField() }
                if (!voiceMode && (state.generating || typing || state.pendingAttachments.isNotEmpty()))
                    SendButton()
                else VoiceButton()
            }
        }
        if (attachments) {
            Spacer(Modifier.height(10.dp))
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
    }
    if (!attachments) ComposerStickers(style2, outer)
    }
}

/**
 * 像素小人挂件：每主题一个纯绘制像素小人（PixelBuddy 网格数据，
 * AI 自定义主题用其 mascot 款，无主题默认蜜桃猫耳），趴在输入栏上方。
 * 1.5 秒内连点 3 下触发戳一戳（vm.pokeBuddy：系统小条 + 人设回复，
 * 8 秒冷却）；触发时冒玻璃气泡 + 感叹号弹跳。单点小人会晃一下。
 */
@Composable
private fun PokeBuddy(vm: AmoreViewModel, style: AmoreStyle?) {
    val buddyCategory = style?.category ?: renderTheme().aiMascotCategory
    var taps by remember { mutableStateOf<List<Long>>(emptyList()) }
    var bubble by remember { mutableStateOf("") }
    var wiggle by remember { mutableIntStateOf(0) }
    var excited by remember { mutableStateOf(false) }
    LaunchedEffect(bubble) {
        if (bubble.isNotBlank()) { delay(2_600); bubble = ""; excited = false }
    }
    val wiggleAnim by animateFloatAsState(
        targetValue = if (wiggle % 2 == 0) 0f else 1f,
        animationSpec = tween(160, easing = FastOutSlowInEasing), label = "pokeWiggle")
    val bangScale by animateFloatAsState(
        targetValue = if (excited) 1.35f else 0.6f,
        animationSpec = tween(260, easing = FastOutSlowInEasing), label = "pokeBang")
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(48.dp).testTag("composer.poke.buddy")
            .clip(RoundedCornerShape(percent = 50))
            .clickable {
                wiggle++
                val now = System.currentTimeMillis()
                val recent = taps.filter { now - it <= 1_500L } + now
                if (recent.size >= 3) {
                    taps = emptyList()
                    if (vm.pokeBuddy()) {
                        bubble = listOf("嗯？","干嘛","哎呀","别闹","嘿嘿","抓到啦").random()
                        excited = true
                    } else {
                        bubble = "等一下嘛"
                        excited = false
                    }
                } else {
                    taps = recent
                    // 每戳一下都有气泡+弹跳反馈，连戳 3 下触发互动，
                    // 不再出现安卓挂件戳了没反应的情况。
                    bubble = listOf("嗯？","痒~","哎","再来？","嘿").random()
                    excited = recent.size == 2
                }
            },
            contentAlignment = Alignment.BottomCenter) {
            PixelBuddy(buddyCategory,
                Modifier.size(width = 36.dp, height = 40.dp).graphicsLayer {
                    rotationZ = (wiggleAnim - 0.5f) * 14f
                    val scale = 1f + wiggleAnim * 0.08f
                    scaleX = scale; scaleY = scale
                })
            if (excited) Box(
                Modifier.align(Alignment.TopEnd).size(18.dp)
                    .graphicsLayer { scaleX = bangScale; scaleY = bangScale }
                    .clip(RoundedCornerShape(percent = 50))
                    .background(style?.primary ?: MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center) {
                Text("!", fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = style?.selectedFg ?: Color.White)
            }
        }
        if (bubble.isNotBlank()) {
            Text(bubble,
                Modifier.padding(bottom = 14.dp)
                    .then(style?.let { Modifier.amoreGlass(it, 16.dp, AmoreShapeKind.ROUND, elevation = 4.dp) }
                        ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer,
                            16.dp, elevation = 4.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("composer.poke.bubble"),
                fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * 输入栏小挂件：只在胶囊右上外侧放一个 12dp 主题小图形（瓣/叶/泡/线/星），
 * 不再把主题主图当贴纸贴在左右挡 + 与麦克风；不拦截触摸、不挡文字。
 */
@Composable
private fun BoxScope.ComposerStickers(style: AmoreStyle?, outer: androidx.compose.ui.unit.Dp) {
    if (style != null) AmoreThemeOrnament(style,
        Modifier.align(Alignment.TopEnd).offset(x = -(outer + 6.dp), y = (-7).dp))
}

@Composable
private fun AttachmentTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier,
                           style: ThemeStyle, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val fallback = if (dark) Color(0xFF333333) else Color(0xFFEBEBEB)
    val touch = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val look = if (pressed) style.child("pressed").over(style) else style
    val amore = amoreStyle()
    // 附件格跟输入栏一样与主题异形解耦，只留主题边框色，不斜切溢出。
    val shape = RoundedCornerShape(minOf(style.radius ?: 18f, 18f).dp)
    val stroke = style.number("borderWidth", 0f..8f) ?: 0f
    Column(modifier.height(76.dp)
        .alpha(look.alpha ?: 1f).clip(shape).background(look.color("bg", fallback))
        .then(if (amore != null) Modifier.amoreThemedDashed(amore, minOf(style.radius ?: 18f, 18f).dp, AmoreShapeKind.ROUND)
            else if (stroke > 0f) Modifier.border(stroke.dp, style.color("borderColor", MaterialTheme.colorScheme.outline), shape) else Modifier)
        .clickable(interactionSource = touch, indication = null, onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(style.glyph(icon), null, Modifier.size((style.number("iconSize", 10f..32f) ?: style.number("size", 10f..32f) ?: 22f).dp),
            tint = look.color("icon", MaterialTheme.colorScheme.onSurface))
        Spacer(Modifier.height(7.dp))
        Text(tr(label), fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
    }
}
