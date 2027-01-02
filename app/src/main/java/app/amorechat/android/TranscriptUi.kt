@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.amorechat.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Immutable
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal const val TRANSCRIPT_WINDOW_ROWS = 40
internal enum class RowKind { Heading, Reasoning, Content, Actions, Typing }
@Immutable
internal data class TranscriptRow(val message: ChatMessage, val kind: RowKind, val start: Int = 0, val end: Int = 0,
                                  val firstBlock: Boolean = false) {
    val key get() = "${message.id}:$kind:$start"
}

/** Identity belongs to the logical first block, never the first row in a moving window.
 * Keep textSlices and lazy rows: even a very long message only composes the current window. */
internal fun transcriptRows(messages: List<ChatMessage>, expanded: Map<String, Boolean>, fold: Boolean, generating: Boolean, o:OperitValues): List<TranscriptRow> = buildList {
    messages.forEachIndexed { index, message ->
        // 系统小条（如戳一戳互动提示）：只出一行居中小条，不带气泡/操作行。
        if (message.role == "system") {
            add(TranscriptRow(message, RowKind.Content, 0, message.content.length, firstBlock = true))
            return@forEachIndexed
        }
        var first = true
        fun block(kind: RowKind, start: Int = 0, end: Int = 0) {
            add(TranscriptRow(message, kind, start, end, firstBlock = first))
            first = false
        }
        // 思考过程默认关，自定义主题显示选项里开了才显示思考行。
        val showThinking = o.b("show_thinking_process") && message.role != "user" &&
            (message.reasoning.isNotEmpty() || message.reasoningMillis > 0)
        if (showThinking) {
            block(RowKind.Heading)
            if (expanded[message.id] ?: (!fold || (generating && index == messages.lastIndex))) {
                textSlices(message.reasoning).forEach { block(RowKind.Reasoning, it.first, it.last + 1) }
            }
        }
        // 语音回复等合成好再整条出现：streaming 且还没有语音附件时不渲染
        // 正文/操作行（不显示「语音生成中」占位、不先露文本）。
        val voicePending = message.role == "assistant" && message.voiceReply &&
            message.status == "streaming" &&
            message.attachments.none { it.mime.startsWith("audio/") }
        if (voicePending) {
            // 等待期间只显示输入中点点（思考开了则已有思考行），语音条好了一次出现。
            if (!showThinking) block(RowKind.Typing)
        } else {
            // 关掉/不显示的控件不留空行：语音消息正文不渲染时不生成内容行，
            // 身份（头像/名字）自动落到下一行（语音条所在的操作行）。
            val hasAudio = message.attachments.any { it.mime.startsWith("audio/") }
            val slices = textSlices(message.content)
            when {
                message.role == "user" && hasAudio -> Unit
                hasAudio -> {
                    // AI 语音条只在操作行显示；正文行仅在有图片/小手机卡时才有内容。
                    val extras = extractImageUrls(message.content).isNotEmpty() ||
                        (message.status == "done" && MiniAppExtractor.extract(message.content) != null)
                    if (extras) slices.firstOrNull()?.let { block(RowKind.Content, it.first, it.last + 1) }
                }
                else -> slices.forEach { block(RowKind.Content, it.first, it.last + 1) }
            }
            // 用户消息无附件、非末条时操作行什么都不显示，不生成空行占位。
            val actionsVisible = message.role != "user" || message.attachments.isNotEmpty() ||
                message.content.isEmpty() || (index == messages.lastIndex && !generating)
            if (actionsVisible) block(RowKind.Actions, 0, message.content.length)
        }
    }
}

@Composable
internal fun Transcript(vm: AmoreViewModel, state: AppState, modifier: Modifier = Modifier) {
    val messages = state.current?.messages.orEmpty()
    val session = state.currentSessionId
    val expanded = remember(session) { mutableStateMapOf<String, Boolean>() }
    // toMap() on every recomposition also re-keyed the rows producer below.
    val expansion by remember(session) { derivedStateOf { expanded.toMap() } }
    val o=renderTheme().operit
    OperitObserveGeneration(messages.lastOrNull()?.takeIf { it.role == "assistant" }?.id, state.generating)
    val rows by produceState<List<TranscriptRow>>(emptyList(), messages, expansion, state.preferences.foldReasoning, state.generating,o) {
        value = withContext(Dispatchers.Default) { transcriptRows(messages, expansion, state.preferences.foldReasoning, state.generating,o) }
    }
    val list = rememberLazyListState()
    var start by remember(session) { mutableIntStateOf(0) }
    var follow by remember(session) { mutableStateOf(true) }
    var located by remember(session) { mutableStateOf<String?>(null) }
    val windowStart = start.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
    val end = minOf(windowStart + TRANSCRIPT_WINDOW_ROWS, rows.size)
    val visible = rows.subList(windowStart, end)
    // canScrollForward changes while scrolling; derivedStateOf keeps that
    // from recomposing the whole transcript on every scroll frame.
    val latest by remember(rows.size, end) { derivedStateOf { end == rows.size && !list.canScrollForward } }
    val scope = rememberCoroutineScope()
    val speech = LocalSpeechController.current
    val last = messages.lastOrNull()
    var readingCandidate by remember(session) { mutableStateOf<String?>(null) }
    LaunchedEffect(last?.id, state.generating, last?.status) {
        if (state.generating && last?.role == "assistant") readingCandidate = last.id
        else if (!state.generating && last?.id == readingCandidate) {
            readingCandidate = null
            // 系统自动朗读同样受人设语音总闸+全局开关控制：人设关了语音输出就不出声
            // （手动点朗读按钮不受影响）。
            if (last?.status == "done" && !state.preferences.muted &&
                state.preferences.aiVoiceReply && vm.personaVoiceAllowed() &&
                !last.voiceReply && vm.effectiveVoiceId().isBlank()) speech?.speak(last.id, last.content)
        }
    }
    LaunchedEffect(rows.size, last?.replyVersionIndex, last?.content?.length, last?.reasoning?.length, list.layoutInfo.viewportEndOffset, follow) {
        if (follow && rows.isNotEmpty() && !list.isScrollInProgress) {
            start = (rows.size - TRANSCRIPT_WINDOW_ROWS).coerceAtLeast(0)
            withFrameNanos { }
            list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
    }
    LaunchedEffect(state.searchTargetMessageId, rows.size) {
        val target = state.searchTargetMessageId ?: return@LaunchedEffect
        if (located == target) return@LaunchedEffect
        val at = rows.indexOfFirst { it.message.id == target }
        if (at >= 0) {
            located = target; follow = false
            start = (at - 2).coerceAtLeast(0)
            withFrameNanos { }
            list.scrollToItem((at - start + if (start > 0) 1 else 0).coerceAtLeast(0))
        }
    }
    // Narrow row inputs: rows skip recomposition on a stream publish unless
    // one of these actually changed (whole-AppState params defeated skipping).
    val selectedPersona = remember(state.preferences.contextJson) {
        ContextLibrary.decode(state.preferences.contextJson).selectedPersona
    }
    val personaName = selectedPersona?.name
    val selectedModel = state.selectedModel
    val modelProvider = remember(selectedModel?.id, selectedModel?.baseUrl, selectedModel?.server) {
        selectedModel?.let {
            if (it.server) "AmoreChat" else runCatching { java.net.URI(it.baseUrl).host }.getOrNull().orEmpty()
        }
    }
    val launcher = LocalMiniAppLauncher.current
    val latestLauncher by rememberUpdatedState(launcher)
    val onOpenMiniApp = remember { { launch: MiniAppLaunch -> latestLauncher(launch) } }
    val scroll = remember(session) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) follow = false
                return Offset.Zero
            }
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    Box(modifier.fillMaxWidth().pointerInput(Unit) {
        detectTapGestures { keyboard?.hide(); focus.clearFocus() }
    }) {
        // 键盘弹起时收起空状态主图、只留问候一行并上移避让，避免问候文字
        // 与主图/输入栏重叠错位；键盘收起恢复主图居中。
        val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        if (messages.isEmpty()) Column(Modifier.align(if (imeOpen) Alignment.TopCenter else Alignment.Center)
            .padding(top = if (imeOpen) 24.dp else 0.dp, bottom = if (imeOpen) 0.dp else 74.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            if (imeOpen) Unit else if (amoreStyle()?.category == "amore-deepseek") {
                WhaleMark(150.dp)
            } else if (amoreYujieActive()) {
                // 聊天空状态（御姐）：主图居中，玫瑰/皇冠/黑猫/口红/珍珠/蝴蝶结环绕，
                // 全部收进 320x300 容器不靠溢出摆放。
                Box(Modifier.size(width = 320.dp, height = 300.dp)) {
                    AmoreSticker(R.drawable.yujie_woman, 190.dp,
                        Modifier.align(Alignment.Center).offset(y = 10.dp))
                    AmoreSticker(R.drawable.yujie_crown, 64.dp,
                        Modifier.align(Alignment.Center).offset(x = (-108).dp, y = (-108).dp))
                    AmoreSticker(R.drawable.yujie_rose, 46.dp,
                        Modifier.align(Alignment.Center).offset(x = 116.dp, y = (-92).dp))
                    AmoreSticker(R.drawable.yujie_cat, 52.dp,
                        Modifier.align(Alignment.Center).offset(x = (-122).dp, y = 44.dp))
                    AmoreSticker(R.drawable.yujie_lipstick, 40.dp,
                        Modifier.align(Alignment.Center).offset(x = 124.dp, y = 52.dp))
                    AmoreSticker(R.drawable.yujie_pearl, 36.dp,
                        Modifier.align(Alignment.Center).offset(x = (-72).dp, y = 118.dp))
                    AmoreSticker(R.drawable.yujie_bow, 48.dp,
                        Modifier.align(Alignment.Center).offset(x = 84.dp, y = 116.dp))
                }
            } else if (amorePinkActive()) {
                // 聊天空状态：云朵女孩 + 贴纸环绕（对照 iOS 320x248 固定容器，
                // 贴纸 offset 全部收进容器内，不靠溢出摆放）。
                Box(Modifier.size(width = 320.dp, height = 248.dp)) {
                    // 贴纸互不重叠、全部收进 320x248 容器：猫爪移到大蝴蝶结
                    // 下方左侧，猫脸补回右上（不再被右上菜单一带遮住），
                    // 蓝蝴蝶结/蝴蝶在右侧上下分开。
                    AmoreSticker(R.drawable.amore_girl_cloud, 232.dp,
                        Modifier.align(Alignment.Center).offset(y = 24.dp))
                    AmoreSticker(R.drawable.amore_bow_big, 72.dp,
                        Modifier.align(Alignment.Center).offset(x = (-104).dp, y = (-84).dp))
                    AmoreSticker(R.drawable.amore_paw_chat, 28.dp,
                        Modifier.align(Alignment.Center).offset(x = (-138).dp, y = (-34).dp))
                    AmoreSticker(R.drawable.amore_strawberry, 40.dp,
                        Modifier.align(Alignment.Center).offset(x = (-126).dp, y = 26.dp))
                    AmoreSticker(R.drawable.amore_cat_face, 52.dp,
                        Modifier.align(Alignment.Center).offset(x = 104.dp, y = (-84).dp))
                    AmoreSticker(R.drawable.amore_heart_blue, 26.dp,
                        Modifier.align(Alignment.Center).offset(x = 56.dp, y = (-106).dp))
                    AmoreSticker(R.drawable.amore_bow_blue, 34.dp,
                        Modifier.align(Alignment.Center).offset(x = 132.dp, y = (-28).dp))
                    AmoreSticker(R.drawable.amore_butterfly_pink, 34.dp,
                        Modifier.align(Alignment.Center).offset(x = 128.dp, y = 36.dp))
                }
            } else if (amoreStyle() != null) {
                // 新主题空状态：主图居中（320x300 容器，与御姐同规格）。
                Box(Modifier.size(width = 320.dp, height = 300.dp)) {
                    AmoreSticker(amoreStyle()!!.heroRes, stickerWidth(amoreStyle()!!.heroRes, 210.dp, 236.dp),
                        Modifier.align(Alignment.Center).offset(y = 10.dp))
                }
            } else WhaleMark(38.dp)
            Text(tr("你好，有什么我能帮你的吗？"), fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                fontFamily = amoreStyle()?.visual?.titleFont,
                letterSpacing = amoreStyle()?.visual?.titleLetterSpacing ?: 0.sp,
                textAlign = TextAlign.Center,
                color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
            if (state.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else LazyColumn(state = list, modifier = Modifier.fillMaxSize().nestedScroll(scroll),
            // 不用固定行距：间距只加在每条消息首行上方，关掉思考/网页等控件后
            // 对应行消失、布局立即收缩，不留固定空白。
            contentPadding = PaddingValues(start = 23.dp, end = 20.dp, top = 64.dp, bottom = 22.dp)) { // fix47 顶栏悬浮：首条在毛玻璃顶栏下，滚动时从其下透出
            if (windowStart > 0) item(key = "previous-window") {
                TextButton(onClick = {
                    follow = false; start = (windowStart - 20).coerceAtLeast(0)
                    scope.launch { withFrameNanos { }; list.scrollToItem(0) }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("查看更早内容 · 前 $windowStart 段") }
            }
            items(visible, key = { it.key }, contentType = { it.kind }) { row ->
                val message = row.message
                val active = state.generating && message.id == last?.id
                val rowExpanded = expansion[message.id] ?: (!state.preferences.foldReasoning || active)
                // Stable per-row callback: a fresh lambda here recomposed the
                // row on every stream publish even when nothing in it changed.
                val onReasoning = remember(message.id, rowExpanded) {
                    { expanded[message.id] = !rowExpanded }
                }
                Box(Modifier.padding(top = if (row.firstBlock) 22.dp else 0.dp)) {
                MessageRow(vm, row, active, rowExpanded,
                    generating = state.generating, hasModel = selectedModel != null,
                    muted = state.preferences.muted, voiceName = state.preferences.voiceName,
                    remoteSpeaking = state.remoteSpeakingId == message.id,
                    highlight = state.searchTargetMessageId == message.id,
                    isLast = message.id == last?.id,
                    canRegenerate = !state.generating && selectedModel != null &&
                        ChatPolicy.canRegenerate(messages, message.id),
                    accountName = state.account?.username,
                    avatarPath = state.preferences.avatarPath, personaName = personaName,
                    modelName = selectedModel?.name, modelProvider = modelProvider,
                    onReasoning = onReasoning, onOpenMiniApp = onOpenMiniApp,
                    memorySessions = state.sessions.filter { it.personaId == selectedPersona?.id },
                    memoryPersonaId = selectedPersona?.id)
                }
            }
            if (end < rows.size) item(key = "next-window") {
                TextButton(onClick = {
                    start = (windowStart + 20).coerceAtMost((rows.size - TRANSCRIPT_WINDOW_ROWS).coerceAtLeast(0))
                    scope.launch { withFrameNanos { }; list.scrollToItem(0) }
                }, modifier = Modifier.padding(top = 22.dp).fillMaxWidth().heightIn(min = 48.dp)) { Text("查看后续内容 · 余 ${rows.size - end} 段") }
            }
            item(key = "transcript-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if (!latest && messages.isNotEmpty()) {
            val style = renderTheme().buttons.child("floating")
            Box(Modifier.align(Alignment.BottomEnd).padding(12.dp)) {
                FilledIconButton(onClick = { follow = true; located = null }, modifier = Modifier.size(44.dp),
                    shape = amoreStyle()?.let { it.amoreShape(22.dp, it.visual.iconShape) }
                        ?: style.radius?.let { RoundedCornerShape(it.dp) } ?: CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = style.color("bg", MaterialTheme.colorScheme.primaryContainer),
                        contentColor = style.color("fg", MaterialTheme.colorScheme.onPrimaryContainer))) {
                    Icon(Icons.Outlined.ArrowDownward, tr("跳到最新"), Modifier.size((style.number("iconSize", 10f..32f) ?: 23f).dp))
                }
            }
        }
    }
}

@Composable
private fun MessageRow(vm: AmoreViewModel, row: TranscriptRow, active: Boolean,
                       expanded: Boolean, generating: Boolean, hasModel: Boolean,
                       muted: Boolean, voiceName: String, remoteSpeaking: Boolean,
                       highlight: Boolean, isLast: Boolean,
                       canRegenerate: Boolean, accountName: String?, avatarPath: String,
                       personaName: String?, modelName: String?, modelProvider: String?,
                       onReasoning: () -> Unit,
                       onOpenMiniApp: (MiniAppLaunch) -> Unit,
                       memorySessions: List<ChatSession> = emptyList(), memoryPersonaId: String? = null) {
    val message = row.message
    if (message.role == "system") {
        val style = amoreStyle()
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(message.content,
                Modifier.clip(RoundedCornerShape(percent = 50))
                    .background(style?.let { it.card.copy(alpha = it.cardAlpha) }
                        ?: MaterialTheme.colorScheme.surfaceContainer)
                    .then(style?.let { Modifier.amoreThemedDashed(it, 16.dp, AmoreShapeKind.ROUND) }
                        ?: Modifier.border(0.55.dp, MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(percent = 50)))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .testTag("chat.system.strip"),
                fontSize = 12.5.sp, textAlign = TextAlign.Center,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val user = message.role == "user"
    OperitMessageBlock(user, row.firstBlock, accountName, avatarPath, personaName,
        modifier = Modifier.then(if (highlight) Modifier.border(1.dp,
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(12.dp)) else Modifier)) {
        when (row.kind) {
            RowKind.Heading -> {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                val thinking = active && message.content.isEmpty()
                Row(Modifier.heightIn(min = 37.dp).clickable(onClick = onReasoning),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!thinking) Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    if (thinking&&(!renderTheme().operit.enabled||renderTheme().operit.b("show_chat_floating_dots_animation"))) TypingDots(muted) else {
                        val seconds = ((message.reasoningMillis + 500) / 1000).coerceIn(1, 86_400)
                        Text(if (message.status == "failed" && message.content.isEmpty()) "思考已中断"
                             else if (message.reasoningMillis > 0) "已思考（用时 $seconds 秒）" else "已思考",
                            fontSize = 15.5.sp, color = muted)
                    }
                    Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, null,
                        Modifier.size(13.dp), tint = muted)
                }
            }
            RowKind.Reasoning -> {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, bottom = 7.dp)) {
                    Box(Modifier.width(1.dp).heightIn(min = 24.dp).align(Alignment.Top)
                        .background(MaterialTheme.colorScheme.outlineVariant))
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        SelectionContainer { Text(message.reasoning.substring(row.start, row.end),
                            fontSize = 15.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            RowKind.Content -> {
                val content = message.content.substring(row.start, row.end)
                if (user) {
                    // 语音条消息只显示语音气泡，文字稿点「转文字」看，不重复占屏。
                    if (message.attachments.none { it.mime.startsWith("audio/") })
                        UserMessageMenu(vm, message, generating, hasModel) { open ->
                            UserMessageBubble(content, renderTheme().userBubble, open = open)
                        }
                } else Column {
                    val draft = remember(message.id, message.content, message.status) {
                        if (message.status == "done") MiniAppExtractor.extract(message.content) else null
                    }
                    // textSlices can split one long HTML reply into several content rows.
                    // Show the explanation and the card exactly once, on the first content row,
                    // regardless of whether a reasoning heading preceded it.
                    val firstContent = row.start == 0
                    val shownContent = (if (draft != null) {
                        if (firstContent) MiniAppExtractor.visibleChatText(message.content) else ""
                    } else content).replace(MemoryNet.MARKER, "").trim()
                    // 输出模式生成开始就定死：语音模式从头不显示正文（先占位、后语音条），
                    // 文本模式一直显示文本、永不突然转语音。旧消息无标记时按有无语音附件兼容。
                    val hasVoice = message.attachments.any { it.mime.startsWith("audio/") }
                    // 有语音条才按语音呈现；done 却无语音（旧版合成失败遗留）显示文本兜底，
                    // 不自动把语音转成文本气泡、也不留「语音生成中」占位。
                    val voiceMode = hasVoice
                    if (voiceMode) {
                        // 正文不显示，转文字长按语音条才看。
                    } else if (shownContent.isNotEmpty())
                        AssistantMessageBubble(shownContent, renderTheme().assistantBubble)
                    // 图片回复显示：正文里的 Markdown/裸图片链接直接渲染（失败中文占位）。
                    if (firstContent) extractImageUrls(message.content).forEach { url ->
                        RemoteImage(url, Modifier.padding(top = 8.dp).widthIn(max = 420.dp))
                    }
                    // The assistant delivered a 小手机 page: an HTML fence plus a JSON manifest.
                    // AI 按内置提示词发 [[记忆网]] 标记：记忆网图由本机 HTML 实现。
                    if (firstContent && message.status == "done" &&
                        message.content.contains(MemoryNet.MARKER)) {
                        MemoryNetCard(memorySessions, personaName, memoryPersonaId,
                            modifier = Modifier.padding(top = 8.dp))
                    }
                    if (draft != null && firstContent) {
                        MiniAppCard(draft, onOpen = { onOpenMiniApp(MiniAppLaunch(message.id + "-" + draft.fingerprint, draft)) },
                            modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            RowKind.Typing -> Row(Modifier.heightIn(min = 37.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TypingDots(MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RowKind.Actions -> Column(horizontalAlignment=if(user)Alignment.End else Alignment.Start) {
                if (!user && renderTheme().operit.b("show_web_sources") && row.end >= message.content.length) WebSourcesChip(message.sources)
                OperitMessageMetadata(message, generating, modelName, modelProvider)
                if (user) UserMessageActions(vm, message, isLast, generating, hasModel)
                else MessageActions(vm, message, active, isLast, generating, hasModel, canRegenerate, muted, voiceName, remoteSpeaking)
            }
        }
    }
}

@Composable
internal fun UserMessageBubble(content: String, style: ThemeStyle, modifier: Modifier = Modifier, open: () -> Unit = {}) {
    val limit = style.number("maxWidthRatio", 0.35f..1f) ?: 0.78f
    val click = modifier.layout { measurable, constraints ->
        val max = if (constraints.hasBoundedWidth) (constraints.maxWidth * limit).roundToInt() else constraints.maxWidth
        val child = measurable.measure(constraints.copy(minWidth = 0, maxWidth = max))
        layout(child.width, child.height) { child.placeRelative(0, 0) }
    }.combinedClickable(onClick = {}, onLongClick = open)
    val body: @Composable () -> Unit = {
        Text(content, style = MaterialTheme.typography.bodyLarge,
            fontSize = style.number("fontSize", 10f..36f)?.sp ?: MaterialTheme.typography.bodyLarge.fontSize,
            fontWeight = style.weight(), fontFamily = operitMessageFont("user") ?: MaterialTheme.typography.bodyLarge.fontFamily,
            color = style.color("fg", MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.padding(start = (style.number("paddingX", 0f..64f) ?: 15f).dp,
                end = (style.number("paddingRight", 0f..64f) ?: style.number("paddingX", 0f..64f) ?: 15f).dp,
                top = (style.number("paddingY", 0f..64f) ?: 11f).dp, bottom = (style.number("paddingY", 0f..64f) ?: 11f).dp))
    }
    Box {
        if (!style.present) Surface(shape = RoundedCornerShape(topStart = 23.dp, topEnd = 23.dp, bottomEnd = 5.dp, bottomStart = 23.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = click) { body() }
        else ThemeSurface(style, click, MaterialTheme.colorScheme.surfaceContainerHigh, 23f) { body() }
        // 气泡角小挂件：主题小图形贴在右上角外，不挡文字。
        amoreStyle()?.let { AmoreThemeOrnament(it,
            Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = (-4).dp)) }
    }
}

/** The LazyColumn already deducted its content padding. Cap the *outer* surface
 * once, in pixels, and give Markwon a loose spec (not a fill-width request). */
@Composable
internal fun AssistantMessageBubble(content: String, style: ThemeStyle, modifier: Modifier = Modifier) {
    val ratio = style.number("maxWidthRatio", 0.35f..1f) ?: 0.91f
    val capped = modifier.layout { measurable, column ->
        val max = if (column.hasBoundedWidth) (column.maxWidth * ratio).roundToInt() else column.maxWidth
        val child = measurable.measure(column.copy(minWidth = 0, maxWidth = max))
        layout(child.width.coerceAtLeast(column.minWidth), child.height) { child.placeRelative(0, 0) }
    }
    Column {
        val fallback=if(renderTheme().operit.enabled&&renderTheme().operit.s("chat_style")=="bubble")MaterialTheme.colorScheme.surfaceContainer else Color.Transparent
        Box {
            if (style.present) ThemeSurface(style, capped, fallback, 20f) {
                MarkdownBody(content, Modifier.padding(start=maxOf(style.number("paddingX",0f..64f)?:14f,14f).dp,
                    end=(style.number("paddingRight",0f..64f)?:style.number("paddingX",0f..64f)?:12f).dp,
                    top=maxOf(style.number("paddingY",0f..64f)?:10f,10f).dp,bottom=maxOf(style.number("paddingY",0f..64f)?:10f,10f).dp), style)
            } else Box(capped) { MarkdownBody(content, theme = style) }
            amoreStyle()?.let { AmoreThemeOrnament(it,
                Modifier.align(Alignment.TopStart).offset(x = 4.dp, y = (-4).dp)) }
        }
        MarkdownCodeActions(content)
    }
}

@Composable
private fun UserMessageMenu(vm: AmoreViewModel, message: ChatMessage, generating: Boolean,
                            hasModel: Boolean, anchor: @Composable (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val speech = LocalSpeechController.current
    var menu by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Box {
        anchor { menu = true }
        AmoreDropdownMenu(menu, { menu = false }) {
            AmorePinkMenuItem(tr("复制全文"), Icons.Outlined.ContentCopy, 0,
                enabled = message.content.isNotEmpty()) { menu = false; copyText(context, message.content) }
            AmorePinkMenuDivider()
            AmorePinkMenuItem(tr("选择文本"), Icons.Outlined.TextFields, 1,
                enabled = message.content.isNotEmpty()) { menu = false; selection = true }
            AmorePinkMenuDivider()
            AmorePinkMenuItem(tr("编辑内容"), Icons.Outlined.Edit, 2,
                enabled = !generating) { menu = false; editing = true }
            AmorePinkMenuDivider()
            AmorePinkMenuItem(tr("重新执行"), Icons.Outlined.Refresh, 3,
                enabled = !generating && hasModel) { menu = false; vm.reexecute(message.id) }
            AmorePinkMenuDivider()
            AmorePinkMenuItem(tr("删除此条及后续"), Icons.Outlined.DeleteOutline, 4,
                enabled = !generating, danger = true) { menu = false; deleting = true }
        }
    }
    if (selection) FullTextSelection(message.content) { selection = false }
    if (editing) EditMessageDialog(message, !generating, hasModel,
        onDismiss = { editing = false }) { text, resend ->
        if (vm.editUserMessage(message.id, text, resend)) {
            speech?.stop()
            editing = false
        }
    }
    if (deleting) ConfirmAction(tr("删除消息？"), tr("此消息及其后的本机消息会被删除，无法撤销。"), tr("删除"),
        onDismiss = { deleting = false }, destructive = true) { deleting = false; speech?.stop(); vm.deleteFrom(message.id) }
}

@Composable
private fun UserMessageActions(vm: AmoreViewModel, message: ChatMessage, isLast: Boolean,
                               generating: Boolean, hasModel: Boolean) {
    val speech = LocalSpeechController.current
    if (message.attachments.isEmpty() && !isLast && message.content.isNotEmpty()) return
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.attachments.forEach { att ->
            AttachmentUi(att, Modifier.widthIn(max = 320.dp), user = true,
                onTranscribe = { vm.transcribeAttachment(vm.state.value.currentSessionId, message.id, att) })
        }
        if (message.content.isEmpty()) UserMessageMenu(vm, message, generating, hasModel) { open ->
            CompactAction(Icons.Outlined.MoreHoriz, tr("消息操作"), MaterialTheme.colorScheme.onSurfaceVariant, onClick = open)
        }
        if (isLast && !generating) TextButton(onClick = {
            speech?.stop(); vm.generateForUser(message.id)
        }, enabled = hasModel) { Text(tr("生成回复")) }
    }
}

@Composable
private fun MessageActions(vm: AmoreViewModel, message: ChatMessage, active: Boolean, last: Boolean,
                           generating: Boolean, hasModel: Boolean, canRegenerate: Boolean,
                           muted: Boolean, voiceName: String, remoteSpeaking: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speech = LocalSpeechController.current
    var selection by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val speaking = speech?.speakingId == message.id || remoteSpeaking
    fun regenerate() { speech?.stop(); vm.regenerate(message.id) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        message.attachments.forEach { att ->
            AttachmentUi(att, Modifier.widthIn(max = 780.dp), user = false,
                onTranscribe = { vm.transcribeAttachment(vm.state.value.currentSessionId, message.id, att) })
        }
        if (active && message.content.isBlank()&&(!renderTheme().operit.enabled||renderTheme().operit.b("show_input_processing_status"))) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); MutedNote(tr("正在回复…"))
        }
        if (message.failure.isNotBlank() || message.status in setOf("failed", "error", "interrupted")) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(message.failure.ifBlank { tr("回复已中断，已有内容已保留。") },
                        color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    if (last) TextButton(onClick = { vm.continueReply(message.id) }, enabled = !generating && hasModel) { Text(tr("继续回复")) }
                }
            }
        }
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            var copyMenu by remember { mutableStateOf(false) }
            Box {
                CompactAction(Icons.Outlined.ContentCopy, tr("复制或选择消息文本"), dim,
                    enabled = !active || message.content.isNotEmpty()) { copyMenu = true }
                AmoreDropdownMenu(copyMenu, { copyMenu = false }) {
                    AmorePinkMenuItem(tr("复制全文"), Icons.Outlined.ContentCopy, 0,
                        enabled=message.content.isNotEmpty()) {copyMenu=false;copyText(context,message.content)}
                    AmorePinkMenuDivider()
                    AmorePinkMenuItem(tr("选择文本"), Icons.Outlined.TextFields, 1,
                        enabled=message.content.isNotEmpty()) {copyMenu=false;selection=true}
                    if (last) { AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("重新生成"), Icons.Outlined.Refresh, 2,
                            enabled = canRegenerate) { copyMenu = false; regenerate() } }
                    if(last && message.status in setOf("failed","error","interrupted")) { AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("继续回复"), Icons.Outlined.PlayArrow, 3,
                            enabled=!generating && hasModel) {copyMenu=false;vm.continueReply(message.id)} }
                    AmorePinkMenuDivider()
                    AmorePinkMenuItem(tr("删除此条及后续"), Icons.Outlined.DeleteOutline, 4,
                        enabled=!generating, danger=true) {copyMenu=false;delete=true}
                }
            }
            if (message.status == "done" && message.content.isNotEmpty()) {
                CompactAction(if (message.vote == 1) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, tr("赞同"),
                    if (message.vote == 1) MaterialTheme.colorScheme.primary else dim,
                    enabled = !speaking) { vm.vote(message.id, if (message.vote == 1) 0 else 1) }
                CompactAction(if (message.vote == -1) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, tr("不赞同"),
                    if (message.vote == -1) MaterialTheme.colorScheme.primary else dim,
                    enabled = !speaking) { vm.vote(message.id, if (message.vote == -1) 0 else -1) }
                CompactAction(if (speaking) Icons.Outlined.StopCircle else Icons.Outlined.VolumeUp,
                    if (speaking) tr("停止朗读") else tr("朗读回复"), dim,
                    enabled = !active) {
                    if (speaking) { speech?.stop(); vm.stopRemoteSpeech() } else {
                        /* 手动朗读不改持久静音 */
                        // 按人设音色远程 TTS；失败中文提示并改系统朗读，不崩。
                        scope.launch {
                            if (!vm.speakRemote(message.id, message.content)) {
                                speech?.configure(false, voiceName)
                                speech?.speak(message.id, message.content)
                            }
                        }
                    }
                }
                CompactAction(Icons.Outlined.Share, tr("分享消息"), dim) {
                    scope.launch { shareFullText(context, message.content) }
                }
            }
            Spacer(Modifier.weight(1f))
            if (last && !active) CompactAction(Icons.Outlined.Refresh, tr("重新生成"), dim, enabled = canRegenerate) { regenerate() }
        }
        if (message.replyVersionCount > 1) {
            val index = message.replyVersionIndex
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { speech?.stop(); vm.switchReplyVersion(message.id, -1) },
                    enabled = last && !generating && index > 0) {
                    Icon(Icons.Outlined.ChevronLeft, tr("上一版回复"))
                }
                Text("${index + 1} / ${message.replyVersionCount}")
                IconButton(onClick = { speech?.stop(); vm.switchReplyVersion(message.id, 1) },
                    enabled = last && !generating && index < message.replyVersionCount - 1) {
                    Icon(Icons.Outlined.ChevronRight, tr("下一版回复"))
                }
            }
            if (!last) MutedNote(tr("仅可切换末条回复版本"))
        }
    }
    if (selection) FullTextSelection(message.content) { selection = false }
    if (delete) ConfirmAction(tr("删除消息？"), tr("此消息及其后的本机消息会被删除，无法撤销。"), tr("删除"),
        onDismiss = { delete = false }, destructive = true) { delete = false; speech?.stop(); vm.deleteFrom(message.id) }
}

@Composable
private fun EditMessageDialog(message: ChatMessage, canEdit: Boolean, hasModel: Boolean,
                              onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit) {
    var text by remember(message.id) { mutableStateOf(message.content) }
    val clean = text.trim()
    val valid = canEdit && clean != message.content && clean.length <= 300_000 &&
        (clean.isNotEmpty() || message.attachments.isNotEmpty())
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("编辑内容")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 8,
                    label = { Text(tr("消息内容")) })
                MutedNote(tr("编辑后的对话从此条继续，完整原对话保存在聊天历史。重新生成可能计费。"))
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onSave(text, true) }, enabled = valid && hasModel) { Text(tr("保存并重新生成")) }
                TextButton(onClick = { onSave(text, false) }, enabled = valid) { Text(tr("保存")) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } })
}

/** 32dp visual/tap unit and 20dp glyph matching the iOS compact message toolbar. */
@Composable
private fun CompactAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
                          tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    val style = renderTheme().cards.child("actionBar")
    ThemeSurface(style, Modifier.size(32.dp).clickable(enabled = enabled, onClick = onClick), Color.Transparent, 8f) {
        val icons = renderTheme().icons
        val paint = style.color("fg", icons.color("tint", tint))
        Icon(icon, label, Modifier.align(Alignment.Center).size((icons.number("size", 10f..32f) ?: 20f).dp),
            tint = if (enabled) paint else paint.copy(alpha = .35f))
    }
}


@Composable
private fun TypingDots(color: androidx.compose.ui.graphics.Color) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "typing")
    val phase = transition.animateFloat(0f, 3f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing),
            androidx.compose.animation.core.RepeatMode.Restart), label = "dots")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            // Phase read in the layer: no per-frame recomposition.
            Box(Modifier.size(5.dp)
                .graphicsLayer { alpha = if (phase.value.toInt() == i) 1f else 0.35f }
                .clip(CircleShape).background(color))
        }
    }
}
