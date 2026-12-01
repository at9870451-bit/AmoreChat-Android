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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AmoreApp(vm: AmoreViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    var models by rememberSaveable { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=LocalFocusManager.current
    val density=LocalDensity.current
    val scope = rememberCoroutineScope()
    val width = minOf(340.dp, LocalConfiguration.current.screenWidthDp.dp * 0.783f)
    BackHandler(enabled = models || (!settings && drawerOpen)) {
        if (models) models = false else drawerOpen=false
    }
    LaunchedEffect(drawerOpen,settings,models) { if(drawerOpen||settings||models) { keyboard?.hide();focus.clearFocus() } }
    AmoreTheme(state.preferences) {
      AppLanguage(state.preferences.language) {
       val speech=rememberSpeechController(state.preferences,state.currentSessionId)
       LaunchedEffect(drawerOpen,settings,models) { if(drawerOpen||settings||models)speech.stop() }
       CompositionLocalProvider(LocalSpeechController provides speech) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                when {
                    models -> ModelsUi(vm, state) { models = false }
                    settings -> SettingsUi(vm, state, onClose = { settings = false })
                    else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        val full=maxWidth
                        val offset by animateDpAsState(if(drawerOpen)width else 0.dp,tween(270),label="drawer")
                        Box(Modifier.width(width).fillMaxHeight()) {
                            HistoryDrawer(vm,state,onSelect={drawerOpen=false},onSettings={settings=true;drawerOpen=false})
                        }
                        var drag by remember { mutableFloatStateOf(0f) }
                        var allowed by remember { mutableStateOf(false) }
                        Surface(color=MaterialTheme.colorScheme.background,
                            shape=RoundedCornerShape(if(drawerOpen)38.dp else 0.dp),
                            modifier=Modifier.offset(x=offset).requiredWidth(full).fillMaxHeight()
                                .padding(vertical=if(drawerOpen)20.dp else 0.dp)
                                .pointerInput(drawerOpen) {
                                    detectHorizontalDragGestures(
                                        onDragStart={ allowed=drawerOpen||it.x<with(density){32.dp.toPx()};drag=0f },
                                        onDragEnd={if(allowed) { if(drag>with(density){80.dp.toPx()})drawerOpen=true; if(drag< -with(density){72.dp.toPx()})drawerOpen=false }},
                                        onHorizontalDrag={change,amount->if(allowed){drag+=amount;change.consume()}})
                                }) {
                            Column(Modifier.fillMaxSize()) {
                                ChatHeader(state,onHistory={drawerOpen=true},onModel={picker=true},onNew=vm::newSession,
                                    onMute={vm.preferences { it.copy(muted=!it.muted) }})
                                Transcript(vm,state,Modifier.weight(1f))
                                Composer(vm,state,onModels={models=true})
                            }
                            if(drawerOpen)Box(Modifier.fillMaxSize().clickable { drawerOpen=false })
                        }
                    }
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
        }
       }
      }
    }
}

@Composable
private fun ChatHeader(state: AppState, onHistory: () -> Unit, onModel: () -> Unit, onNew: () -> Unit, onMute:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(Icons.Outlined.Menu, "打开历史对话", onClick = onHistory)
        TextButton(onClick = onModel, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Text(state.selectedModel?.name ?: "选择模型", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.padding(start = 4.dp).size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ActionIcon(if(state.preferences.muted)Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp, if(state.preferences.muted)"开启朗读" else "静音朗读",onClick=onMute)
        ActionIcon(Icons.Outlined.Edit, "新建对话", enabled = !state.loading && !state.generating, onClick = onNew)
    }
}

@Composable
private fun HistoryDrawer(vm: AmoreViewModel, state: AppState, onSelect: () -> Unit, onSettings: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var rename by remember { mutableStateOf<ChatSession?>(null) }
    var name by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ChatSession?>(null) }
    val sessions by produceState<List<ChatSession>>(emptyList(),state.sessions,query) {
        delay(160)
        value=withContext(Dispatchers.Default) {
            state.sessions.filter { c->query.isBlank() || c.title.contains(query,true) || c.messages.any { it.content.contains(query,true)||it.reasoning.contains(query,true) } }
                .sortedWith(compareByDescending<ChatSession>{it.pinned}.thenByDescending{it.updatedAt})
        }
    }
    val groups=remember(sessions,query) { sessions.groupBy { sessionGroup(it) } }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(tr("搜索标题和正文")) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(12.dp))
        TextButton(onClick = { vm.newSession(); onSelect() }, enabled = !state.generating && !state.loading,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("新对话"))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item(key = "heading") { MutedNote(if (query.isBlank()) "历史对话" else "找到 ${sessions.size} 段对话", Modifier.padding(8.dp)) }
            if (sessions.isEmpty()) item(key = "empty") { MutedNote(if (query.isBlank()) "还没有对话" else "未找到匹配内容", Modifier.padding(12.dp)) }
            groups.forEach { (group,members) ->
              if(query.isBlank())item(key="group-$group") { MutedNote(tr(group),Modifier.padding(start=10.dp,top=14.dp,bottom=4.dp)) }
              items(members, key = { it.id }) { session ->
                var menu by remember { mutableStateOf(false) }
                val active = session.id == state.currentSessionId
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .combinedClickable(enabled = !state.generating, onClick = { val match=session.messages.lastOrNull { it.content.contains(query,true)||it.reasoning.contains(query,true) }; if(query.isNotBlank()&&match!=null)vm.selectSearchResult(session.id,match.id) else vm.selectSession(session.id); onSelect() },
                        onLongClick = { menu = true }).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (session.pinned) Icon(Icons.Outlined.PushPin, "已置顶", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(vertical = 10.dp, horizontal = 4.dp)) {
                        Text(session.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (query.isNotBlank()) {
                            val matched = session.messages.firstOrNull { it.content.contains(query, true) }
                            if (matched != null) MutedNote(matched.content.take(120))
                        } else MutedNote(SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(session.updatedAt)))
                    }
                    Box {
                        ActionIcon(Icons.Outlined.MoreHoriz, "管理对话", enabled = !state.generating, onClick = { menu = true })
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(if (session.pinned) "取消置顶" else "置顶") },
                                onClick = { menu = false; vm.pinSession(session.id) })
                            DropdownMenuItem(text = { Text(tr("重命名")) }, onClick = { menu = false; rename = session; name = session.title })
                            DropdownMenuItem(text = { Text(tr("删除"), color = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; deleting = session })
                        }
                    }
                }
              }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().clickable(onClick = onSettings).heightIn(min = 72.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LocalAvatar(state.preferences.avatarPath)
            Column(Modifier.weight(1f)) {
                Text(state.account?.username ?: "访客", maxLines = 1)
                MutedNote("设置")
            }
            Icon(Icons.Outlined.Settings, "打开设置")
        }
    }
    rename?.let { target ->
        AlertDialog(onDismissRequest = { rename = null }, title = { Text(tr("重命名对话")) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(tr("对话标题")) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameSession(target.id, name.trim()); rename = null },
                enabled = name.isNotBlank() && !state.generating, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("保存")) } },
            dismissButton = { TextButton(onClick = { rename = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("取消")) } })
    }
    deleting?.let { target -> ConfirmAction("删除对话？", "“${target.title}”将从本机移除，无法撤销。", "删除",
        onDismiss = { deleting = null }, destructive = true) { vm.deleteSession(target.id); deleting = null } }
}

private fun sessionGroup(session:ChatSession):String {
    if(session.pinned)return "置顶"
    val today=java.time.LocalDate.now()
    val date=java.time.Instant.ofEpochMilli(session.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val days=java.time.temporal.ChronoUnit.DAYS.between(date,today)
    return when { days<=0->"今天";days==1L->"昨天";days<=7->"7 天内";days<=30->"30 天内";else->"更早" }
}
