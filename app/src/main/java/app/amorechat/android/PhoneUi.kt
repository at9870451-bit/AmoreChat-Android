@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.amorechat.android

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 小手机 tab（原「手机」）：锁屏（壁纸主图+大时钟+我的/TA 切换+专属空间
 * 胶囊，上滑/轻点解锁）→ 桌面（主题壁纸、时钟小组件+像素小人、玻璃图标
 * 网格、底部玻璃 dock）。
 * 内置图标：日记/待办/专属空间（我的）或 TA日记/TA动态，及任务/钱包/
 * 收藏/小号分身/人设广场/番茄钟/记忆墙/营养小票/音乐真页面（本地可交互）。
 * 「让AI改」：内置提示词+当前模型生成结构化 JSON，桌面新增假 app 图标
 * 与本机页面（微信=仿聊天列表、天气/日期/笔记/通用），本地持久化，
 * 长按删除。配色走主题 token，图标/卡片/dock 全玻璃质感。
 */

internal data class PhoneEntry(val id: String = newId(), val text: String, val at: Long = System.currentTimeMillis(),
                              val done: Boolean = false)

internal class PhoneStore(context: Context) {
    private val prefs = context.getSharedPreferences("amore_phone", Context.MODE_PRIVATE)

    fun load(key: String): List<PhoneEntry>? {
        val raw = prefs.getString(key, null) ?: return null
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                PhoneEntry(o.optString("id").ifBlank { newId() }, o.optString("text"),
                    o.optLong("at", System.currentTimeMillis()), o.optBoolean("done"))
            }.filter { it.text.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun save(key: String, entries: List<PhoneEntry>) {
        val array = JSONArray(entries.map { e ->
            JSONObject().put("id", e.id).put("text", e.text).put("at", e.at).put("done", e.done)
        })
        prefs.edit().putString(key, array.toString()).apply()
    }

    fun loadAiApps(owner: String): List<MiniPhoneApp> {
        val raw = prefs.getString("ai_apps_$owner", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                array.optJSONObject(i)?.let { MiniPhoneApp.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun saveAiApps(owner: String, apps: List<MiniPhoneApp>) {
        prefs.edit().putString("ai_apps_$owner",
            JSONArray(apps.map { it.toJson() }).toString()).apply()
    }

    fun note(appId: String): String = prefs.getString("ai_note_$appId", "") ?: ""
    fun saveNote(appId: String, text: String) {
        prefs.edit().putString("ai_note_$appId", text).apply()
    }
}

/** 桌面内置图标定义：route 决定点开哪页。 */
private data class DeskIcon(val route: String, val label: String, val icon: ImageVector)

private fun miniPhoneIcon(key: String): ImageVector = when (key) {
    "wechat", "chat" -> Icons.Outlined.ChatBubbleOutline
    "weather", "sun" -> Icons.Outlined.WbSunny
    "cloud" -> Icons.Outlined.Cloud
    "calendar", "date" -> Icons.Outlined.CalendarMonth
    "note" -> Icons.Outlined.StickyNote2
    "photo" -> Icons.Outlined.PhotoLibrary
    "camera" -> Icons.Outlined.PhotoCamera
    "music" -> Icons.Outlined.MusicNote
    "map" -> Icons.Outlined.Map
    "shop" -> Icons.Outlined.ShoppingBag
    "wallet" -> Icons.Outlined.AccountBalanceWallet
    "heart" -> Icons.Outlined.FavoriteBorder
    "star" -> Icons.Outlined.StarBorder
    "clock" -> Icons.Outlined.Schedule
    "book" -> Icons.Outlined.MenuBook
    "game" -> Icons.Outlined.SportsEsports
    "mail" -> Icons.Outlined.MailOutline
    "phone" -> Icons.Outlined.Phone
    "settings" -> Icons.Outlined.Settings
    else -> Icons.Outlined.Apps
}

@Composable
internal fun PhoneScreen(vm: AmoreViewModel, state: AppState, onOpenPersona: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { PhoneStore(context.applicationContext) }
    val library = remember(state.preferences.contextJson) {
        ContextLibrary.decode(state.preferences.contextJson)
    }
    // 自主模式横幅深链可指定看哪个人设的小手机（不改当前选中人设）。
    var phonePersonaId by rememberSaveable { mutableStateOf("") }
    val persona = library.personas.firstOrNull { it.id == phonePersonaId }
        ?: library.selectedPersona
    val style = amoreStyle()
    var mine by rememberSaveable { mutableStateOf(true) }
    var unlockedMine by rememberSaveable { mutableStateOf(false) }
    var unlockedTa by rememberSaveable(persona?.id) { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf(false) }
    var route by rememberSaveable { mutableStateOf("home") }
    val unlocked = if (mine) unlockedMine else unlockedTa
    val scope = rememberCoroutineScope()
    val ownerKey = if (mine) "mine" else "ta_${persona?.id ?: "none"}"

    var diary by remember { mutableStateOf(store.load("mine_diary") ?: emptyList()) }
    var todos by remember { mutableStateOf(store.load("mine_todo") ?: emptyList()) }
    var space by remember { mutableStateOf(store.load("mine_space") ?: emptyList()) }
    // TA日记/动态只显示真 AI 生成并存本机的内容，不再本地模板种子充数。
    var taDiary by remember(persona?.id) {
        mutableStateOf(persona?.let { store.load("ta_${it.id}_diary") } ?: emptyList())
    }
    var taFeed by remember(persona?.id) {
        mutableStateOf(persona?.let { store.load("ta_${it.id}_feed") } ?: emptyList())
    }
    var aiApps by remember(ownerKey) { mutableStateOf(store.loadAiApps(ownerKey)) }
    var deepLinkContact by rememberSaveable { mutableStateOf("") }
    var reloadKey by rememberSaveable { mutableLongStateOf(0L) }
    // 自主模式横幅点开：切到 TA 小手机对应页，并从本机重读刚生成的内容。
    val deepLink = state.phoneDeepLink
    LaunchedEffect(deepLink?.nonce) {
        if (deepLink != null) {
            if (deepLink.personaId.isNotBlank()) phonePersonaId = deepLink.personaId
            mine = deepLink.mine
            if (deepLink.mine) unlockedMine = true else unlockedTa = true
            deepLinkContact = deepLink.contact.orEmpty()
            reloadKey = deepLink.nonce
            val target = library.personas.firstOrNull { it.id == deepLink.personaId }
                ?: persona
            target?.let { p ->
                taDiary = store.load("ta_${p.id}_diary") ?: emptyList()
                taFeed = store.load("ta_${p.id}_feed") ?: emptyList()
            }
            aiApps = store.loadAiApps(
                if (deepLink.mine) "mine" else "ta_${target?.id ?: "none"}")
            route = deepLink.route
            vm.clearPhoneDeepLink()
        }
    }
    var showAiEdit by remember { mutableStateOf(false) }
    // 打开 TA 小手机要 TA 同意：弹窗申请，AI 判断，拒绝不进。
    var taConsentAsking by remember { mutableStateOf(false) }
    var taConsentBusy by remember { mutableStateOf(false) }
    var taConsentReply by remember { mutableStateOf("") }
    var taConsented by rememberSaveable(persona?.id) { mutableStateOf(false) }
    var taConsentGeneration by remember { mutableIntStateOf(0) }
    LaunchedEffect(persona?.id) {
        taConsentGeneration++
        taConsentAsking = false; taConsentBusy = false; taConsentReply = ""
    }
    fun askTaConsent(thenUnlock: Boolean) {
        if (taConsentBusy) return
        taConsentAsking = true; taConsentBusy = true; taConsentReply = ""
        val askedId = persona?.id
        val generation = ++taConsentGeneration
        scope.launch {
            val (agree, reply) = vm.taPhoneConsent(persona)
            if (generation != taConsentGeneration) return@launch
            taConsentBusy = false
            taConsentReply = reply
            if (agree) {
                taConsented = true
                mine = false; route = "home"
                vm.maybeRequestPhoneCheck(persona)
                if (thenUnlock) { unlockedTa = true }
                // 同意后短暂展示 TA 的话再关弹窗进桌面/锁屏。
                delay(900)
                if (generation == taConsentGeneration) {
                    taConsentAsking = false; taConsentReply = "" }
            }
            // 拒绝：留在弹窗看 TA 的话，点「知道了」关，不进 TA 小手机。
        }
    }
    var deleteTarget by remember { mutableStateOf<MiniPhoneApp?>(null) }

    fun unlock(toSpace: Boolean = false) {
        if (!mine && !taConsented && !unlockedTa) { askTaConsent(thenUnlock = true); return }
        if (toSpace) route = "space"
        if (unlocked || unlocking) return
        val wasMine = mine
        unlocking = true
        scope.launch {
            delay(330)
            if (wasMine) unlockedMine = true else unlockedTa = true
            unlocking = false
        }
    }
    val unlockProgress by animateFloatAsState(
        targetValue = if (unlocking) 1f else 0f,
        animationSpec = tween(330, easing = FastOutSlowInEasing), label = "phoneUnlock")

    BackHandler(enabled = unlocked && route != "home") { route = "home" }

    Box(Modifier.fillMaxSize().testTag("phone.screen")) {
        // 桌面壁纸：主题主图半透明铺底，玻璃图标下透出。
        style?.let {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                AmoreSticker(it.heroRes, stickerWidth(it.heroRes, 320.dp, 420.dp),
                    Modifier.alpha(if (it.dark) 0.30f else 0.42f).offset(x = 40.dp, y = 30.dp))
            }
        }
        Column(Modifier.fillMaxSize()) {
            // 子页（小手机 app）全屏：不显示顶部切换栏，内容占满全面屏。
            if (!unlocked || route == "home")
                PhoneOwnerSwitch(mine = mine, style = style, onSelect = {
                    if (it) { mine = true; route = "home"; taConsented = false; unlockedTa = false }
                    else if (!mine) { route = "home" }
                    else askTaConsent(thenUnlock = false)
                })
            if (!unlocked) {
                PhoneLockScreen(mine = mine, personaName = persona?.name.orEmpty(), style = style,
                    progress = unlockProgress,
                    onUnlock = { unlock() }, onOpenSpace = { unlock(toSpace = true) })
            } else if (route == "home") {
                PhoneDesktop(
                    vm = vm, mine = mine, personaName = persona?.name.orEmpty(), style = style,
                    aiApps = aiApps,
                    onOpen = { route = it },
                    onAiEdit = { showAiEdit = true },
                    onDeleteAiApp = { deleteTarget = it },
                    onLock = { if (mine) unlockedMine = false else { unlockedTa = false; taConsented = false }; route = "home" })
            } else if (route == "peachFarm") {
                // 蜜桃农场原生全屏游戏页（无子页顶栏/边距，GL 占满）。
                PeachFarmPage(vm = vm, state = state, persona = persona, style = style,
                    onBack = { route = "home" })
            } else {
                PhoneSubPage(
                    vm = vm, route = route, mine = mine, persona = persona, personas = library.personas, style = style,
                    reloadKey = reloadKey, initialContact = deepLinkContact,
                    diary = diary, todos = todos, space = space,
                    taDiary = taDiary, taFeed = taFeed, aiApps = aiApps, store = store,
                    onBack = { route = "home" }, onOpenPersona = onOpenPersona,
                    onSaveDiary = { diary = it; store.save("mine_diary", it) },
                    onSaveTodos = { todos = it; store.save("mine_todo", it) },
                    onSaveSpace = { space = it; store.save("mine_space", it) },
                    onSaveTaDiary = { taDiary = it; persona?.let { p -> store.save("ta_${p.id}_diary", it) } },
                    onSaveTaFeed = { taFeed = it; persona?.let { p -> store.save("ta_${p.id}_feed", it) } })
            }
        }
    }

    if (taConsentAsking) {
        val taName = persona?.name?.ifBlank { "TA" } ?: "TA"
        AlertDialog(
            onDismissRequest = { if (!taConsentBusy) { taConsentAsking = false; taConsentReply = "" } },
            title = { Text(tr("打开 TA 的小手机")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (taConsentBusy) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("正在问「$taName」同不同意你看 TA 的小手机…")
                        }
                    } else if (taConsentReply.isNotBlank()) {
                        Text("「$taName」说：$taConsentReply")
                    } else Text("要先得到「$taName」的同意才能打开 TA 的小手机。")
                }
            },
            confirmButton = {
                if (!taConsentBusy && taConsentReply.isNotBlank())
                    TextButton(onClick = { taConsentAsking = false; taConsentReply = "" }) {
                        Text(tr("知道了"))
                    }
            },
            dismissButton = {
                if (!taConsentBusy)
                    TextButton(onClick = { taConsentAsking = false; taConsentReply = "" }) {
                        Text(tr("取消"))
                    }
            })
    }
    if (showAiEdit) AiPhoneEditDialog(
        vm = vm, style = style,
        onDismiss = { showAiEdit = false },
        onApps = { apps ->
            // 同名替换、其余追加，桌面立刻出现新图标。
            val merged = aiApps.filterNot { old -> apps.any { it.name == old.name } } + apps
            aiApps = merged
            store.saveAiApps(ownerKey, merged)
            showAiEdit = false
            route = "home"
        })
    deleteTarget?.let { target ->
        AlertDialog(onDismissRequest = { deleteTarget = null },
            title = { Text(tr("删除这个应用？")) },
            text = { Text("「${target.name}」会从小手机桌面移除，本机页面数据一并删除。") },
            confirmButton = {
                TextButton(onClick = {
                    aiApps = aiApps.filterNot { it.id == target.id }
                    store.saveAiApps(ownerKey, aiApps)
                    store.saveNote(target.id, "")
                    deleteTarget = null
                }) { Text(tr("删除"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(tr("取消")) }
            })
    }
}

@Composable
private fun PhoneClockText(): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    return remember(now / 60_000) {
        SimpleDateFormat("M月d日 EEEE · HH:mm", Locale.CHINA).format(Date(now))
    }
}

/** 顶部「我的小手机 / TA的小手机」玻璃切换胶囊。 */
@Composable
private fun PhoneOwnerSwitch(mine: Boolean, style: AmoreStyle?, onSelect: (Boolean) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.fillMaxWidth(0.76f).height(44.dp)
                .then(style?.let { Modifier.amoreGlass(it, 22.dp, AmoreShapeKind.ROUND) }
                    ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 22.dp))
                .padding(4.dp).testTag("phone.owner.switch"),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(true to tr("我的小手机"), false to tr("TA的小手机")).forEach { (isMine, label) ->
                val selected = mine == isMine
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(percent = 50))
                        .background(if (selected) style?.primary ?: MaterialTheme.colorScheme.primary
                                    else Color.Transparent)
                        .clickable { onSelect(isMine) }
                        .testTag(if (isMine) "phone.owner.mine" else "phone.owner.ta"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (selected) {
                        Icon(Icons.Outlined.Check, null, Modifier.size(16.dp),
                            tint = style?.selectedFg ?: Color.White)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = if (selected) style?.selectedFg ?: Color.White
                                else style?.accentText ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 锁屏：大时钟 + 日期，专属空间玻璃胶囊，上滑/轻点解锁。 */
@Composable
private fun PhoneLockScreen(mine: Boolean, personaName: String, style: AmoreStyle?,
                            progress: Float, onUnlock: () -> Unit, onOpenSpace: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val time = remember(now / 1000) { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(now)) }
    val seconds = remember(now / 1000) { SimpleDateFormat("ss", Locale.CHINA).format(Date(now)) }
    val date = remember(now / 60_000) { SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(now)) }
    val density = LocalDensity.current
    var dragY by remember { mutableFloatStateOf(0f) }
    val bounce = rememberInfiniteTransition(label = "phoneHint")
    val hintOffset by bounce.animateFloat(0f, -8f,
        infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "phoneHintY")
    val textColor = style?.text ?: MaterialTheme.colorScheme.onBackground
    val mutedColor = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        Modifier.fillMaxSize().testTag("phone.lock")
            .graphicsLayer { alpha = 1f - progress; translationY = -progress * 140f }
            .pointerInput(Unit) { detectTapGestures(onTap = { onUnlock() }) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragY = 0f },
                    onDragEnd = { if (dragY < -with(density) { 64.dp.toPx() }) onUnlock() },
                    onVerticalDrag = { change, amount -> dragY += amount; change.consume() })
            }
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(46.dp))
        Text(date, fontSize = 17.sp, color = mutedColor, fontFamily = style?.visual?.titleFont)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(time, fontSize = 76.sp, fontWeight = FontWeight.Light, color = textColor,
                fontFamily = style?.visual?.titleFont)
            Text(":$seconds", fontSize = 24.sp, color = mutedColor,
                modifier = Modifier.padding(bottom = 14.dp, start = 4.dp))
        }
        Text(if (mine) tr("我的小手机") else personaName.takeIf { it.isNotBlank() }?.let { "$it 的小手机" } ?: tr("TA的小手机"),
            fontSize = 15.sp, color = mutedColor)
        Spacer(Modifier.height(28.dp))
        Row(
            Modifier.then(style?.let { Modifier.amoreGlass(it, 24.dp, AmoreShapeKind.ROUND) }
                    ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 24.dp))
                .clickable { onOpenSpace() }
                .padding(horizontal = 20.dp, vertical = 12.dp).testTag("phone.space.pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(19.dp),
                tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Text(if (mine) tr("我的专属空间") else tr("TA的专属空间"),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = textColor)
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = mutedColor)
        }
        Spacer(Modifier.weight(1f))
        Icon(Icons.Outlined.KeyboardArrowUp, null,
            Modifier.size(30.dp).graphicsLayer { translationY = hintOffset },
            tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
        Text(tr("上滑或轻点解锁"), fontSize = 14.sp, color = mutedColor)
        Spacer(Modifier.height(26.dp))
        Box(Modifier.width(134.dp).height(5.dp).clip(RoundedCornerShape(percent = 50))
            .background(mutedColor.copy(alpha = 0.55f)))
        Spacer(Modifier.height(14.dp))
    }
}

/** 小手机桌面：标题行 + 时钟/音乐玻璃小组件 + 图标网格 + 底部玻璃 dock。 */
@Composable
private fun PhoneDesktop(vm: AmoreViewModel, mine: Boolean, personaName: String,
                         style: AmoreStyle?, aiApps: List<MiniPhoneApp>,
                         onOpen: (String) -> Unit, onAiEdit: () -> Unit,
                         onDeleteAiApp: (MiniPhoneApp) -> Unit, onLock: () -> Unit) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val enter by animateFloatAsState(if (entered) 1f else 0f,
        tween(360, easing = FastOutSlowInEasing), label = "phoneEnter")
    val builtins = if (mine) listOf(
        DeskIcon("diary", "日记", Icons.Outlined.MenuBook),
        DeskIcon("todo", "待办", Icons.Outlined.CheckCircleOutline),
        DeskIcon("space", "专属空间", Icons.Outlined.FavoriteBorder),
        DeskIcon("task", "任务", Icons.Outlined.AssignmentTurnedIn),
        DeskIcon("wallet", "钱包", Icons.Outlined.AccountBalanceWallet),
        DeskIcon("favorite", "收藏", Icons.Outlined.BookmarkBorder),
        DeskIcon("clone", "小号分身", Icons.Outlined.PeopleOutline),
        DeskIcon("plaza", "人设广场", Icons.Outlined.Storefront),
        DeskIcon("tomato", "番茄钟", Icons.Outlined.Timer),
        DeskIcon("memory", "记忆墙", Icons.Outlined.CollectionsBookmark),
        DeskIcon("receipt", "营养小票", Icons.Outlined.ReceiptLong),
        DeskIcon("music", "音乐", Icons.Outlined.LibraryMusic),
        DeskIcon("peachFarm", "蜜桃农场", Icons.Outlined.WbSunny),
    ) else listOf(
        DeskIcon("taDiary", "TA日记", Icons.Outlined.MenuBook),
        DeskIcon("taFeed", "TA动态", Icons.Outlined.AutoAwesome),
        DeskIcon("space", "专属空间", Icons.Outlined.FavoriteBorder),
        DeskIcon("task", "任务", Icons.Outlined.AssignmentTurnedIn),
        DeskIcon("wallet", "钱包", Icons.Outlined.AccountBalanceWallet),
        DeskIcon("favorite", "收藏", Icons.Outlined.BookmarkBorder),
        DeskIcon("clone", "小号分身", Icons.Outlined.PeopleOutline),
        DeskIcon("plaza", "人设广场", Icons.Outlined.Storefront),
        DeskIcon("tomato", "番茄钟", Icons.Outlined.Timer),
        DeskIcon("memory", "记忆墙", Icons.Outlined.CollectionsBookmark),
        DeskIcon("receipt", "营养小票", Icons.Outlined.ReceiptLong),
        DeskIcon("music", "音乐", Icons.Outlined.LibraryMusic),
        DeskIcon("peachFarm", "蜜桃农场", Icons.Outlined.WbSunny),
    )
    val widgetApps = aiApps.filter { it.layout == "widget" }
    val iconApps = aiApps.filter { it.layout != "widget" }

    Column(Modifier.fillMaxSize()
        .graphicsLayer { alpha = enter; translationY = (1f - enter) * 36f }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (mine) tr("我的小手机")
                     else personaName.takeIf { it.isNotBlank() }?.let { "$it 的小手机" } ?: tr("TA的小手机"),
                    fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    fontFamily = style?.visual?.titleFont,
                    color = style?.text ?: MaterialTheme.colorScheme.onBackground)
                Text(PhoneClockText(), fontSize = 13.sp,
                    color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 让AI改入口：玻璃胶囊
            Row(Modifier.then(style?.let { Modifier.amoreGlass(it, 20.dp, AmoreShapeKind.ROUND) }
                    ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 20.dp))
                    .clickable { onAiEdit() }
                    .padding(horizontal = 14.dp, vertical = 9.dp).testTag("phone.ai.edit"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(17.dp),
                    tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                Text(tr("让AI改"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = onLock, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.Lock, tr("锁屏"),
                    tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ClockWidget(vm, style)
            widgetApps.forEach { app ->
                AiWidgetCard(app, style, onClick = { onOpen("ai:${app.id}") },
                    onLongClick = { onDeleteAiApp(app) })
            }
            // 玻璃图标网格：内置 + AI 应用，4 列
            val cells = ArrayList<@Composable (Modifier) -> Unit>()
            for ((index, desk) in builtins.withIndex()) {
                cells.add { mod: Modifier -> DeskIconCell(desk.label, desk.icon, index, style, mod) { onOpen(desk.route) } }
            }
            for ((index, app) in iconApps.withIndex()) {
                cells.add { mod: Modifier ->
                    DeskIconCell(app.name, miniPhoneIcon(app.icon), builtins.size + index, style, mod,
                        onLongClick = { onDeleteAiApp(app) }) { onOpen("ai:${app.id}") }
                }
            }
            cells.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { cell -> cell(Modifier.weight(1f)) }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (aiApps.isEmpty()) Text(tr("点右上角「让AI改」，让 AI 给小手机添个微信、天气或笔记。长按 AI 应用可删除。"),
                fontSize = 13.sp, textAlign = TextAlign.Center,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            Spacer(Modifier.height(4.dp))
        }
        // 底部 app 栏已去掉（太占位置），功能都在桌面图标网格里。

    }
}

/** 时钟小组件：玻璃卡 + 实时时钟 + 主题像素小人（连戳 3 下互动）。 */
@Composable
private fun ClockWidget(vm: AmoreViewModel, style: AmoreStyle?) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val time = remember(now / 1000) { SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(now)) }
    val date = remember(now / 60_000) { SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(now)) }
    var taps by remember { mutableStateOf<List<Long>>(emptyList()) }
    var bubble by remember { mutableStateOf("") }
    var wiggle by remember { mutableIntStateOf(0) }
    LaunchedEffect(bubble) { if (bubble.isNotBlank()) { delay(2600); bubble = "" } }
    val wiggleAnim by animateFloatAsState(if (wiggle % 2 == 0) 0f else 1f,
        tween(160, easing = FastOutSlowInEasing), label = "deskBuddyWiggle")
    Row(Modifier.fillMaxWidth()
        .then(style?.let { Modifier.amoreGlass(it, 26.dp) }
            ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 26.dp))
        .padding(horizontal = 20.dp, vertical = 16.dp).testTag("phone.clock.widget"),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(time, fontSize = 42.sp, fontWeight = FontWeight.Light,
                fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(date, fontSize = 14.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            if (bubble.isNotBlank()) Text(bubble, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = style?.accentText ?: MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp).testTag("phone.buddy.bubble"))
        }
        Box(Modifier.size(width = 54.dp, height = 62.dp).testTag("phone.buddy")
            .clickable {
                wiggle++
                val t = System.currentTimeMillis()
                val recent = taps.filter { t - it <= 1_500L } + t
                if (recent.size >= 3) {
                    taps = emptyList()
                    bubble = if (vm.pokeBuddy()) listOf("嗯？","干嘛","哎呀","别闹","嘿嘿","抓到啦").random() else "等一下嘛"
                } else {
                    taps = recent
                    // 每戳一下都有气泡反馈，不再连戳没反应。
                    bubble = listOf("嗯？","痒~","哎","再来？","嘿").random()
                }
            }, contentAlignment = Alignment.Center) {
            PixelBuddy(style?.category ?: renderTheme().aiMascotCategory,
                Modifier.size(width = 50.dp, height = 58.dp).graphicsLayer {
                    rotationZ = (wiggleAnim - 0.5f) * 12f
                    val scale = 1f + wiggleAnim * 0.08f
                    scaleX = scale; scaleY = scale
                })
        }
    }
}

/** 玻璃桌面图标：半透明 tint 玻璃圆角方 + 高光描边 + 标签。 */
@Composable
private fun DeskIconCell(label: String, icon: ImageVector, index: Int, style: AmoreStyle?,
                         modifier: Modifier = Modifier, dock: Boolean = false,
                         onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val tint = style?.iconBackground(index) ?: MaterialTheme.colorScheme.primaryContainer
    val fg = style?.iconForeground(index) ?: MaterialTheme.colorScheme.onPrimaryContainer
    Column(modifier
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(if (dock) 48.dp else 56.dp)
            // DeepSeek 深色：图标底实色 #232946 打底，白图标才看得清；
            // 浅色走浅蓝 iconCycle + 蓝图标，不再压深底。
            .then(if (style?.category == "amore-deepseek" && style.dark)
                Modifier.background(Color(0xFF232946), RoundedCornerShape(17.dp)) else Modifier)
            .amoreGlass(tint, 17.dp, dark = style?.dark ?: false, elevation = 5.dp),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(if (dock) 24.dp else 27.dp), tint = fg)
        }
        Text(tr(label), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium,
            color = style?.text ?: MaterialTheme.colorScheme.onBackground)
    }
}

/** AI 小组件卡（layout=widget）：整行玻璃卡，点开页面、长按删除。 */
@Composable
private fun AiWidgetCard(app: MiniPhoneApp, style: AmoreStyle?,
                         onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(Modifier.fillMaxWidth()
        .then(style?.let { Modifier.amoreGlass(it, 24.dp) }
            ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 24.dp))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)
        .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(miniPhoneIcon(app.icon), null, Modifier.size(30.dp),
            tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(app.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            val summary = app.content.optString("condition").ifBlank {
                app.content.optString("body").lineSequence().firstOrNull().orEmpty() }
            if (summary.isNotBlank()) Text(summary, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        app.content.optString("temp").takeIf { it.isNotBlank() }?.let {
            Text(it, fontSize = 26.sp, fontWeight = FontWeight.Light,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** 桌面子页：内置功能页 / AI 应用页，顶部返回栏（返回桌面）。 */
@Composable
private fun PhoneSubPage(vm: AmoreViewModel, route: String, mine: Boolean, persona: PersonaProfile?,
                         personas: List<PersonaProfile>, style: AmoreStyle?,
                         reloadKey: Long = 0L, initialContact: String = "",
                         diary: List<PhoneEntry>, todos: List<PhoneEntry>, space: List<PhoneEntry>,
                         taDiary: List<PhoneEntry>, taFeed: List<PhoneEntry>,
                         aiApps: List<MiniPhoneApp>, store: PhoneStore,
                         onBack: () -> Unit, onOpenPersona: () -> Unit,
                         onSaveDiary: (List<PhoneEntry>) -> Unit,
                         onSaveTodos: (List<PhoneEntry>) -> Unit,
                         onSaveSpace: (List<PhoneEntry>) -> Unit,
                         onSaveTaDiary: (List<PhoneEntry>) -> Unit,
                         onSaveTaFeed: (List<PhoneEntry>) -> Unit) {
    val aiApp = if (route.startsWith("ai:")) aiApps.firstOrNull { it.id == route.removePrefix("ai:") } else null
    val title = when {
        aiApp != null -> aiApp.name
        route == "diary" -> "我的日记"
        route == "todo" -> "待办"
        route == "task" -> "任务"
        route == "space" -> if (mine) "我的专属空间" else "TA的专属空间"
        route == "taDiary" -> "${persona?.name?.ifBlank { "TA" } ?: "TA"} 的日记"
        route == "taFeed" -> "${persona?.name?.ifBlank { "TA" } ?: "TA"} 的动态"
        else -> placeholderTitle(route)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.ArrowBack, tr("返回桌面"),
                    tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
            }
            Text(tr(title), fontSize = 19.sp, fontWeight = FontWeight.Bold,
                fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.fillMaxSize()
            .then(if (aiApp != null) Modifier else Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp)),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                aiApp != null -> AiAppPage(vm, aiApp, persona, style, store, reloadKey, initialContact)
                route == "diary" -> PhoneEntryCard(title = tr("我的日记"), icon = Icons.Outlined.MenuBook,
                    style = style, entries = diary, emptyText = tr("还没有日记，点右上角写下今天。"),
                    onSave = onSaveDiary)
                route == "todo" -> PhoneTodoCard(style, todos, onSaveTodos)
                route == "space" && mine -> PhoneEntryCard(title = tr("我的专属空间"),
                    icon = Icons.Outlined.FavoriteBorder, style = style, entries = space,
                    emptyText = tr("这里只属于你，记点悄悄话吧。"), onSave = onSaveSpace)
                route == "space" && persona == null -> PersonaEmptyCard(style, onOpenPersona)
                route == "space" -> PhoneEntryCard(title = tr("TA的专属空间"),
                    icon = Icons.Outlined.FavoriteBorder, style = style, entries = taFeed,
                    emptyText = tr("TA 还没有发动态。开启人设的自主模式，或去「TA动态」让 TA 写一条。"),
                    editable = false,
                    footerNote = tr("AI 真实生成 · 存在本机"), onSave = onSaveTaFeed)
                route == "taDiary" && persona == null -> PersonaEmptyCard(style, onOpenPersona)
                route == "taDiary" -> TaGeneratedPage(
                    vm = vm, persona = persona!!, style = style, entries = taDiary,
                    title = "${persona.name.ifBlank { "TA" }} 的日记",
                    icon = Icons.Outlined.MenuBook, actionLabel = "让TA写一篇日记",
                    emptyText = "TA 还没有写日记。开启人设设置里的自主模式，TA 会自己按频率写；也可以点上面让 TA 现在写一篇。",
                    task = "在自己的小手机里写一篇今天的日记：第一人称，100-220 字，记今天的心情和发生的小事，语气是写给自己看的。只输出日记正文。",
                    onSave = onSaveTaDiary)
                route == "taFeed" && persona == null -> PersonaEmptyCard(style, onOpenPersona)
                route == "taFeed" -> TaGeneratedPage(
                    vm = vm, persona = persona!!, style = style, entries = taFeed,
                    title = "${persona.name.ifBlank { "TA" }} 的动态",
                    icon = Icons.Outlined.AutoAwesome, actionLabel = "让TA发一条动态",
                    emptyText = "TA 还没有发动态。开启人设设置里的自主模式，TA 会自己按频率发；也可以点上面让 TA 现在发一条。",
                    task = "发一条自己的动态：30-80 字，一段话，像朋友圈随手发的，可以是此刻的心情、看到的风景或一句感慨，不要带话题标签。只输出动态正文。",
                    onSave = onSaveTaFeed)
                route == "memory" -> MemoryWallPage(style, diary, space)
                route == "task" -> TaskPage(style, store)
                route == "wallet" -> WalletPage(style, store)
                route == "favorite" -> FavoritePage(style, store)
                route == "clone" -> ClonePage(style, store)
                route == "plaza" -> PlazaPage(style, personas, persona?.id, onOpenPersona)
                route == "receipt" -> ReceiptPage(style, store)
                route == "tomato" -> TomatoPage(style)
                route == "music" -> MusicPage(style, store)
                else -> PlaceholderPage(route, style)
            }
            if (aiApp == null) Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * TA日记/TA动态：只显示真 AI 生成并存本机的内容。手动按钮真调当前模型+
 * 人设生成，失败明确中文报错可重试，绝不用本地模板充数。
 */
@Composable
private fun TaGeneratedPage(vm: AmoreViewModel, persona: PersonaProfile, style: AmoreStyle?,
                            entries: List<PhoneEntry>, title: String, icon: ImageVector,
                            actionLabel: String, emptyText: String, task: String,
                            onSave: (List<PhoneEntry>) -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun generate() {
        if (busy) return
        busy = true; error = ""
        scope.launch {
            try {
                val recent = entries.take(5).joinToString("\n") { "- ${it.text.take(80)}" }
                val raw = vm.personaReply(persona, listOf(
                    ChatMessage(role = "system", content =
                        "你是当前人设本人，正在自己的小手机里生活和记录。" +
                        "完全按你的人设说话和思考，内容真实自然，像真人随手写下的。"),
                    ChatMessage(role = "user", content = task +
                        if (recent.isNotBlank()) "\n最近写过：\n$recent\n不要重复这些内容和说法。" else ""))).trim()
                if (raw.isBlank()) throw IllegalStateException("模型没有生成内容，请重试。")
                onSave((listOf(PhoneEntry(text = raw.take(1500))) + entries).take(200))
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() } ?: "生成失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    Button(onClick = { generate() }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
            contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
            color = style?.selectedFg ?: Color.White)
        else Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr(if (busy) "TA 正在写…" else actionLabel))
    }
    if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(error, Modifier.weight(1f), fontSize = 14.sp,
            color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { generate() }, enabled = !busy) { Text(tr("重试")) }
    }
    PhoneEntryCard(title = title, icon = icon, style = style, entries = entries,
        emptyText = tr(emptyText), editable = false,
        footerNote = tr("AI 真实生成 · 存在本机"), onSave = onSave)
}

@Composable
private fun PersonaEmptyCard(style: AmoreStyle?, onOpenPersona: () -> Unit) {
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Face, null, Modifier.size(40.dp),
                tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Text(tr("还没有选人设"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(tr("选好人设后，这里会显示 TA 的日记和动态。"),
                fontSize = 14.sp, textAlign = TextAlign.Center,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onOpenPersona,
                colors = ButtonDefaults.buttonColors(
                    containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                    contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                Text(tr("去选人设"))
            }
        }
    }
}

private fun placeholderTitle(route: String): String = when (route) {
    "wallet" -> "钱包"; "favorite" -> "收藏"; "clone" -> "小号分身"
    "plaza" -> "人设广场"; "tomato" -> "番茄钟"; "memory" -> "记忆墙"
    "receipt" -> "营养小票"; "music" -> "音乐"; "task" -> "任务"
    else -> "小手机"
}

/** 未知路由兜底页（正常桌面图标不会走到这里）。 */
@Composable
private fun PlaceholderPage(route: String, style: AmoreStyle?) {
    val (icon, lines) = when (route) {
        "wallet" -> Icons.Outlined.AccountBalanceWallet to listOf(
            "余额" to "¥ 0.00", "本月支出" to "暂无记录", "说明" to "小手机里的记账钱包，敬请期待。")
        "favorite" -> Icons.Outlined.BookmarkBorder to listOf(
            "收藏夹" to "暂无收藏", "说明" to "喜欢的人设、世界书和消息可以收进这里。")
        "clone" -> Icons.Outlined.PeopleOutline to listOf(
            "小号分身" to "暂无分身", "说明" to "给小手机开一个分身身份，敬请期待。")
        "plaza" -> Icons.Outlined.Storefront to listOf(
            "人设广场" to "去市场逛逛", "说明" to "底部「市场」tab 里有更多人设和世界书。")
        "receipt" -> Icons.Outlined.ReceiptLong to listOf(
            "今日小票" to "能量 · 蛋白 · 碳水", "说明" to "记下吃了什么，这里会生成营养小票。")
        else -> Icons.Outlined.Apps to listOf("说明" to "这个应用还在路上。")
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(52.dp).amoreGlass(
                    style?.primary ?: MaterialTheme.colorScheme.primaryContainer, 16.dp,
                    dark = style?.dark ?: false, elevation = 5.dp),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(26.dp),
                        tint = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Text(tr(placeholderTitle(route)), fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    fontFamily = style?.visual?.titleFont,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
            lines.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(k), fontSize = 14.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(tr(v), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** 番茄钟：25/15/5 分钟预设、开始/暂停/重置、完成轮次计数（本机计时）。 */
@Composable
private fun TomatoPage(style: AmoreStyle?) {
    var total by remember { mutableIntStateOf(25 * 60) }
    var remain by remember { mutableIntStateOf(25 * 60) }
    var running by remember { mutableStateOf(false) }
    var rounds by remember { mutableIntStateOf(0) }
    LaunchedEffect(running) {
        while (running && remain > 0) { delay(1000); remain-- }
        if (running && remain == 0) { running = false; rounds++ }
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(25, 15, 5).forEach { minutes ->
                    FilterChip(selected = total == minutes * 60, onClick = {
                        total = minutes * 60; remain = minutes * 60; running = false
                    }, label = { Text("$minutes 分钟") })
                }
            }
            Text("%02d:%02d".format(remain / 60, remain % 60), fontSize = 56.sp,
                fontWeight = FontWeight.Light, fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else 1f - remain.toFloat() / total },
                modifier = Modifier.fillMaxWidth(),
                color = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Text(when {
                    remain == 0 -> tr("这一颗番茄完成啦，休息一下。")
                    rounds > 0 -> "已完成 $rounds 颗番茄，继续加油。"
                    else -> tr("专注一颗番茄，陪你把事情做完。")
                }, fontSize = 14.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { if (remain == 0) remain = total; running = !running },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                        contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                    Text(tr(if (running) "暂停" else "开始"))
                }
                OutlinedButton(onClick = { running = false; remain = total }) { Text(tr("重置")) }
            }
        }
    }
}

/** 音乐：本地歌单选曲、播放/暂停进度、收藏喜欢（本机假播放）。 */
@Composable
private fun MusicPage(style: AmoreStyle?, store: PhoneStore) {
    val tracks = listOf("雪夜玻璃" to "轻音乐", "蜜桃云朵" to "治愈钢琴",
        "玫瑰夜幕" to "爵士小调", "清风少年" to "吉他民谣", "赛博霓虹" to "电子合成")
    var current by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var liked by remember {
        mutableStateOf(store.note("music_liked").split(',').filter { it.isNotBlank() }.toSet())
    }
    LaunchedEffect(playing, current) {
        while (playing) {
            delay(500); progress += 0.006f
            if (progress >= 1f) { progress = 0f; current = (current + 1) % tracks.size }
        }
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(96.dp).amoreGlass(
                style?.primary ?: MaterialTheme.colorScheme.primaryContainer, 48.dp,
                dark = style?.dark ?: false, elevation = 6.dp),
                contentAlignment = Alignment.Center) {
                PixelBuddy(style?.category ?: renderTheme().aiMascotCategory,
                    Modifier.size(width = 52.dp, height = 60.dp))
            }
            Text(tracks[current].first, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(tracks[current].second + " · 小手机电台", fontSize = 13.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(),
                color = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = {
                    current = (current - 1 + tracks.size) % tracks.size; progress = 0f
                }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.SkipPrevious, tr("上一首"), Modifier.size(30.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { playing = !playing }, modifier = Modifier.size(60.dp)) {
                    Icon(if (playing) Icons.Outlined.PauseCircle else Icons.Outlined.PlayCircle,
                        tr(if (playing) "暂停" else "播放"), Modifier.size(52.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = {
                    current = (current + 1) % tracks.size; progress = 0f
                }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.SkipNext, tr("下一首"), Modifier.size(30.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = {
                    val name = tracks[current].first
                    liked = if (name in liked) liked - name else liked + name
                    store.saveNote("music_liked", liked.joinToString(","))
                }, modifier = Modifier.size(48.dp)) {
                    Icon(if (tracks[current].first in liked) Icons.Outlined.Favorite
                         else Icons.Outlined.FavoriteBorder,
                        tr("喜欢"), Modifier.size(26.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            tracks.forEachIndexed { index, track ->
                Row(Modifier.fillMaxWidth().clickable { current = index; progress = 0f; playing = true }
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (index == current && playing) Icons.Outlined.GraphicEq
                         else Icons.Outlined.MusicNote, null, Modifier.size(20.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.first, fontSize = 15.sp,
                            fontWeight = if (index == current) FontWeight.Bold else FontWeight.Medium,
                            color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                        Text(track.second, fontSize = 12.sp,
                            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (track.first in liked) Icon(Icons.Outlined.Favorite, null,
                        Modifier.size(17.dp),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

// ---------------- 内置应用真页面（本地数据可交互） ----------------

/** 任务：独立任务清单，勾选/新增/删除，本地持久化。 */
@Composable
private fun TaskPage(style: AmoreStyle?, store: PhoneStore) {
    var tasks by remember {
        mutableStateOf(store.load("task_list") ?: emptyList())
    }
    val doneCount = tasks.count { it.done }
    PhoneCard(style) {
        Text("已完成 $doneCount / ${tasks.size}", Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = style?.accentText ?: MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(
            progress = { if (tasks.isEmpty()) 0f else doneCount.toFloat() / tasks.size },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 12.dp),
            color = style?.accentText ?: MaterialTheme.colorScheme.primary)
    }
    PhoneTodoCard(style, tasks) { tasks = it; store.save("task_list", it) }
}

/** 钱包：本地记账，余额汇总、记一笔收入/支出、删除流水。 */
@Composable
private fun WalletPage(style: AmoreStyle?, store: PhoneStore) {
    // 条目 text 编码 "名称|金额"（支出为负）
    var bills by remember { mutableStateOf(store.load("wallet_bills") ?: emptyList()) }
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var expense by remember { mutableStateOf(true) }
    fun amountOf(e: PhoneEntry) = e.text.substringAfterLast('|').toDoubleOrNull() ?: 0.0
    val balance = bills.sumOf { amountOf(it) }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("小手机余额"), fontSize = 14.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Text("¥ %.2f".format(balance), fontSize = 42.sp, fontWeight = FontWeight.Light,
                fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text("收入 ¥%.2f · 支出 ¥%.2f".format(
                bills.filter { amountOf(it) > 0 }.sumOf { amountOf(it) },
                -bills.filter { amountOf(it) < 0 }.sumOf { amountOf(it) }),
                fontSize = 13.sp, color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = expense, onClick = { expense = true }, label = { Text(tr("支出")) })
                FilterChip(selected = !expense, onClick = { expense = false }, label = { Text(tr("收入")) })
            }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(tr("比如：奶茶 / 工资")) }, label = { Text(tr("名称")) })
            OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } },
                Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("0.00") }, label = { Text(tr("金额")) })
            Button(onClick = {
                    val value = amount.toDoubleOrNull() ?: return@Button
                    if (name.isBlank() || value <= 0) return@Button
                    val signed = if (expense) -value else value
                    bills = listOf(PhoneEntry(text = "${name.trim()}|$signed")) + bills
                    store.save("wallet_bills", bills); name = ""; amount = ""
                }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                    contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                Text(tr("记一笔"))
            }
        }
    }
    if (bills.isEmpty()) PhoneCard(style) {
        Text(tr("还没有流水，记下第一笔吧。"), Modifier.padding(18.dp), fontSize = 14.sp,
            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    } else PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            bills.take(50).forEach { bill ->
                val value = amountOf(bill)
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(bill.text.substringBeforeLast('|'), fontSize = 15.sp,
                            color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                        Text(phoneEntryDate(bill.at), fontSize = 12.sp,
                            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text((if (value >= 0) "+¥%.2f" else "-¥%.2f").format(kotlin.math.abs(value)),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = if (value >= 0) style?.accentText ?: MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error)
                    IconButton(onClick = {
                        bills = bills.filterNot { it.id == bill.id }; store.save("wallet_bills", bills)
                    }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, tr("删除流水"), Modifier.size(19.dp),
                            tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** 收藏：本地收藏夹，新增/删除。 */
@Composable
private fun FavoritePage(style: AmoreStyle?, store: PhoneStore) {
    var items by remember { mutableStateOf(store.load("favorite_list") ?: emptyList()) }
    var input by remember { mutableStateOf("") }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                placeholder = { Text(tr("收藏一句话、一个人设名、一个链接…")) }, minLines = 2, maxLines = 4)
            Button(onClick = {
                    if (input.isBlank()) return@Button
                    items = listOf(PhoneEntry(text = input.trim())) + items
                    store.save("favorite_list", items); input = ""
                }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                    contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                Icon(Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text(tr("收进收藏夹"))
            }
        }
    }
    if (items.isEmpty()) PhoneCard(style) {
        Text(tr("收藏夹还空着，把喜欢的东西收进来。"), Modifier.padding(18.dp), fontSize = 14.sp,
            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    } else items.forEach { item ->
        PhoneCard(style) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Star, null, Modifier.size(20.dp),
                    tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.text, fontSize = 15.sp, lineHeight = 21.sp,
                        color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                    Text(phoneEntryDate(item.at), fontSize = 12.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = {
                    items = items.filterNot { it.id == item.id }; store.save("favorite_list", items)
                }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, tr("删除收藏"), Modifier.size(19.dp),
                        tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 小号分身：本地分身身份，创建/切换当前/删除。 */
@Composable
private fun ClonePage(style: AmoreStyle?, store: PhoneStore) {
    var clones by remember {
        mutableStateOf(store.load("clone_list") ?: emptyList())
    }
    var activeId by remember { mutableStateOf(store.note("clone_active")) }
    var input by remember { mutableStateOf("") }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("给小手机开几个分身身份，点选切换当前分身。"), fontSize = 14.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text(tr("分身名字")) })
                Button(onClick = {
                        if (input.isBlank()) return@Button
                        clones = clones + PhoneEntry(text = input.trim())
                        store.save("clone_list", clones); input = ""
                    }, colors = ButtonDefaults.buttonColors(
                        containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                        contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                    Text(tr("创建"))
                }
            }
        }
    }
    clones.forEachIndexed { index, clone ->
        val active = clone.id == activeId || (activeId.isBlank() && index == 0)
        PhoneCard(style, highlighted = active) {
            Row(Modifier.fillMaxWidth().clickable {
                    activeId = clone.id; store.saveNote("clone_active", clone.id)
                }.padding(start = 18.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp).amoreGlass(
                    style?.iconBackground(index) ?: MaterialTheme.colorScheme.primaryContainer,
                    23.dp, dark = style?.dark ?: false, elevation = 4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(clone.text.take(1), fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        color = style?.iconForeground(index)
                            ?: MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(clone.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                    Text(tr(if (active) "当前分身" else "点选切换"), fontSize = 13.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (active) Icon(Icons.Outlined.CheckCircle, null, Modifier.size(22.dp),
                    tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                if (clones.size > 1) IconButton(onClick = {
                        clones = clones.filterNot { it.id == clone.id }
                        store.save("clone_list", clones)
                    }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, tr("删除分身"), Modifier.size(19.dp),
                        tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 人设广场：本机人设列表，点进人设页管理/切换；市场有更多。 */
@Composable
private fun PlazaPage(style: AmoreStyle?, personas: List<PersonaProfile>,
                      selectedId: String?, onOpenPersona: () -> Unit) {
    if (personas.isEmpty()) {
        PhoneCard(style) {
            Column(Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelBuddy(style?.category ?: renderTheme().aiMascotCategory,
                    Modifier.size(width = 54.dp, height = 62.dp))
                Text(tr("广场里还没有人设"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                Text(tr("去人设页创建，或到底部「市场」挑一个。"), fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onOpenPersona,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                        contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                    Text(tr("去选人设"))
                }
            }
        }
        return
    }
    personas.forEachIndexed { index, persona ->
        PhoneCard(style, highlighted = persona.id == selectedId) {
            Row(Modifier.fillMaxWidth().clickable { onOpenPersona() }
                .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(50.dp).amoreGlass(
                    style?.iconBackground(index) ?: MaterialTheme.colorScheme.primaryContainer,
                    16.dp, dark = style?.dark ?: false, elevation = 4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(persona.name.ifBlank { "TA" }.take(1), fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = style?.iconForeground(index)
                            ?: MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Column(Modifier.weight(1f)) {
                    Text(persona.name.ifBlank { "未命名人设" }, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                    Text(persona.description.ifBlank { "点开去人设页切换或编辑" }, fontSize = 13.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (persona.id == selectedId) Text(tr("使用中"), fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = style?.accentText ?: MaterialTheme.colorScheme.primary)
                Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp),
                    tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 营养小票：记食物与热量，今日汇总成小票，删除单条。 */
@Composable
private fun ReceiptPage(style: AmoreStyle?, store: PhoneStore) {
    // 条目 text 编码 "食物|千卡"
    var foods by remember { mutableStateOf(store.load("receipt_foods") ?: emptyList()) }
    var name by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    fun kcalOf(e: PhoneEntry) = e.text.substringAfterLast('|').toIntOrNull() ?: 0
    val today = remember {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        cal.timeInMillis
    }
    val todayFoods = foods.filter { it.at >= today }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("今日营养小票"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${todayFoods.sumOf { kcalOf(it) }} 千卡", fontSize = 40.sp,
                fontWeight = FontWeight.Light, fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text("已记 ${todayFoods.size} 样 · 参考目标 1800 千卡", fontSize = 13.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { (todayFoods.sumOf { kcalOf(it) } / 1800f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                color = style?.accentText ?: MaterialTheme.colorScheme.primary)
        }
    }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.weight(1.4f), singleLine = true,
                    placeholder = { Text(tr("食物")) }, label = { Text(tr("吃了什么")) })
                OutlinedTextField(kcal, { kcal = it.filter { c -> c.isDigit() } },
                    Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("千卡") }, label = { Text(tr("热量")) })
            }
            Button(onClick = {
                    val value = kcal.toIntOrNull() ?: return@Button
                    if (name.isBlank() || value <= 0) return@Button
                    foods = listOf(PhoneEntry(text = "${name.trim()}|$value")) + foods
                    store.save("receipt_foods", foods); name = ""; kcal = ""
                }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                    contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
                Text(tr("记到小票上"))
            }
        }
    }
    todayFoods.forEach { food ->
        PhoneCard(style) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(food.text.substringBeforeLast('|'), Modifier.weight(1f), fontSize = 15.sp,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                Text("${kcalOf(food)} 千卡", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    color = style?.accentText ?: MaterialTheme.colorScheme.primary)
                IconButton(onClick = {
                    foods = foods.filterNot { it.id == food.id }; store.save("receipt_foods", foods)
                }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, tr("删除"), Modifier.size(19.dp),
                        tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 记忆墙：日记+专属空间贴成玻璃小卡墙，点开看全文。 */
@Composable
private fun MemoryWallPage(style: AmoreStyle?, diary: List<PhoneEntry>, space: List<PhoneEntry>) {
    val entries = (diary.map { "日记" to it } + space.map { "专属空间" to it })
        .sortedByDescending { it.second.at }
    var opened by remember { mutableStateOf<Pair<String, PhoneEntry>?>(null) }
    if (entries.isEmpty()) {
        PhoneCard(style) {
            Column(Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PixelBuddy(style?.category ?: renderTheme().aiMascotCategory,
                    Modifier.size(width = 54.dp, height = 62.dp))
                Text(tr("墙上还空着"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                Text(tr("在日记或专属空间写下的记录，会贴到这面墙上。"), fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    entries.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (kind, entry) ->
                Box(Modifier.weight(1f)
                    .then(style?.let { Modifier.amoreThemedCard(it, 20.dp) }
                        ?: Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 20.dp))
                    .clickable { opened = kind to entry }
                    .padding(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(kind, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            color = style?.accentText ?: MaterialTheme.colorScheme.primary)
                        Text(entry.text, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                            color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                        Text(phoneEntryDate(entry.at), fontSize = 11.sp,
                            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    opened?.let { (kind, entry) ->
        AlertDialog(onDismissRequest = { opened = null },
            title = { Text("$kind · ${phoneEntryDate(entry.at)}") },
            text = { Text(entry.text, fontSize = 15.sp, lineHeight = 23.sp) },
            confirmButton = { TextButton(onClick = { opened = null }) { Text(tr("关闭")) } })
    }
}


// ---------------- AI 应用页 ----------------

private data class AiItem(val title: String, val subtitle: String, val time: String)

private fun aiItems(app: MiniPhoneApp): List<AiItem> {
    val array = app.content.optJSONArray("items") ?: return emptyList()
    return (0 until minOf(array.length(), 20)).mapNotNull { i ->
        when (val v = array.opt(i)) {
            is JSONObject -> AiItem(v.optString("title").take(40),
                v.optString("subtitle").take(80), v.optString("time").take(16))
            is String -> AiItem(v.take(60), "", "")
            else -> null
        }
    }.filter { it.title.isNotBlank() || it.subtitle.isNotBlank() }
}

@Composable
private fun AiAppPage(vm: AmoreViewModel, app: MiniPhoneApp, persona: PersonaProfile?,
                      style: AmoreStyle?, store: PhoneStore,
                      reloadKey: Long = 0L, initialContact: String = "") {
    if (app.type in setOf("wechat", "chat")) {
        AiChatListPage(vm, app, persona, style, store, reloadKey, initialContact)
    } else {
        // 其余 app 同样全屏铺满，内容区自己滚动，不再是居中一张小卡。
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (app.type) {
                "weather" -> AiWeatherPage(app, style)
                "date", "calendar" -> AiDatePage(app, style)
                "note", "notes" -> AiNotePage(vm, app, persona, style, store, reloadKey)
                else -> AiGenericPage(vm, app, style, store)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** 仿微信（真微信四 tab：微信/通讯录/发现/我）：只显示真人设与本机真实
 *  聊天记录，不内置任何假联系人、假消息、假动态（本机仿制，非真微信）。 */
private data class WxColors(val bg: Color, val bar: Color, val row: Color,
                            val divider: Color, val text: Color, val muted: Color,
                            val search: Color, val bubbleOther: Color)

private fun wxColors(dark: Boolean) = if (dark) WxColors(
    Color(0xFF111111), Color(0xFF191919), Color(0xFF191919), Color(0xFF2C2C2C),
    Color.White, Color(0xFF8A8A8A), Color(0xFF2C2C2C), Color(0xFF2C2C2C))
else WxColors(
    Color(0xFFEDEDED), Color(0xFFEDEDED), Color.White, Color(0xFFE5E5E5),
    Color(0xFF191919), Color(0xFF999999), Color.White, Color.White)

private val WxGreen = Color(0xFF07C160)

private fun wxTime(at: Long): String {
    if (at <= 0L) return ""
    val cal = Calendar.getInstance().apply { timeInMillis = at }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay(cal, today) -> SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(at))
        sameDay(cal, yesterday) -> "昨天"
        cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) ->
            SimpleDateFormat("M月d日", Locale.CHINA).format(Date(at))
        else -> SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(at))
    }
}

@Composable
private fun WxAvatar(name: String, size: androidx.compose.ui.unit.Dp = 48.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(WxGreen),
        contentAlignment = Alignment.Center) {
        Text(name.ifBlank { "?" }.take(1), color = Color.White,
            fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun WxSearchBar(c: WxColors, query: String, onQuery: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().background(c.bg).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(c.search)
            .padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = c.muted)
            TextField(query, onQuery, Modifier.weight(1f), singleLine = true,
                placeholder = { Text(tr("搜索"), color = c.muted, fontSize = 15.sp) },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedTextColor = c.text, unfocusedTextColor = c.text))
        }
    }
}

@Composable
private fun WxMenuRow(c: WxColors, icon: ImageVector, label: String, iconColor: Color,
                      onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(c.row).clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = iconColor)
        Spacer(Modifier.width(14.dp))
        Text(tr(label), Modifier.weight(1f), fontSize = 16.sp, color = c.text)
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = c.muted)
    }
}

@Composable
private fun WxEmptyPage(c: WxColors, title: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.fillMaxWidth().background(c.bar)
            .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.ArrowBack, tr("返回"), tint = c.text)
            }
            Text(tr(title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(tr("暂无内容"), fontSize = 14.sp, color = c.muted)
        }
    }
}

@Composable
private fun AiChatListPage(vm: AmoreViewModel, app: MiniPhoneApp, persona: PersonaProfile?,
                           style: AmoreStyle?, store: PhoneStore,
                           reloadKey: Long = 0L, initialContact: String = "") {
    val c = wxColors(style?.dark ?: false)
    // 只留真人设一个联系人/会话；没选人设就是空的，不塞任何内置内容。
    val contact = persona?.let { AiItem(it.name.ifBlank { "TA" }, "", "") }
    var tab by remember(app.id) { mutableStateOf(0) }
    var query by remember(app.id) { mutableStateOf("") }
    var subPage by remember(app.id) { mutableStateOf<String?>(null) }
    var openContact by remember(app.id, reloadKey) {
        mutableStateOf(if (initialContact.isNotBlank() && contact?.title == initialContact)
            contact else null)
    }
    val open = openContact
    if (open != null) {
        AiWeChatConversation(vm, app, open, persona, c, store, reloadKey) { openContact = null }
        return
    }
    subPage?.let { page ->
        WxEmptyPage(c, page) { subPage = null }
        return
    }
    // 会话预览只读本机真实聊天记录的最后一条，没有就空白。
    val lastMessage = remember(app.id, contact?.title, reloadKey, tab) {
        contact?.let {
            runCatching {
                val array = JSONArray(store.note("wx_${app.id}_${persona?.id ?: it.title}"))
                if (array.length() == 0) null else array.optJSONObject(array.length() - 1)
                    ?.let { o -> WxMessage(o.optBoolean("mine"), o.optString("text"),
                        o.optLong("at")) }?.takeIf { m -> m.text.isNotBlank() }
            }.getOrNull()
        }
    }
    val showContact = contact != null &&
        (query.isBlank() || contact.title.contains(query.trim(), ignoreCase = true))
    Column(Modifier.fillMaxSize().background(c.bg)) {
        // 顶栏（我页无标题栏，和真微信一致）
        if (tab != 3) {
            Box(Modifier.fillMaxWidth().background(c.bar).padding(vertical = 12.dp),
                contentAlignment = Alignment.Center) {
                Text(tr(listOf("微信", "通讯录", "发现")[tab]), fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, color = c.text)
                if (tab == 0) IconButton(
                    onClick = { if (contact != null) openContact = contact },
                    modifier = Modifier.align(Alignment.CenterEnd).size(44.dp)) {
                    Icon(Icons.Outlined.AddCircleOutline, tr("发起聊天"), tint = c.text)
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (tab) {
                0 -> {
                    WxSearchBar(c, query) { query = it }
                    if (showContact && contact != null) {
                        Row(Modifier.fillMaxWidth().background(c.row)
                            .clickable { openContact = contact }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WxAvatar(contact.title)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(contact.title, fontSize = 16.sp, color = c.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                Text(lastMessage?.text.orEmpty(), fontSize = 13.sp,
                                    color = c.muted, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Text(wxTime(lastMessage?.at ?: 0L), fontSize = 12.sp, color = c.muted)
                        }
                    } else {
                        Box(Modifier.fillMaxWidth().padding(top = 80.dp),
                            contentAlignment = Alignment.Center) {
                            Text(tr("暂无会话"), fontSize = 14.sp, color = c.muted)
                        }
                    }
                }
                1 -> {
                    WxSearchBar(c, query) { query = it }
                    Column(Modifier.fillMaxWidth().background(c.row)) {
                        WxMenuRow(c, Icons.Outlined.Add, "新的朋友", Color(0xFFFA9D3B)) {
                            subPage = "新的朋友" }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = c.divider)
                        WxMenuRow(c, Icons.Outlined.PeopleOutline, "群聊", WxGreen) {
                            subPage = "群聊" }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = c.divider)
                        WxMenuRow(c, Icons.Outlined.StarBorder, "标签", Color(0xFF2782D7)) {
                            subPage = "标签" }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (showContact && contact != null) {
                        Row(Modifier.fillMaxWidth().background(c.row)
                            .clickable { openContact = contact }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WxAvatar(contact.title, 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(contact.title, fontSize = 16.sp, color = c.text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else if (contact == null) {
                        Box(Modifier.fillMaxWidth().padding(top = 60.dp),
                            contentAlignment = Alignment.Center) {
                            Text(tr("暂无联系人"), fontSize = 14.sp, color = c.muted)
                        }
                    }
                }
                2 -> {
                    val groups = listOf(
                        listOf(Triple(Icons.Outlined.PhotoLibrary, "朋友圈", Color(0xFF2782D7))),
                        listOf(Triple(Icons.Outlined.PlayCircle, "视频号", Color(0xFFFA9D3B)),
                            Triple(Icons.Outlined.GraphicEq, "直播", Color(0xFFFA5151))),
                        listOf(Triple(Icons.Outlined.Search, "扫一扫", Color(0xFF2782D7)),
                            Triple(Icons.Outlined.MusicNote, "听一听", Color(0xFFFA5151))),
                        listOf(Triple(Icons.Outlined.Visibility, "看一看", Color(0xFFFA9D3B)),
                            Triple(Icons.Outlined.Language, "搜一搜", Color(0xFFFA5151))),
                        listOf(Triple(Icons.Outlined.PeopleOutline, "附近的人", Color(0xFF2782D7))),
                        listOf(Triple(Icons.Outlined.SportsEsports, "游戏", Color(0xFF07C160)),
                            Triple(Icons.Outlined.Apps, "小程序", Color(0xFF6467F0))))
                    Spacer(Modifier.height(10.dp))
                    groups.forEach { group ->
                        Column(Modifier.fillMaxWidth().background(c.row)) {
                            group.forEachIndexed { i, (icon, label, color) ->
                                if (i > 0) HorizontalDivider(
                                    Modifier.padding(start = 54.dp), color = c.divider)
                                WxMenuRow(c, icon, label, color) { subPage = label }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                else -> {
                    Row(Modifier.fillMaxWidth().background(c.row)
                        .padding(horizontal = 20.dp, vertical = 36.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        WxAvatar(contact?.title ?: "我", 60.dp)
                        Spacer(Modifier.width(16.dp))
                        Text(contact?.title ?: tr("我"), fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold, color = c.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth().background(c.row)) {
                        WxMenuRow(c, Icons.Outlined.CheckCircleOutline, "服务", WxGreen) {
                            subPage = "服务" }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth().background(c.row)) {
                        WxMenuRow(c, Icons.Outlined.StarBorder, "收藏", Color(0xFFFA9D3B)) {
                            subPage = "收藏" }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = c.divider)
                        WxMenuRow(c, Icons.Outlined.PhotoLibrary, "朋友圈", Color(0xFF2782D7)) {
                            subPage = "朋友圈" }
                        HorizontalDivider(Modifier.padding(start = 54.dp), color = c.divider)
                        WxMenuRow(c, Icons.Outlined.Face, "表情", Color(0xFFFA9D3B)) {
                            subPage = "表情" }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth().background(c.row)) {
                        WxMenuRow(c, Icons.Outlined.Settings, "设置", Color(0xFF2782D7)) {
                            subPage = "设置" }
                    }
                }
            }
        }
        // 底部四 tab
        HorizontalDivider(color = c.divider)
        Row(Modifier.fillMaxWidth().background(c.bar).padding(vertical = 6.dp)) {
            listOf(Icons.Outlined.ChatBubbleOutline to "微信",
                Icons.Outlined.PeopleOutline to "通讯录",
                Icons.Outlined.Language to "发现",
                Icons.Outlined.Person to "我").forEachIndexed { i, (icon, label) ->
                Column(Modifier.weight(1f).clickable { tab = i }.padding(vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, tr(label), Modifier.size(26.dp),
                        tint = if (tab == i) WxGreen else c.muted)
                    Text(tr(label), fontSize = 11.sp,
                        color = if (tab == i) WxGreen else c.muted)
                }
            }
        }
    }
}

private data class WxMessage(val mine: Boolean, val text: String, val at: Long)

@Composable
private fun AiWeChatConversation(vm: AmoreViewModel, app: MiniPhoneApp, contact: AiItem,
                                 persona: PersonaProfile?, c: WxColors,
                                 store: PhoneStore, reloadKey: Long = 0L,
                                 onBack: () -> Unit) {
    val storeKey = "wx_${app.id}_${persona?.id ?: contact.title}"
    // 只显示本机存的真实消息（你发的 + 模型回的 + 自主模式发的），不塞假开场白。
    var messages by remember(storeKey, reloadKey) {
        mutableStateOf(runCatching {
            val array = JSONArray(store.note(storeKey))
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                WxMessage(o.optBoolean("mine"), o.optString("text"), o.optLong("at"))
            }.filter { it.text.isNotBlank() }
        }.getOrDefault(emptyList()))
    }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun persist(list: List<WxMessage>) {
        store.saveNote(storeKey, JSONArray(list.takeLast(200).map {
            JSONObject().put("mine", it.mine).put("text", it.text).put("at", it.at)
        }).toString())
    }
    var failed by remember { mutableStateOf(false) }
    fun send(retry: Boolean = false) {
        if (busy) return
        val withMine = if (retry) {
            if (messages.lastOrNull()?.mine != true) return
            messages
        } else {
            val text = input.trim()
            if (text.isBlank()) return
            input = ""
            messages + WxMessage(true, text, System.currentTimeMillis())
        }
        error = ""; failed = false; busy = true
        messages = withMine; persist(withMine)
        scope.launch {
            try {
                val personaName = persona?.name?.ifBlank { "TA" } ?: contact.title
                val history = listOf(ChatMessage(role = "system", content =
                    "你正在 AmoreChat 小手机的仿微信里和用户聊天，你是「${contact.title}」" +
                    (if (contact.title == personaName) "，也就是当前人设本人。" else "。") +
                    "像微信聊天一样自然回复：口语、简短（一般 1-3 句），不要写长篇大论，" +
                    "不要提自己是 AI 模型或系统提示。")) +
                    withMine.takeLast(30).map {
                        ChatMessage(role = if (it.mine) "user" else "assistant", content = it.text)
                    }
                // 真调当前模型生成回复；失败走下面中文报错+重试，不用模板假装回复。
                val reply = (if (persona != null) vm.personaReply(persona, history)
                    else vm.miniAppReply(history, withPersona = true)).trim()
                if (reply.isBlank()) throw IllegalStateException("对方没有回复，请重试。")
                val next = withMine + WxMessage(false, reply, System.currentTimeMillis())
                messages = next; persist(next)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                failed = true
                error = e.message?.takeIf { it.isNotBlank() } ?: "发送失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    // 微信对话全屏：顶栏 + 消息区滚动 + 底部输入栏（语音/输入/表情/+）。
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Box(Modifier.fillMaxWidth().background(c.bar).padding(vertical = 10.dp),
            contentAlignment = Alignment.Center) {
            IconButton(onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart).size(44.dp)) {
                Icon(Icons.Outlined.ArrowBack, tr("返回"), tint = c.text)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(contact.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (busy) Text(tr("对方正在输入…"), fontSize = 12.sp, color = c.muted)
            }
            Icon(Icons.Outlined.MoreHoriz, null,
                Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).size(24.dp),
                tint = c.text)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            messages.forEachIndexed { index, msg ->
                val prev = messages.getOrNull(index - 1)
                if (prev == null || msg.at - prev.at > 5 * 60_000L) {
                    Text(wxTime(msg.at) + if (wxTime(msg.at).contains(":").not())
                        " " + SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(msg.at))
                        else "",
                        Modifier.fillMaxWidth(), fontSize = 12.sp, color = c.muted,
                        textAlign = TextAlign.Center)
                }
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start,
                    verticalAlignment = Alignment.Top) {
                    if (!msg.mine) {
                        WxAvatar(contact.title, 40.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Box(Modifier.fillMaxWidth(0.72f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (msg.mine) WxGreen else c.bubbleOther)
                        .padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(msg.text, fontSize = 16.sp, lineHeight = 22.sp,
                            color = if (msg.mine) Color.Black else c.text)
                    }
                    if (msg.mine) {
                        Spacer(Modifier.width(10.dp))
                        WxAvatar("我", 40.dp)
                    }
                }
            }
            if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f), fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.error)
                if (failed) TextButton(onClick = { send(retry = true) }, enabled = !busy) {
                    Text(tr("重试"))
                }
            }
        }
        HorizontalDivider(color = c.divider)
        Row(Modifier.fillMaxWidth().background(c.bar)
            .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Mic, tr("语音"), Modifier.size(30.dp).padding(2.dp),
                tint = c.text)
            Row(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).background(c.row)
                .padding(horizontal = 10.dp)) {
                TextField(input, { input = it }, Modifier.weight(1f),
                    placeholder = { Text("", color = c.muted) }, maxLines = 4,
                    enabled = !busy,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = c.text, unfocusedTextColor = c.text))
            }
            Icon(Icons.Outlined.Face, tr("表情"), Modifier.size(30.dp).padding(2.dp),
                tint = c.text)
            if (input.isNotBlank()) {
                Button(onClick = { send() }, enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = WxGreen,
                        contentColor = Color.White),
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(tr("发送"))
                }
            } else {
                Icon(Icons.Outlined.AddCircleOutline, tr("更多"),
                    Modifier.size(30.dp).padding(2.dp), tint = c.text)
            }
        }
    }
}

@Composable
private fun AiWeatherPage(app: MiniPhoneApp, style: AmoreStyle?) {
    val c = app.content
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(miniPhoneIcon(app.icon), null, Modifier.size(44.dp),
                tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Text(c.optString("city").ifBlank { app.name }, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(c.optString("temp").ifBlank { "--°" }, fontSize = 64.sp,
                fontWeight = FontWeight.Light, fontFamily = style?.visual?.titleFont,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(c.optString("condition").ifBlank { "天气" }, fontSize = 16.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            c.optString("body").takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    AiItemsCard(app, style)
}

@Composable
private fun AiDatePage(app: MiniPhoneApp, style: AmoreStyle?) {
    val cal = remember { Calendar.getInstance() }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(SimpleDateFormat("yyyy年M月", Locale.CHINA).format(cal.time), fontSize = 16.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            Text(cal.get(Calendar.DAY_OF_MONTH).toString(), fontSize = 72.sp,
                fontWeight = FontWeight.Light, fontFamily = style?.visual?.titleFont,
                color = style?.accentText ?: MaterialTheme.colorScheme.primary)
            Text(SimpleDateFormat("EEEE", Locale.CHINA).format(cal.time), fontSize = 16.sp,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            app.content.optString("body").takeIf { it.isNotBlank() }?.let {
                Text(it, fontSize = 14.sp, lineHeight = 21.sp, textAlign = TextAlign.Center,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    AiItemsCard(app, style)
}

/** 笔记：用户可新建/编辑/删除；「让AI写一篇」以人设视角生成笔记存本地。 */
@Composable
private fun AiNotePage(vm: AmoreViewModel, app: MiniPhoneApp, persona: PersonaProfile?,
                       style: AmoreStyle?, store: PhoneStore, reloadKey: Long = 0L) {
    // 条目 text 编码 "作者|正文"（作者=我/AI人设名）。只显示本机真实存的
    // 笔记（你写的 + 模型写的 + 自主模式写的），不拿建 app 时的示例正文冒充笔记。
    var notes by remember(app.id, reloadKey) {
        mutableStateOf(store.load("ai_notes_${app.id}") ?: emptyList())
    }
    var editing by remember { mutableStateOf<PhoneEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun save(list: List<PhoneEntry>) { notes = list; store.save("ai_notes_${app.id}", list) }
    fun aiWrite() {
        if (busy) return
        busy = true; error = ""
        scope.launch {
            try {
                val personaName = persona?.name?.ifBlank { "TA" } ?: "TA"
                val recent = notes.take(5).joinToString("\n") { "- ${it.text.substringAfter('|').take(80)}" }
                val history = listOf(
                    ChatMessage(role = "system", content =
                        "你是当前人设本人，正在自己的小手机笔记 app 里写一篇私人笔记。" +
                        "以第一人称写，真实、细腻、像随手记下的心里话，120-260 字，" +
                        "可以提到和用户相处的小事。只输出笔记正文，不要标题、不要解释。"),
                    ChatMessage(role = "user", content =
                        "写一篇今天的笔记。" + if (recent.isNotBlank()) "\n最近写过：\n$recent\n不要重复这些内容。" else ""))
                // 真调当前模型生成；失败走下面中文报错+重试，不用模板充数。
                val raw = (if (persona != null) vm.personaReply(persona, history)
                    else vm.miniAppReply(history, withPersona = true)).trim()
                if (raw.isBlank()) throw IllegalStateException("AI 没有写出笔记，请再试一次。")
                save(listOf(PhoneEntry(text = "$personaName|$raw")) + notes)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() } ?: "AI 写笔记失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { aiWrite() }, enabled = !busy, modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                color = style?.selectedFg ?: Color.White)
            else Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr(if (busy) "AI 正在写…" else "让AI写一篇"))
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text(tr("我来写"))
        }
    }
    if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(error, Modifier.weight(1f), fontSize = 14.sp,
            color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { aiWrite() }, enabled = !busy) { Text(tr("重试")) }
    }
    if (notes.isEmpty()) PhoneCard(style) {
        Text(tr("还没有笔记。点「让AI写一篇」，TA 会以自己的视角写一篇存进来；也可以自己写。"),
            Modifier.padding(18.dp), fontSize = 14.sp, lineHeight = 21.sp,
            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    }
    notes.forEach { note ->
        val author = note.text.substringBefore('|', "我")
        val body = note.text.substringAfter('|', note.text)
        PhoneCard(style) {
            Column(Modifier.fillMaxWidth().clickable { editing = note }.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(author, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        color = style?.accentText ?: MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(phoneEntryDate(note.at), fontSize = 12.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { save(notes.filterNot { it.id == note.id }) },
                        modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, tr("删除笔记"), Modifier.size(18.dp),
                            tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(body, fontSize = 15.sp, lineHeight = 23.sp,
                    color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    AiItemsCard(app, style)
    if (adding) PhoneEditDialog(title = tr("写笔记"), initial = "", style = style,
        onDismiss = { adding = false },
        onConfirm = { text -> save(listOf(PhoneEntry(text = "我|$text")) + notes); adding = false })
    editing?.let { note ->
        val author = note.text.substringBefore('|', "我")
        PhoneEditDialog(title = tr("编辑笔记"), initial = note.text.substringAfter('|', note.text),
            style = style, onDismiss = { editing = null },
            onConfirm = { text ->
                save(notes.map { if (it.id == note.id) it.copy(text = "$author|$text") else it })
                editing = null
            },
            onDelete = { save(notes.filterNot { it.id == note.id }); editing = null })
    }
}

/** 通用 AI 应用页：内容展示 + 可编辑正文 + 让AI刷新生成新内容。 */
@Composable
private fun AiGenericPage(vm: AmoreViewModel, app: MiniPhoneApp,
                          style: AmoreStyle?, store: PhoneStore) {
    var body by remember(app.id) {
        mutableStateOf(store.note("ai_body_${app.id}").ifBlank { app.content.optString("body") })
    }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun refresh() {
        if (busy) return
        busy = true; error = ""
        scope.launch {
            try {
                val raw = vm.miniAppReply(listOf(
                    ChatMessage(role = "system", content = AI_PHONE_SYSTEM_PROMPT),
                    ChatMessage(role = "user", content =
                        "重新生成小手机应用「${app.name}」（type=${app.type}）的最新内容，" +
                        "保持同名同类型，内容要有新意。"))).trim()
                val fresh = parseAiPhoneApps(raw).firstOrNull { it.name == app.name }
                    ?: parseAiPhoneApps(raw).first()
                val newBody = fresh.content.optString("body")
                if (newBody.isNotBlank()) {
                    body = newBody; store.saveNote("ai_body_${app.id}", newBody)
                }
                // 条目一并存本地，下次打开展示刷新后的条目
                store.saveNote("ai_items_${app.id}",
                    (fresh.content.optJSONArray("items") ?: JSONArray()).toString())
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() } ?: "刷新生成失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { refresh() }, enabled = !busy, modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(
                containerColor = style?.primary ?: MaterialTheme.colorScheme.primary,
                contentColor = style?.selectedFg ?: MaterialTheme.colorScheme.onPrimary)) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                color = style?.selectedFg ?: Color.White)
            else Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text(tr(if (busy) "生成中…" else "让AI刷新"))
        }
        OutlinedButton(onClick = { editing = true }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp)); Text(tr("编辑内容"))
        }
    }
    if (error.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(error, Modifier.weight(1f), fontSize = 14.sp,
            color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { refresh() }, enabled = !busy) { Text(tr("重试")) }
    }
    if (body.isNotBlank()) PhoneCard(style) {
        Text(body, Modifier.fillMaxWidth().padding(20.dp), fontSize = 15.sp, lineHeight = 23.sp,
            color = style?.text ?: MaterialTheme.colorScheme.onSurface)
    }
    AiItemsCard(app, style, store)
    if (body.isBlank() && aiItems(app).isEmpty()) PhoneCard(style) {
        Text(tr("这个应用还没有内容，点「让AI刷新」生成，或自己编辑填写。"),
            Modifier.fillMaxWidth().padding(20.dp), fontSize = 14.sp,
            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (editing) PhoneEditDialog(title = app.name, initial = body, style = style,
        onDismiss = { editing = false },
        onConfirm = { text -> body = text; store.saveNote("ai_body_${app.id}", text); editing = false })
}

@Composable
private fun AiItemsCard(app: MiniPhoneApp, style: AmoreStyle?, store: PhoneStore? = null) {
    // 让AI刷新过的条目优先展示本地存的新条目
    val items = remember(app.id, store) {
        val saved = store?.note("ai_items_${app.id}").orEmpty()
        if (saved.isBlank()) aiItems(app) else runCatching {
            val array = JSONArray(saved)
            (0 until minOf(array.length(), 20)).mapNotNull { idx ->
                val o = array.optJSONObject(idx) ?: return@mapNotNull null
                AiItem(o.optString("title"), o.optString("subtitle"), o.optString("time"))
            }.filter { it.title.isNotBlank() }
        }.getOrDefault(aiItems(app))
    }
    var opened by remember { mutableStateOf<AiItem?>(null) }
    if (items.isEmpty()) return
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            items.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().clickable { opened = item }
                    .padding(horizontal = 18.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                        if (item.subtitle.isNotBlank()) Text(item.subtitle, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.time.isNotBlank()) Text(item.time, fontSize = 12.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp),
                        tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (index < items.lastIndex) HorizontalDivider(
                    Modifier.padding(horizontal = 18.dp),
                    color = (style?.dash ?: MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.4f))
            }
        }
    }
    opened?.let { item ->
        AlertDialog(onDismissRequest = { opened = null },
            title = { Text(item.title) },
            text = { Text(item.subtitle.ifBlank { "暂无详情" } +
                if (item.time.isNotBlank()) "\n${item.time}" else "",
                fontSize = 15.sp, lineHeight = 22.sp) },
            confirmButton = { TextButton(onClick = { opened = null }) { Text(tr("关闭")) } })
    }
}

// ---------------- 让AI改对话框 ----------------

@Composable
private fun AiPhoneEditDialog(vm: AmoreViewModel, style: AmoreStyle?,
                              onDismiss: () -> Unit, onApps: (List<MiniPhoneApp>) -> Unit) {
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun submit() {
        val wish = input.trim()
        if (wish.isBlank() || busy) return
        busy = true; error = ""
        scope.launch {
            try {
                val raw = vm.miniAppReply(listOf(
                    ChatMessage(role = "system", content = AI_PHONE_SYSTEM_PROMPT),
                    ChatMessage(role = "user", content = wish)))
                // 解析失败自动让模型按格式重发一次，不直接报失败让用户重试。
                val apps = runCatching { parseAiPhoneApps(raw) }.getOrElse {
                    val fixed = vm.miniAppReply(listOf(
                        ChatMessage(role = "system", content = AI_PHONE_SYSTEM_PROMPT),
                        ChatMessage(role = "user", content =
                            "上次输出无法解析，请严格只输出 {\"apps\":[...]} JSON，不要解释。需求：$wish")))
                    parseAiPhoneApps(fixed)
                }
                onApps(apps)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() }
                    ?: "AI 生成失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("让AI改小手机"), fontFamily = style?.visual?.titleFont) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("说说想给小手机添什么，AI 会生成图标和本机页面。用的是你当前选的模型。"),
                    fontSize = 14.sp, color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text(tr("比如：添加微信、天气小组件和一个笔记")) },
                    minLines = 2, maxLines = 4, enabled = !busy)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("添加微信", "天气小组件", "日期和笔记").forEach { example ->
                        AssistChip(onClick = { input = example }, enabled = !busy,
                            label = { Text(tr(example), fontSize = 12.sp) })
                    }
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(tr("AI 正在装修小手机…"), fontSize = 14.sp)
                }
                if (error.isNotBlank()) Text(error, fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = !busy && input.isNotBlank()) {
                Text(tr(if (error.isNotBlank()) "重试" else "生成"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("取消")) }
        })
}

// ---------------- 通用卡片（玻璃） ----------------

@Composable
private fun PhoneCard(style: AmoreStyle?, highlighted: Boolean = false, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth()
        .then(if (style != null) Modifier.amoreThemedCard(style, 24.dp)
              else Modifier.amoreGlass(MaterialTheme.colorScheme.surfaceContainer, 24.dp))
        .then(if (highlighted) Modifier.border(1.6.dp,
            style?.accentText ?: MaterialTheme.colorScheme.primary, shape) else Modifier)) {
        content()
    }
}

@Composable
private fun PhoneCardHeader(title: String, icon: ImageVector, style: AmoreStyle?,
                            action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp),
            tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold,
            fontFamily = style?.visual?.titleFont,
            color = style?.text ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        action()
    }
}

private fun phoneEntryDate(at: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(at))

@Composable
private fun PhoneEntryCard(title: String, icon: ImageVector, style: AmoreStyle?,
                           entries: List<PhoneEntry>, emptyText: String,
                           editable: Boolean = true, highlighted: Boolean = false,
                           footerNote: String = "",
                           onRefresh: (() -> Unit)? = null,
                           onSave: (List<PhoneEntry>) -> Unit) {
    var editing by remember { mutableStateOf<PhoneEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    PhoneCard(style, highlighted) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            PhoneCardHeader(title, icon, style) {
                if (onRefresh != null) IconButton(onClick = onRefresh, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Refresh, tr("刷新生成一条"),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
                if (editable) IconButton(onClick = { adding = true }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Add, tr("新增"),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
            }
            if (entries.isEmpty()) {
                Text(emptyText, Modifier.padding(horizontal = 18.dp, vertical = 8.dp), fontSize = 14.sp,
                    color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            } else entries.take(30).forEach { entry ->
                Column(Modifier.fillMaxWidth()
                    .then(if (editable) Modifier.clickable { editing = entry } else Modifier)
                    .padding(horizontal = 18.dp, vertical = 7.dp)) {
                    Text(phoneEntryDate(entry.at), fontSize = 12.sp,
                        color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(entry.text, fontSize = 15.sp, lineHeight = 22.sp,
                        color = style?.text ?: MaterialTheme.colorScheme.onSurface)
                }
            }
            if (footerNote.isNotBlank()) Text(footerNote,
                Modifier.padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 12.sp,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (adding) PhoneEditDialog(title = title, initial = "", style = style,
        onDismiss = { adding = false },
        onConfirm = { text -> onSave(listOf(PhoneEntry(text = text)) + entries); adding = false })
    editing?.let { entry ->
        PhoneEditDialog(title = title, initial = entry.text, style = style,
            onDismiss = { editing = null },
            onConfirm = { text ->
                onSave(entries.map { if (it.id == entry.id) it.copy(text = text) else it }); editing = null
            },
            onDelete = { onSave(entries.filterNot { it.id == entry.id }); editing = null })
    }
}

@Composable
private fun PhoneTodoCard(style: AmoreStyle?, entries: List<PhoneEntry>,
                          onSave: (List<PhoneEntry>) -> Unit) {
    var editing by remember { mutableStateOf<PhoneEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    PhoneCard(style) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            PhoneCardHeader(tr("待办"), Icons.Outlined.CheckCircleOutline, style) {
                IconButton(onClick = { adding = true }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Add, tr("新增待办"),
                        tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
                }
            }
            if (entries.isEmpty()) {
                Text(tr("没有待办，点右上角加一条。"),
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp), fontSize = 14.sp,
                    color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
            } else entries.take(50).forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        onSave(entries.map { if (it.id == entry.id) it.copy(done = !it.done) else it })
                    }, modifier = Modifier.size(44.dp)) {
                        Icon(if (entry.done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            tr(if (entry.done) "标为未完成" else "标为完成"),
                            tint = if (entry.done) style?.accentText ?: MaterialTheme.colorScheme.primary
                                   else style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(entry.text, Modifier.weight(1f).clickable { editing = entry }
                        .padding(vertical = 8.dp),
                        fontSize = 15.sp, lineHeight = 21.sp,
                        color = if (entry.done) style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant
                                else style?.text ?: MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (entry.done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                }
            }
        }
    }
    if (adding) PhoneEditDialog(title = tr("待办"), initial = "", style = style, singleLine = true,
        onDismiss = { adding = false },
        onConfirm = { text -> onSave(entries + PhoneEntry(text = text)); adding = false })
    editing?.let { entry ->
        PhoneEditDialog(title = tr("待办"), initial = entry.text, style = style, singleLine = true,
            onDismiss = { editing = null },
            onConfirm = { text ->
                onSave(entries.map { if (it.id == entry.id) it.copy(text = text) else it }); editing = null
            },
            onDelete = { onSave(entries.filterNot { it.id == entry.id }); editing = null })
    }
}

@Composable
private fun PhoneEditDialog(title: String, initial: String, style: AmoreStyle?,
                            singleLine: Boolean = false,
                            onDismiss: () -> Unit, onConfirm: (String) -> Unit,
                            onDelete: (() -> Unit)? = null) {
    var text by remember(initial) { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title, fontFamily = style?.visual?.titleFont) },
        text = {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(),
                placeholder = { Text(tr("写点什么…")) },
                singleLine = singleLine, minLines = if (singleLine) 1 else 4,
                maxLines = if (singleLine) 1 else 8)
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                enabled = text.isNotBlank()) { Text(tr("保存")) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) {
                    Text(tr("删除"), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text(tr("取消")) }
            }
        })
}
