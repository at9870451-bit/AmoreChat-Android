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
import androidx.compose.animation.core.FastOutSlowInEasing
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
    // 通知/灵动岛效果默认开启：首次启动（加载完）请求通知权限，只问一次；
    // 用户在设置关掉通知模式后不再问。安卓无灵动岛，用高优先级悬浮通知。
    val notifContext = LocalContext.current
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(state.loading, state.preferences.notifications) {
        if (!state.loading && state.preferences.notifications &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            !AmoreNotifications.permitted(notifContext)) {
            val prefs = notifContext.getSharedPreferences("amore_notif", android.content.Context.MODE_PRIVATE)
            if (!prefs.getBoolean("asked", false)) {
                prefs.edit().putBoolean("asked", true).apply()
                notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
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
    // 底部 4 tab：0 会话 / 1 市场 / 2 小手机 / 3 设置。聊天层常驻组合，
    // 市场/小手机/设置只是覆盖层，切 tab 不销毁会话状态（草稿/滚动/抽屉都在）。
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var models by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    var contextPage by rememberSaveable { mutableStateOf("") }
    // 切 tab 时递增：各 tab 内部窗口（市场详情/搜索/上传、设置子页、
    // 小手机子页等）随 key 变化全部关闭重建，不残留盖住新 tab。
    var tabEpoch by rememberSaveable { mutableIntStateOf(0) }
    // 打开其他 tab 就关闭其他窗口并直接跳到该 tab：人设/世界书/模型
    // 覆盖层、模型选择、历史抽屉一律关掉，不再点会话 tab 还停在旧窗口。
    val selectTab = remember { { selected: Int ->
        if (selected != tab) tabEpoch++
        contextPage = ""
        models = false
        picker = false
        drawerOpen = false
        tab = selected
    } }
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    val density=LocalDensity.current
    val scope = rememberCoroutineScope()
    // 抽屉宽约 82% 屏宽，聊天卡右移后右侧露出约 18%。
    val width = minOf(360.dp, LocalConfiguration.current.screenWidthDp.dp * 0.82f)
    val drawerProgress = animateFloatAsState(
        targetValue = if (drawerOpen) 1f else 0f,
        animationSpec = tween(280, easing = FastOutSlowInEasing),
        label = "drawer",
    )
    val drawerPx = with(density) { width.toPx() }
    val drawerVisible by remember { derivedStateOf { drawerProgress.value > 0.001f } }
    var drawerDrag by remember { mutableFloatStateOf(0f) }
    // 设置 tab 的返回由 SettingsUi/IosSettingsSheet 自己处理（子页→首页→会话）；
    // 模型/人设/世界书覆盖层各有 BackHandler。这里只管市场 tab 与侧栏抽屉。
    BackHandler(enabled = tab == 1 || tab == 2 || (tab == 0 && !models && contextPage.isBlank() && drawerOpen)) {
        if (tab == 1 || tab == 2) selectTab(0) else drawerOpen = false
    }
    LaunchedEffect(drawerOpen,tab,models,contextPage) { if(drawerOpen||tab!=0||models||contextPage.isNotBlank()) { keyboard?.hide();focus.clearFocus() } }
    // 自主模式：切到聊天/小手机时检查到期生成；横幅点开深链跳小手机 tab。
    LaunchedEffect(tab) { if (tab == 0 || tab == 2) vm.checkAutonomous() }
    LaunchedEffect(state.phoneDeepLink?.nonce) {
        if (state.phoneDeepLink != null) selectTab(2)
    }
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
            amoreStyle()?.let { AmoreThemedBackground(it, Modifier.fillMaxSize()) }
            OperitStatusBarPaint(ThemeManager.config)
            var openedMiniApp by remember { mutableStateOf<MiniAppLaunch?>(null) }
            val miniLauncher = remember { { launch: MiniAppLaunch -> openedMiniApp = launch } }
            val onModels = remember { { models = true } }
            val onHistory = remember { { drawerOpen = true } }
            val onPersona = remember { { contextPage = "persona" } }
            val onWorldBook = remember { { contextPage = "worldbook" } }
            val onMute = remember(vm) { { if (!vm.state.value.preferences.muted) vm.stopRemoteSpeech(); vm.preferences { it.copy(muted = !it.muted) } } }
            val onNew = remember(vm) { { vm.newSession() } }
            CompositionLocalProvider(LocalMiniAppLauncher provides miniLauncher) {
            // 抽屉在底层（fix1 原抽屉：主题渐变波点背景、顶部搜索胶囊、
            // 会话列表、底部访客行），聊天整页（含底部 tab）右移+微缩成
            // 圆角卡盖在上面，右侧露出约 18%。动画每帧只改 graphicsLayer，
            // 不触发整页重组/重排。
            val drawerThemeStyle = amoreStyle()
            if (drawerVisible) Box(Modifier.fillMaxSize().zIndex(0f)
                .background(drawerThemeStyle?.sheetBackground
                    ?: MaterialTheme.colorScheme.background)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { drawerDrag = 0f },
                        onDragEnd = { if (drawerDrag < -with(density) { 72.dp.toPx() }) drawerOpen = false },
                        onHorizontalDrag = { change, amount -> drawerDrag += amount; change.consume() })
                }) {
                // fix1 原版抽屉背景层：主题渐变+波点/纹理（windowAligned=false，
                // 在抽屉层内起渐变），其上叠 sidebar 主题背景；主题生效时
                // ThemeBackground 直接返回不重画，非主题时由它画 sidebar。
                if (drawerThemeStyle != null) AmoreThemedBackground(drawerThemeStyle, Modifier.matchParentSize(), windowAligned = false)
                val drawer = ThemeManager.config.navigation.child("drawer")
                ThemeBackground(ThemeManager.config.page("sidebar"), Modifier.matchParentSize(),
                    drawer.color("bg", MaterialTheme.colorScheme.background))
                Box(Modifier.width(width).fillMaxHeight().safeDrawingPadding()) {
                    CompositionLocalProvider(LocalContentColor provides drawer.color("fg", MaterialTheme.colorScheme.onBackground)) {
                        if(ThemeManager.config.operit.b("navigation_drawer_water_glass")&&android.os.Build.VERSION.SDK_INT>=33)
                            OperitGlassLayer("water",Modifier.matchParentSize(),0f)
                        HistoryDrawer(vm,state,onSelect={drawerOpen=false},onSettings={selectTab(3)})
                    }
                }
            }
            Box(Modifier.fillMaxSize().zIndex(1f)
                .graphicsLayer {
                    val progress = drawerProgress.value
                    translationX = progress * drawerPx
                    scaleX = 1f - 0.02f * progress
                    scaleY = 1f - 0.045f * progress
                    shape = RoundedCornerShape(28.dp * progress)
                    clip = progress > 0.001f
                    shadowElevation = 14.dp.toPx() * progress
                }
                .background(drawerThemeStyle?.sheetBackground
                    ?: MaterialTheme.colorScheme.background)
                // fix59：抽屉打开时右侧聊天卡描边成卡，纯黑主题下不与抽屉糊成一片。
                .border(1.dp, Color.White.copy(alpha = 0.22f * drawerProgress.value),
                    RoundedCornerShape(28.dp * drawerProgress.value))) {
            drawerThemeStyle?.let { AmoreThemedBackground(it, Modifier.fillMaxSize(), windowAligned = false) }
            // fix40：农场全屏（横屏沉浸）时去掉根部安全区内边距并隐藏
            // 底部 tab，GL 占满整屏；退出农场自动恢复。
            val farmFullscreen = PeachFarmFullscreen.active
            Column(Modifier.fillMaxSize()
                .then(if (farmFullscreen) Modifier else Modifier.safeDrawingPadding())) {
            // imePadding 只加在内容区：键盘升起时输入栏贴键盘上沿，
            // 底部 tab 栏留在原位被键盘盖住，不被顶起。
            // 农场让 HUD 输入条自己消费 IME，不能把整张 GL 画面和投影一起挤高。
            Box(Modifier.weight(1f).fillMaxWidth()
                .then(if (farmFullscreen) Modifier else Modifier.imePadding())) {
                    // 聊天主页常驻组合：切到市场/设置 tab 时只被覆盖层盖住，
                    // 不销毁组合，会话草稿/滚动位置/抽屉状态全部保留。
                    val overlayOpen = tab != 0 || models || contextPage.isNotBlank()
                    Box(Modifier.fillMaxSize()
                        .graphicsLayer { alpha = if (overlayOpen) 0f else 1f }
                        .then(if (overlayOpen)
                            Modifier.clearAndSetSemantics { } else Modifier)) {
                        val themeStyle = amoreStyle()
                        val themedTheme = themeStyle != null
                        Surface(color = if (themedTheme) Color.Transparent
                                else MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(0.dp),
                            modifier = Modifier.fillMaxSize().zIndex(0f)) {
                            Box(Modifier.fillMaxSize()) {
                            val cfg = ThemeManager.config
                            val headerBackdrop = rememberOperitBackdrop()
                            val overlayHeader = cfg.operit.b("chat_header_overlay_mode") && cfg.operit.b("chat_header_transparent")
                            // Capture wallpaper and content, excluding the header itself.
                            // Both local glass controls sample this layer without recursion.
                            // Pink/yujie header is a solid capsule: skip backdrop capture.
                            Box(Modifier.fillMaxSize().then(if (themedTheme) Modifier else Modifier.operitCapture(headerBackdrop))) {
                            ThemeBackground(cfg.page("chat"), Modifier.matchParentSize(), MaterialTheme.colorScheme.background,
                                cfg.assets.text("background"))
                            ThemeAmbient(Modifier.matchParentSize(), themedEnabled = state.preferences.themeAmbient)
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
                                // 远程公告横幅（info 级）：可关闭，已读不重复；重要级走弹窗。
                                state.announcements.firstOrNull {
                                    it.level !in setOf("important", "warning", "error", "high", "urgent")
                                }?.let { announcement ->
                                    AnnouncementBanner(announcement) {
                                        vm.dismissAnnouncement(announcement.id)
                                    }
                                }
                                Transcript(vm,state,Modifier.weight(1f))
                                Composer(vm,state,onModels=onModels)
                            }
                            }
                            ChatHeader(muted=state.preferences.muted, loading=state.loading,
                                generating=state.generating, backdrop=headerBackdrop,onHistory=onHistory,
                                onNew=onNew, onPersona=onPersona,
                                onWorldBook=onWorldBook, onMute=onMute)
                            }
                        }
                    }
                    // 覆盖层（市场/设置 tab 与二级页）：盖住常驻聊天层并吞掉
                    // 空白处触摸，聊天组合不销毁。二级页优先于 tab 页。
                    key(tabEpoch) {
                    when {
                        contextPage == "persona" -> OverlayPage { PersonaScreen(vm) { contextPage = "" } }
                        contextPage == "worldbook" -> OverlayPage { WorldBookScreen(vm) { contextPage = "" } }
                        models -> OverlayPage { ModelsUi(vm, state) { models = false } }
                        tab == 1 -> OverlayPage { MarketScreen(vm, state, onClose = { selectTab(0) }, onOpenSettings = { selectTab(3) }) }
                        tab == 2 -> OverlayPage { PhoneScreen(vm, state, onOpenPersona = { contextPage = "persona" }) }
                        tab == 3 -> OverlayPage { SettingsUi(vm, state, onClose = { selectTab(0) }) }
                    }
                    }
                // 自主模式横幅：TA 刚生成了内容，点开进小手机对应页，12 秒自动收起。
                state.autonomousBanner?.let { banner ->
                    LaunchedEffect(banner.at) {
                        delay(12_000)
                        vm.dismissAutonomousBanner()
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shadowElevation = 8.dp,
                        modifier = Modifier.align(Alignment.TopCenter)
                            .padding(top = 52.dp, start = 16.dp, end = 16.dp)
                            .fillMaxWidth().zIndex(6f)
                            .clickable { vm.openAutonomousBanner() }
                            .testTag("autonomous.banner")) {
                        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(banner.text, fontSize = 15.sp,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Text(tr("点开去小手机看看"), fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            IconButton(onClick = { vm.dismissAutonomousBanner() }) {
                                Icon(Icons.Outlined.Close, tr("关闭"),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                }
                // AI 查小手机动画（请求卡/拿走/正在操作，照视频）。
                PhoneCheckOverlay(state, vm)
                if (picker) ModelPicker(state, onDismiss = { picker = false }, onSelect = {
                    vm.selectModel(it); picker = false
                }, onManage = { picker = false; models = true })
                // 远程公告弹窗（important/warning/error 级）：关闭记已读不重复。
                state.announcements.firstOrNull {
                    it.level in setOf("important", "warning", "error", "high", "urgent")
                }?.let { announcement ->
                    AnnouncementDialog(announcement) { vm.dismissAnnouncement(announcement.id) }
                }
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
            if (!farmFullscreen) AmoreBottomTabs(tab, selectTab)
            }
            }
            // 左缘 16dp 拖拽条：右滑开抽屉（只占最左缘，不挡顶栏菜单钮点按）。
            if (!drawerOpen && tab == 0 && !models && contextPage.isBlank()) Box(Modifier.align(Alignment.CenterStart).width(16.dp)
                .fillMaxHeight().zIndex(2f)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { drawerDrag = 0f },
                        onDragEnd = { if (drawerDrag > with(density) { 56.dp.toPx() }) drawerOpen = true },
                        onHorizontalDrag = { change, amount -> drawerDrag += amount; change.consume() })
                })
            // 露出的聊天卡：点按或左滑关闭抽屉，同时挡住聊天层触摸。
            if (drawerVisible) Box(Modifier.fillMaxSize().zIndex(2f)
                .padding(start = width)
                .semantics { contentDescription = tr("关闭历史对话") }
                .clickable { drawerOpen = false }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { drawerDrag = 0f },
                        onDragEnd = { if (drawerDrag < -with(density) { 56.dp.toPx() }) drawerOpen = false },
                        onHorizontalDrag = { change, amount -> drawerDrag += amount; change.consume() })
                })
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
 * 底部 4 tab 窄胶囊栏：会话 / 市场 / 小手机 / 设置，图标 + 小字。玻璃质感：
 * 半透明毛玻璃底+白高光描边+阴影，主题渐变从栏下透出，选中胶囊主色玻璃。
 * 保留原胶囊样式（主题底/虚线边/选中主色胶囊），宽度放宽到约 80% 屏宽、
 * 高 52dp 适配 4 个；图标 20dp、小字 10sp，选中胶囊收紧。
 * 蜜桃白粉底粉虚线边、选中主粉底白图标；御姐深色底金虚线边、选中酒红底
 * 奶白图标；其它主题 surface 底。入参只有 tab 与稳定回调，聊天流式/打字
 * 重组时可跳过本栏重组；切 tab 只换覆盖层，聊天层常驻不重建（见 AmoreApp）。
 */
@Composable
private fun AmoreBottomTabs(tab: Int, onSelect: (Int) -> Unit) {
    val style = amoreStyle()
    val items = remember {
        listOf(
            Triple(Icons.Outlined.ChatBubbleOutline, "会话", "bottom.tab.chat"),
            Triple(Icons.Outlined.Storefront, "市场", "bottom.tab.market"),
            Triple(Icons.Outlined.Smartphone, "小手机", "bottom.tab.phone"),
            Triple(Icons.Outlined.Settings, "设置", "bottom.tab.settings"),
        )
    }
    // tab 与主题异形解耦：任何主题完整胶囊，斜切/盾形/尖拱不再把图标切出框；
    // 玻璃底透出主题渐变，主题特色只留 tint 与边框（虚线/霓虹/双线）。
    val pillShape = RoundedCornerShape(percent = 50)
    Box(Modifier.fillMaxWidth().padding(vertical = 5.dp), contentAlignment = Alignment.Center) {
    Row(
        Modifier.fillMaxWidth(0.8f).testTag("bottom.tabs")
            .height(52.dp)
            .then(style?.let { Modifier.amoreGlass(it, 26.dp, AmoreShapeKind.ROUND, elevation = 8.dp) }
                ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 26.dp,
                    dark = MaterialTheme.colorScheme.background.luminance() < 0.5f, elevation = 8.dp))
            .then(style?.let { Modifier.amoreThemedDashed(it, 26.dp, AmoreShapeKind.ROUND) }
                ?: Modifier.border(0.65.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(26.dp)))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, (icon, label, tag) ->
            val selected = tab == index
            val pillBg = when {
                !selected -> Color.Transparent
                style != null -> style.primary
                else -> MaterialTheme.colorScheme.primary
            }
            val fg = when {
                selected -> style?.selectedFg ?: Color.White
                style?.category == "amore-deepseek" -> Color(0xFFC7D4FF)
                style != null -> style.accentText
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp).testTag(tag)
                    .then(if (selected) Modifier.amoreGlass(pillBg, 23.dp,
                        dark = style?.dark ?: false, shape = pillShape, elevation = 3.dp)
                        else Modifier.clip(pillShape))
                    .semantics { this.selected = selected; contentDescription = tr(label) }
                    .clickable(role = Role.Tab) { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
                Text(tr(label), fontSize = 10.sp, lineHeight = 12.sp, color = fg, maxLines = 1)
            }
        }
    }
    }
}

@Composable
private fun ChatHeader(muted: Boolean, loading: Boolean, generating: Boolean, backdrop: OperitBackdrop,
                       onHistory: () -> Unit, onNew: () -> Unit,
                       onPersona: () -> Unit, onWorldBook: () -> Unit,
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
                HeaderGlassAction(tr(if (muted) "开启朗读" else "静音朗读"),
                    "chat.header.reader", onClick = onMute) {
                    Icon(if (muted) Icons.Outlined.VolumeOff else Icons.Filled.VolumeUp,
                        null, Modifier.size(size.dp), tint = iconStyle.color("tint", color))
                }
                var newMenu by remember { mutableStateOf(false) }
                Box {
                    HeaderGlassAction(tr("新建对话"), "chat.header.new",
                        enabled = !loading && !generating, onClick = { newMenu = true }) {
                        NewConversationGlyph(iconStyle.color("tint", color), Modifier.size((size + 2f).dp))
                    }
                    AmoreDropdownMenu(newMenu, { newMenu = false }) {
                        AmorePinkMenuItem(tr("新建对话"), Icons.Outlined.AddComment, 0) { newMenu = false; onNew() }
                        AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("人设"), Icons.Outlined.Face, 1) { newMenu = false; onPersona() }
                        AmorePinkMenuDivider()
                        AmorePinkMenuItem(tr("世界书"), Icons.Outlined.MenuBook, 2) { newMenu = false; onWorldBook() }
                        // 市场入口只在底部 tab，聊天页右上不再放市场。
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
    val groups = remember(sessions) {
        val today = java.time.LocalDate.now()
        val zone = java.time.ZoneId.systemDefault()
        sessions.groupBy { sessionGroup(it, today, zone) }
    }
    val firstGroup = groups.keys.firstOrNull()
    val drawerDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val drawerStyle = amoreStyle()
    val selectedColor = drawerStyle?.selectedRow
        ?: if (drawerDark) Color(0xFF272E3F) else Color(0xFFE8F2FF)
    Column(Modifier.fillMaxSize()) {
        // iOS search is a capsule button that pushes a full-screen search view,
        // not an always-focused text field inside the drawer.
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 22.dp, top = 4.dp)
            .height(44.dp).clip(RoundedCornerShape(50))
            .background(drawerStyle?.let { it.card.copy(alpha = it.searchCardAlpha) }
                ?: MaterialTheme.colorScheme.surfaceVariant)
            .then(drawerStyle?.let { Modifier.amoreThemedDashed(it, 22.dp) }
                ?: Modifier.border(0.55.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f), RoundedCornerShape(50)))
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
                items(members, key = { it.id }, contentType = { "history" }) { session ->
                    val generating = state.generating
                    val onOpen = remember(session.id, generating) { {
                        vm.selectSession(session.id)
                        if (!generating && vm.state.value.currentSessionId == session.id) onSelect()
                    } }
                    val onPin = remember(session.id) { { vm.pinSession(session.id) } }
                    val onRename = remember(session) { { rename = session; name = session.title } }
                    val onDelete = remember(session) { { deleting = session } }
                    HistoryRow(session, active = session.id == state.currentSessionId,
                        generating = generating, managing = managing,
                        selectedColor = selectedColor,
                        onOpen = onOpen, onPin = onPin, onRename = onRename, onDelete = onDelete)
                }
            }
        }
        if (drawerStyle != null) AmoreThemedDashedLine(drawerStyle, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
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

/** One drawer row with narrow params: unchanged rows skip recomposition
 *  while the drawer is open over a streaming reply. */
@Composable
private fun HistoryRow(session: ChatSession, active: Boolean, generating: Boolean,
                       managing: Boolean, selectedColor: Color,
                       onOpen: () -> Unit, onPin: () -> Unit,
                       onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // Deliberately no SwipeToDismissBox/Surface wrapper: an unselected
    // conversation must not paint any background layer at all. Delete
    // remains available from the row's overflow menu.
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (active) Modifier.clip(RoundedCornerShape(16.dp)).background(selectedColor) else Modifier)
            .combinedClickable(enabled = !generating, onClick = onOpen,
                onLongClick = { menu = true }).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (session.pinned) Icon(Icons.Filled.PushPin, "已置顶", Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.primary)
        Text(session.title.ifBlank { tr("新对话") }, Modifier.weight(1f), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 17.sp,
            color = if (active) (if (selectedColor.luminance() < 0.5f) Color.White else MaterialTheme.colorScheme.primary) else MaterialTheme.colorScheme.onSurface)
        if (active || managing) Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.MoreHoriz, tr("管理对话"), Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AmoreDropdownMenu(menu, { menu = false }) {
                AmorePinkMenuItem(if (session.pinned) "取消置顶" else "置顶",
                    Icons.Outlined.PushPin, 0) { menu = false; onPin() }
                AmorePinkMenuDivider()
                AmorePinkMenuItem(tr("重命名"), Icons.Outlined.Edit, 1) { menu = false; onRename() }
                AmorePinkMenuDivider()
                AmorePinkMenuItem(tr("删除"), Icons.Outlined.DeleteOutline, 2, danger = true) {
                    menu = false; onDelete()
                }
            }
        }
    }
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
            // fix39：历史搜索下沉 C++，失败回退原扫描。
            AmoreCoreJson.historySearch(query, state.sessions)?.map { (si, mi) ->
                val session = state.sessions[si]
                session to if (mi >= 0) session.messages[mi]
                           else ChatMessage(role = "assistant")
            } ?: state.sessions.mapNotNull { session ->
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
            amoreStyle()?.let { AmoreThemedBackground(it, Modifier.fillMaxSize()) }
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

private fun sessionGroup(session:ChatSession, today:java.time.LocalDate, zone:java.time.ZoneId):String {
    if(session.pinned)return "置顶"
    val date=java.time.Instant.ofEpochMilli(session.updatedAt).atZone(zone).toLocalDate()
    val days=java.time.temporal.ChronoUnit.DAYS.between(date,today)
    return when { days<=0->"今天";days==1L->"昨天";days<=7->"7 天内";days<=30->"30 天内";else->"更早" }
}
