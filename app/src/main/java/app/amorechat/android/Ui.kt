@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.amorechat.android

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AmoreApp(vm: AmoreViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // JSON decode on every recomposition (each keystroke/stream tick) is waste;
    // it only depends on the stored context document.
    val themeTarget=remember(state.preferences.contextJson) {
        ContextLibrary.decode(state.preferences.contextJson).selectedPersonaId
    }
    LaunchedEffect(themeTarget,state.loading) { if(!state.loading)ThemeManager.selectTarget(themeTarget) }
    LaunchedEffect(state.account?.id, state.loading, lifecycle) {
        if (!state.loading) ThemeManager.selectAccount(state.account?.id)
        if (!state.loading && lifecycle.isAtLeast(Lifecycle.State.RESUMED)) {
            ThemeManager.expire()
            vm.refreshThemes()
            while (true) { delay(60_000); ThemeManager.expire() }
        }
    }
    // 底部 3 tab：0 会话 / 1 人设世界市场 / 2 设置。聊天层常驻组合，
    // 市场/设置只是覆盖层，切 tab 不销毁会话状态（草稿/滚动/抽屉都在）。
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var models by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    var contextPage by rememberSaveable { mutableStateOf("") }
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    val density=LocalDensity.current
    val scope = rememberCoroutineScope()
    val width = minOf(352.dp, LocalConfiguration.current.screenWidthDp.dp * 0.88f)
    // 设置 tab 的返回由 SettingsUi/IosSettingsSheet 自己处理（子页→首页→会话）；
    // 模型/人设/世界书覆盖层各有 BackHandler。这里只管市场 tab 与侧栏抽屉。
    BackHandler(enabled = tab == 1 || (tab == 0 && !models && contextPage.isBlank() && drawerOpen)) {
        if (tab == 1) tab = 0 else drawerOpen = false
    }
    LaunchedEffect(drawerOpen,tab,models,contextPage) { if(drawerOpen||tab!=0||models||contextPage.isNotBlank()) { keyboard?.hide();focus.clearFocus() } }
    AmoreTheme(state.preferences) {
      OperitSystemBars(ThemeManager.config)
      AppLanguage(state.preferences.language) {
       val speech=rememberSpeechController(state.preferences,state.currentSessionId)
       LaunchedEffect(drawerOpen,tab,models,contextPage) { if(drawerOpen||tab!=0||models||contextPage.isNotBlank())speech.stop() }
       CompositionLocalProvider(LocalSpeechController provides speech) {
        val backdrop=rememberOperitBackdrop()
        CompositionLocalProvider(LocalOperitBackdrop provides backdrop) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) {
            // 蜜桃/御姐 edge-to-edge：渐变画满全屏（含状态栏/导航栏区域，系统栏
            // 透明见 OperitSystemBars），内容仍在 safeDrawingPadding 内。
            if (amorePinkActive()) AmorePinkBackground(Modifier.fillMaxSize())
            if (amoreYujieActive()) AmoreYujieBackground(Modifier.fillMaxSize())
            OperitStatusBarPaint(ThemeManager.config)
            var openedMiniApp by remember { mutableStateOf<MiniAppLaunch?>(null) }
            CompositionLocalProvider(LocalMiniAppLauncher provides { openedMiniApp = it }) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            // imePadding 只加在内容区：键盘升起时输入栏贴键盘上沿，
            // 底部 tab 栏留在原位被键盘盖住，不被顶起。
            Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
                    // 聊天主页常驻组合：切到市场/设置 tab 时只被覆盖层盖住，
                    // 不销毁组合，会话草稿/滚动位置/抽屉状态全部保留。
                    Box(Modifier.fillMaxSize()
                        .then(if (tab != 0 || models || contextPage.isNotBlank())
                            Modifier.clearAndSetSemantics { } else Modifier)) {
                        val pinkTheme = amorePinkActive()
                        val yujieTheme = amoreYujieActive()
                        val themedTheme = pinkTheme || yujieTheme
                        val drawerProgress = animateFloatAsState(
                            targetValue = if (drawerOpen) 1f else 0f,
                            animationSpec = tween(220),
                            label = "drawer",
                        )
                        val drawerPx = with(density) { width.toPx() }
                        // True from the first opening frame until the closing
                        // animation fully settles; flips only twice per toggle.
                        val drawerVisible by remember {
                            derivedStateOf { drawerProgress.value > 0.001f }
                        }
                        Box(Modifier.width(width).fillMaxHeight()
                            .background(if (themedTheme) Color.Transparent else MaterialTheme.colorScheme.background)
                            // Pink chat layer is transparent (root gradient shows
                            // through), so the always-composed drawer must not
                            // bleed through it: hide the drawer layer entirely
                            // once fully closed, and keep it under the chat card
                            // while animating so the card reveals it progressively
                            // instead of drawer text overlapping the chat.
                            .graphicsLayer {
                                alpha = if (themedTheme && drawerProgress.value <= 0.001f) 0f else 1f
                            }
                            .zIndex(if (!themedTheme && drawerOpen) 2f else 0f)) {
                            // Drawer paints its own opaque pink gradient+dots;
                            // it must not rely on the root background showing
                            // through, or chat content overlaps its text.
                            if (pinkTheme) AmorePinkBackground(Modifier.matchParentSize())
                            if (yujieTheme) AmoreYujieBackground(Modifier.matchParentSize())
                            val drawer = ThemeManager.config.navigation.child("drawer")
                            ThemeBackground(ThemeManager.config.page("sidebar"), Modifier.matchParentSize(),
                                drawer.color("bg", MaterialTheme.colorScheme.background))
                            CompositionLocalProvider(LocalContentColor provides drawer.color("fg", MaterialTheme.colorScheme.onBackground)) {
                                if(ThemeManager.config.operit.b("navigation_drawer_water_glass")&&android.os.Build.VERSION.SDK_INT>=33)
                                    OperitGlassLayer("water",Modifier.matchParentSize(),0f)
                                HistoryDrawer(vm,state,onSelect={drawerOpen=false},onSettings={tab=2;drawerOpen=false})
                            }
                        }
                        var drag by remember { mutableFloatStateOf(0f) }
                        var allowed by remember { mutableStateOf(false) }
                        val darkCanvas = MaterialTheme.colorScheme.background.luminance() < 0.5f
                        // 粉主题：聊天 Surface 必须透明，透出根部全屏粉渐变+波点，
                        // 否则不透明 background 色把主背景洗淡成近白、只剩状态栏一条粉。
                        val previewColor = when {
                            themedTheme -> Color.Transparent
                            darkCanvas -> Color(0xFF1E1E1E)
                            else -> Color(0xFFF5F5F5)
                        }
                        val previewLine = when {
                            yujieTheme -> AmoreYujie.dash
                            pinkTheme -> AmorePink.dash
                            darkCanvas -> Color(0xFF424242)
                            else -> Color(0xFFD9D9D9)
                        }
                        Surface(color=if(drawerOpen || themedTheme) previewColor else MaterialTheme.colorScheme.background,
                            shape=RoundedCornerShape(if(drawerOpen)38.dp else 0.dp),
                            modifier=Modifier.fillMaxSize()
                                .graphicsLayer {
                                    // Animate only the rendered layer; do not remeasure the
                                    // transcript or drawer on every animation frame.
                                    translationX = drawerPx * drawerProgress.value
                                }
                                .padding(top=if(drawerOpen)36.dp else 0.dp, bottom=if(drawerOpen)20.dp else 0.dp)
                                .then(if(drawerOpen) Modifier.border(0.5.dp, previewLine.copy(alpha=0.42f),
                                    RoundedCornerShape(38.dp)) else Modifier)
                                .pointerInput(drawerOpen) {
                                    detectHorizontalDragGestures(
                                        onDragStart={ allowed=drawerOpen||it.x<with(density){32.dp.toPx()};drag=0f },
                                        onDragEnd={if(allowed) { if(drag>with(density){80.dp.toPx()})drawerOpen=true; if(drag< -with(density){72.dp.toPx()})drawerOpen=false }},
                                        onHorizontalDrag={change,amount->if(allowed){drag+=amount;change.consume()}})
                                }) {
                            Box(Modifier.fillMaxSize()) {
                            val cfg = ThemeManager.config
                            val headerBackdrop = rememberOperitBackdrop()
                            val overlayHeader = cfg.operit.b("chat_header_overlay_mode") && cfg.operit.b("chat_header_transparent")
                            // Capture wallpaper and content, excluding the header itself.
                            // Both local glass controls sample this layer without recursion.
                            // Pink header is a solid white capsule: skip backdrop capture entirely.
                            Box(Modifier.fillMaxSize().then(if (themedTheme) Modifier else Modifier.operitCapture(headerBackdrop))) {
                            // While the drawer is open or animating, the shifted
                            // chat preview card must be opaque: paint the pink
                            // gradient+dots inside the card so drawer text
                            // cannot show through it. Fully closed, this layer
                            // is absent and the root full-screen gradient (incl.
                            // system-bar strips) shows through as before.
                            if (pinkTheme && drawerVisible)
                                AmorePinkBackground(Modifier.matchParentSize())
                            if (yujieTheme && drawerVisible)
                                AmoreYujieBackground(Modifier.matchParentSize())
                            ThemeBackground(cfg.page("chat"), Modifier.matchParentSize(), MaterialTheme.colorScheme.background,
                                cfg.assets.text("background"))
                            ThemeAmbient(Modifier.matchParentSize())
                            FestivalSplash(cfg, Modifier.matchParentSize())
                            Column(Modifier.fillMaxSize()) {
                                if (!overlayHeader) Spacer(Modifier.height(56.dp))
                                state.currentMarketTitle?.let { title ->
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Outlined.MenuBook, null, Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(tr("已注入：") + title, Modifier.weight(1f), fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        IconButton(onClick = vm::clearMarketContext, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Outlined.Close, tr("移除市场上下文"), Modifier.size(16.dp))
                                        }
                                    }
                                }
                                Transcript(vm,state,Modifier.weight(1f))
                                Composer(vm,state,onModels={models=true})
                            }
                            }
                            ChatHeader(state,backdrop=headerBackdrop,onHistory={drawerOpen=true},onNew=vm::newSession,
                                onMarket={tab=1}, onPersona={contextPage="persona"}, onWorldBook={contextPage="worldbook"},
                                onMute={vm.preferences { it.copy(muted=!it.muted) }})
                            // Pink scrim over the exposed chat preview: the
                            // preview reads as a dimmed card, not readable
                            // text competing with the drawer.
                            if(drawerOpen)Box(Modifier.fillMaxSize()
                                .then(when {
                                    pinkTheme -> Modifier.background(Color(0xFFFFDCE9).copy(alpha = 0.38f))
                                    yujieTheme -> Modifier.background(Color(0xFF140A1E).copy(alpha = 0.45f))
                                    else -> Modifier
                                })
                                .clickable { drawerOpen=false })
                            }
                        }
                    }
                    // 覆盖层（市场/设置 tab 与二级页）：盖住常驻聊天层并吞掉
                    // 空白处触摸，聊天组合不销毁。二级页优先于 tab 页。
                    when {
                        contextPage == "persona" -> OverlayPage { PersonaScreen(vm) { contextPage = "" } }
                        contextPage == "worldbook" -> OverlayPage { WorldBookScreen(vm) { contextPage = "" } }
                        models -> OverlayPage { ModelsUi(vm, state) { models = false } }
                        tab == 1 -> OverlayPage { MarketScreen(vm, state) { tab = 0 } }
                        tab == 2 -> OverlayPage { SettingsUi(vm, state, onClose = { tab = 0 }) }
                    }
                if (picker) ModelPicker(state, onDismiss = { picker = false }, onSelect = {
                    vm.selectModel(it); picker = false
                }, onManage = { picker = false; models = true })
                if (state.notice.isNotBlank()) {
                    AlertDialog(onDismissRequest = vm::dismissNotice, title = { Text(tr("提示")) },
                        text = { Text(state.notice) }, confirmButton = {
                            TextButton(onClick = vm::dismissNotice, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("知道了")) }
                        })
                } else state.importPreview?.let { preview ->
                    AlertDialog(onDismissRequest = vm::dismissImport, title = { Text(tr("确认导入聊天")) },
                        text = {
                            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("发现 ${preview.sessions.size} 段可导入对话，跳过 ${preview.duplicates} 段重复记录。")
                                Text(tr("确认后合并到本机，不覆盖现有对话。"))
                                preview.warnings.forEach { MutedNote(it) }
                                preview.sessions.take(30).forEach { Text("• ${it.title} · ${it.messages.size} 条消息") }
                                if (preview.sessions.size > 30) MutedNote("以及其他 ${preview.sessions.size - 30} 段对话")
                            }
                        }, confirmButton = {
                            TextButton(onClick = vm::commitImport, enabled = preview.sessions.isNotEmpty(),
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("确认合并导入")) }
                        }, dismissButton = {
                            TextButton(onClick = vm::dismissImport, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("取消")) }
                        })
                }
            }
            AmoreBottomTabs(tab) { selected ->
                tab = selected
                if (selected != 0) drawerOpen = false
            }
            }
            }
            openedMiniApp?.let { launch ->
                MiniAppActivity.open(LocalContext.current, launch)
                openedMiniApp = null
            }
            }
        }
        }
       }
      }
    }
}

/** 覆盖页容器：铺满内容区并吞掉空白处触摸，避免点穿到常驻聊天层。 */
@Composable
private fun OverlayPage(content: @Composable () -> Unit) {
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(Modifier.fillMaxSize()
        .clickable(interactionSource = interactions, indication = null) { }) {
        content()
    }
}

/**
 * 底部 3 tab 胶囊栏：会话 / 人设世界市场 / 设置。
 * 蜜桃：白粉底粉虚线边，选中主粉底白图标，未选粉图标；
 * 御姐：深色底金虚线边，选中酒红底奶白图标，未选金图标；
 * 其它主题：surface 底实线边，选中 primary 底。
 */
@Composable
private fun AmoreBottomTabs(tab: Int, onSelect: (Int) -> Unit) {
    val pink = amorePinkActive()
    val yujie = amoreYujieActive()
    val items = listOf(
        Triple(Icons.Outlined.ChatBubbleOutline, "会话", "bottom.tab.chat"),
        Triple(Icons.Outlined.Storefront, "人设世界市场", "bottom.tab.market"),
        Triple(Icons.Outlined.Settings, "设置", "bottom.tab.settings"),
    )
    val barBg = when {
        yujie -> AmoreYujie.card.copy(alpha = 0.92f)
        pink -> AmorePink.card.copy(alpha = 0.96f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    Row(
        Modifier.fillMaxWidth().testTag("bottom.tabs")
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(60.dp).clip(RoundedCornerShape(30.dp)).background(barBg)
            .then(when {
                yujie -> Modifier.amoreYujieDashed(30.dp)
                pink -> Modifier.amorePinkDashed(30.dp)
                else -> Modifier.border(0.65.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(30.dp))
            })
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, (icon, label, tag) ->
            val selected = tab == index
            val pillBg = when {
                !selected -> Color.Transparent
                yujie -> AmoreYujie.primary
                pink -> AmorePink.primary
                else -> MaterialTheme.colorScheme.primary
            }
            val fg = when {
                selected -> if (yujie) AmoreYujie.text else Color.White
                yujie -> AmoreYujie.gold
                pink -> AmorePink.accentText
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().testTag(tag)
                    .clip(RoundedCornerShape(26.dp)).background(pillBg)
                    .semantics { this.selected = selected; contentDescription = tr(label) }
                    .clickable(role = Role.Tab) { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = fg)
                Text(tr(label), fontSize = 11.sp, maxLines = 1,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = fg)
            }
        }
    }
}

@Composable
private fun ChatHeader(state: AppState, backdrop: OperitBackdrop,
                       onHistory: () -> Unit, onNew: () -> Unit,
                       onMarket: () -> Unit, onPersona: () -> Unit, onWorldBook: () -> Unit,
                       onMute: () -> Unit) {
    val config = ThemeManager.config
    val nav = config.navigation
    val iconStyle = config.icons
    val o = config.operit
    val title = o.s("custom_chat_title").trim()
    val color = nav.color("fg", MaterialTheme.colorScheme.onSurface)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tint = if (o.explicitBoolean("use_custom_app_bar_color") == true &&
        !o.b("toolbar_transparent") && !o.b("chat_header_transparent"))
        parseThemeColor(o.color("custom_app_bar_color")) ?: Color.Transparent else Color.Transparent
    val size = (iconStyle.number("size", 10f..32f) ?: 22f).coerceAtMost(24f)
    // Paint only the circle and shared capsule. This row has no background,
    // even when a previously saved theme opted into a custom toolbar color.
    Row(Modifier.testTag("chat.header").fillMaxWidth().height(56.dp)
        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        HeaderGlassSurface(backdrop, dark, tint, Modifier.size(44.dp).testTag("chat.header.menu.glass")) {
            HeaderGlassAction(tr("打开历史对话"), "chat.header.history", onClick = onHistory) {
                MenuLines(iconStyle.color("historyTint", iconStyle.color("tint", color)))
            }
        }
        if (o.enabled && title.isNotBlank()) Text(title, Modifier.weight(1f).padding(horizontal = 12.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = color,
            style = MaterialTheme.typography.titleMedium)
        else Spacer(Modifier.weight(1f))
        HeaderGlassSurface(backdrop, dark, tint, Modifier.size(width = 88.dp, height = 44.dp)
            .testTag("chat.header.actions.glass")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeaderGlassAction(tr(if (state.preferences.muted) "开启朗读" else "静音朗读"),
                    "chat.header.reader", onClick = onMute) {
                    Icon(if (state.preferences.muted) Icons.Outlined.VolumeOff else Icons.Filled.VolumeUp,
                        null, Modifier.size(size.dp), tint = iconStyle.color("tint", color))
                }
                var newMenu by remember { mutableStateOf(false) }
                Box {
                    HeaderGlassAction(tr("新建对话或打开市场"), "chat.header.new",
                        enabled = !state.loading && !state.generating, onClick = { newMenu = true }) {
                        NewConversationGlyph(iconStyle.color("tint", color), Modifier.size((size + 2f).dp))
                    }
                    AmoreDropdownMenu(newMenu, { newMenu = false }) {
                        AmorePinkMenuItem(tr("新建对话"), Icons.Outlined.AddComment, 0) { newMenu = false; onNew() }
                        AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("人设"), Icons.Outlined.Face, 1) { newMenu = false; onPersona() }
                        AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("世界书"), Icons.Outlined.MenuBook, 2) { newMenu = false; onWorldBook() }
                        AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("人设与世界书市场"), Icons.Outlined.Storefront, 3) { newMenu = false; onMarket() }
                    }
                }
            }
        }
    }
}

/** Two stacked width-varied lines from the iOS header button. */
@Composable
private fun MenuLines(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.width(17.dp).height(14.6.dp)) {
        val stroke = 1.65.dp.toPx()
        drawLine(color, Offset(0f, stroke / 2), Offset(size.width, stroke / 2), stroke, StrokeCap.Round)
        drawLine(color, Offset(0f, size.height - stroke / 2), Offset(9.dp.toPx(), size.height - stroke / 2), stroke, StrokeCap.Round)
    }
}

@Composable
private fun HistoryDrawer(vm: AmoreViewModel, state: AppState, onSelect: () -> Unit, onSettings: () -> Unit) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var rename by remember { mutableStateOf<ChatSession?>(null) }
    var name by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ChatSession?>(null) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setAvatar(uri)
    }
    val sessions = remember(state.sessions) {
        state.sessions.sortedWith(compareByDescending<ChatSession> { it.pinned }.thenByDescending { it.updatedAt })
    }
    val groups = remember(sessions) { sessions.groupBy { sessionGroup(it) } }
    val firstGroup = groups.keys.firstOrNull()
    val drawerDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val drawerPink = amorePinkActive()
    val drawerYujie = amoreYujieActive()
    val selectedColor = when {
        drawerYujie -> Color(0xFF4A1E33)
        drawerPink -> Color(0xFFFFE0EE)
        drawerDark -> Color(0xFF272E3F)
        else -> Color(0xFFE8F2FF)
    }
    Column(Modifier.fillMaxSize()) {
        // iOS search is a capsule button that pushes a full-screen search view,
        // not an always-focused text field inside the drawer.
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 22.dp, top = 4.dp)
            .height(44.dp).clip(RoundedCornerShape(50))
            .background(when {
                drawerYujie -> AmoreYujie.card.copy(alpha = 0.88f)
                drawerPink -> AmorePink.card.copy(alpha = 0.85f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            })
            .then(when {
                drawerYujie -> Modifier.amoreYujieDashed(22.dp)
                drawerPink -> Modifier.amorePinkDashed(22.dp)
                else -> Modifier.border(0.55.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), RoundedCornerShape(50))
            })
            .clickable { searchOpen = true }.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Search, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr("搜索对话内容…"), fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 10.dp, end = 18.dp, top = 2.dp, bottom = 6.dp)) {
            if (sessions.isEmpty()) item(key = "empty") {
                Text(tr("暂无历史对话"), Modifier.padding(start = 6.dp, top = 20.dp), fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            groups.forEach { (group, members) ->
                item(key = "group-$group") {
                    Row(Modifier.fillMaxWidth().heightIn(min = if (group == firstGroup) 34.dp else 28.dp)
                        .padding(top = if (group == firstGroup) 0.dp else 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(group), Modifier.weight(1f).padding(start = 8.dp), fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (group == firstGroup) IconButton(onClick = { managing = !managing },
                            modifier = Modifier.size(44.dp)) {
                            Icon(if (managing) Icons.Outlined.CheckCircle else Icons.Outlined.Tune,
                                tr(if (managing) "完成管理" else "管理对话"), Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                items(members, key = { it.id }) { session ->
                    var menu by remember { mutableStateOf(false) }
                    val active = session.id == state.currentSessionId
                    // Deliberately no SwipeToDismissBox/Surface wrapper: an unselected
                    // conversation must not paint any background layer at all. Delete
                    // remains available from the row's overflow menu.
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .then(if (active) Modifier.clip(RoundedCornerShape(16.dp)).background(selectedColor) else Modifier)
                            .combinedClickable(enabled = !state.generating, onClick = {
                                vm.selectSession(session.id)
                                if (!state.generating && vm.state.value.currentSessionId == session.id) onSelect()
                            }, onLongClick = { menu = true }).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (session.pinned) Icon(Icons.Filled.PushPin, "已置顶", Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary)
                            Text(session.title.ifBlank { tr("新对话") }, Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, fontSize = 17.sp,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                            if (active || managing) Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.size(44.dp)) {
                                    Icon(Icons.Outlined.MoreHoriz, tr("管理对话"), Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                AmoreDropdownMenu(menu, { menu = false }) {
                                    AmorePinkMenuItem(if (session.pinned) "取消置顶" else "置顶",
                                        Icons.Outlined.PushPin, 0) { menu = false; vm.pinSession(session.id) }
                                    AmorePinkMenuDivider()
                                    AmorePinkMenuItem(tr("重命名"), Icons.Outlined.Edit, 1) {
                                        menu = false; rename = session; name = session.title
                                    }
                                    AmorePinkMenuDivider()
                                    AmorePinkMenuItem(tr("删除"), Icons.Outlined.DeleteOutline, 2, danger = true) {
                                        menu = false; deleting = session
                                    }
                                }
                            }
                        }
                    }
                }
            }
        if (drawerYujie) AmoreYujieDashedLine(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        if (drawerPink) AmorePinkDashedLine(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 16.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp).clickable {
                runCatching { avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LocalAvatar(state.preferences.avatarPath, 32.dp)
                Text(state.account?.username ?: "访客", maxLines = 1, fontSize = 16.sp)
            }
            IconButton(onClick = onSettings, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.MoreHoriz, tr("打开设置"), Modifier.size(21.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (searchOpen) HistorySearchDialog(vm, state, onClose = { searchOpen = false },
        onSelect = { sessionId, messageId ->
            searchOpen = false
            vm.selectSearchResult(sessionId, messageId); onSelect()
        })
    rename?.let { target ->
        AlertDialog(onDismissRequest = { rename = null }, title = { Text(tr("重命名对话")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(tr("对话名称")) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameSession(target.id, name.trim()); rename = null },
                enabled = name.isNotBlank() && !state.generating) { Text(tr("保存")) } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(tr("取消")) } })
    }
    deleting?.let { target -> ConfirmAction(tr("删除这段对话？"), tr("本机记录与对应附件将被移除，无法撤销。"), tr("删除对话"),
        onDismiss = { deleting = null }, destructive = false) { vm.deleteSession(target.id); deleting = null } }
}

/**
 * Full-screen search view matching iOS HistorySearchView: match titles and message
 * bodies, show one nearest matching snippet per conversation and jump to that message.
 */
@Composable
private fun HistorySearchDialog(vm: AmoreViewModel, state: AppState, onClose: () -> Unit,
                                onSelect: (String, String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val results by produceState<List<Pair<ChatSession, ChatMessage>>>(emptyList(), state.sessions, query) {
        delay(160)
        value = withContext(Dispatchers.Default) {
            state.sessions.mapNotNull { session ->
                val match = session.messages.lastOrNull {
                    it.content.contains(query, true) || it.reasoning.contains(query, true)
                }
                if (session.title.contains(query, true) && match == null)
                    session to (session.messages.lastOrNull() ?: ChatMessage(role = "assistant"))
                else if (match != null) session to match else null
            }.sortedByDescending { it.second.createdAt }
        }
    }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Box(Modifier.fillMaxSize()) {
            if (amorePinkActive()) AmorePinkBackground(Modifier.fillMaxSize())
            if (amoreYujieActive()) AmoreYujieBackground(Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onClose, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.ArrowBack, tr("返回"))
                    }
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(0.55.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), RoundedCornerShape(50))
                        .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Outlined.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        BasicTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            decorationBox = { inner -> Box {
                                if (query.isEmpty()) Text(tr("搜索对话内容…"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                inner()
                            } })
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Close, tr("清空搜索"), Modifier.size(17.dp))
                        }
                    }
                }
                if (query.isBlank()) {
                    Text(tr("搜索会话标题和消息正文"), Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (results.isEmpty()) {
                    Text(tr("未找到匹配内容"), Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                    items(results, key = { it.first.id }) { (session, message) ->
                        Column(Modifier.fillMaxWidth().clickable {
                            focus.clearFocus(); onSelect(session.id, message.id)
                        }.padding(vertical = 10.dp).heightIn(min = 54.dp)) {
                            Text(session.title.ifBlank { tr("新对话") }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontSize = 16.sp)
                            if (message.content.isNotBlank()) {
                                Text(message.content.replace('\n', ' '), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
          }
        }
    }
}

private fun sessionGroup(session:ChatSession):String {
    if(session.pinned)return "置顶"
    val today=java.time.LocalDate.now()
    val date=java.time.Instant.ofEpochMilli(session.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val days=java.time.temporal.ChronoUnit.DAYS.between(date,today)
    return when { days<=0->"今天";days==1L->"昨天";days<=7->"7 天内";days<=30->"30 天内";else->"更早" }
}
