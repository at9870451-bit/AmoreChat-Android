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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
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
                        Box(Modifier.width(width).fillMaxHeight().background(MaterialTheme.colorScheme.background).zIndex(if (drawerOpen) 2f else 0f)) {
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
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.68f)),
            modifier = Modifier.size(44.dp).clickable(onClick = onHistory)) {
            Box(contentAlignment = Alignment.Center) { MenuLines(MaterialTheme.colorScheme.onSurface) }
        }
        if (state.current?.messages.orEmpty().isNotEmpty()) {
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clickable(onClick = onModel), contentAlignment = Alignment.CenterStart) {
                Text(state.current?.title ?: "新对话", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontSize = 16.sp, style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground)
            }
        } else Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp),
            modifier = Modifier.height(44.dp).clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.68f), RoundedCornerShape(22.dp))) {
            IconButton(onClick = onMute, modifier = Modifier.size(44.dp)) {
                Icon(if (state.preferences.muted) Icons.Outlined.VolumeOff else Icons.Filled.VolumeUp,
                    if (state.preferences.muted) "开启朗读" else "静音朗读", Modifier.size(19.dp))
            }
            IconButton(onClick = onNew, enabled = !state.loading && !state.generating,
                modifier = Modifier.size(44.dp)) {
                Icon(Icons.Outlined.AddComment, "新建对话", Modifier.size(20.dp))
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
    var query by rememberSaveable { mutableStateOf("") }
    var managing by rememberSaveable { mutableStateOf(false) }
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
        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=12.dp,bottom=6.dp)
            .height(48.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(0.7.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(28.dp)).padding(horizontal=14.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Search,null,tint=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.size(19.dp))
            BasicTextField(query,{query=it},modifier=Modifier.weight(1f),singleLine=true,
                textStyle=MaterialTheme.typography.bodyLarge.copy(color=MaterialTheme.colorScheme.onSurface),
                decorationBox={inner->Box { if(query.isEmpty())Text(tr("搜索对话内容…"),color=MaterialTheme.colorScheme.onSurfaceVariant);inner() }})
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (sessions.isEmpty()) item(key = "empty") { MutedNote(if (query.isBlank()) "还没有对话" else "未找到匹配内容", Modifier.padding(12.dp)) }
            groups.forEach { (group,members) ->
              item(key="group-$group") {
                Row(Modifier.fillMaxWidth().padding(top=14.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
                  Text(tr(group),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                  if(group==groups.keys.first()) IconButton(onClick={managing=!managing},modifier=Modifier.size(44.dp)) {
                      Icon(if(managing) Icons.Outlined.CheckCircle else Icons.Outlined.FormatListBulleted,
                          tr(if(managing) "完成管理" else "管理对话"),Modifier.size(19.dp),
                          tint=MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
              items(members, key = { it.id }) { session ->
                var menu by remember { mutableStateOf(false) }
                val active = session.id == state.currentSessionId
                val swipe = rememberSwipeToDismissBoxState(
                    confirmValueChange = { it == SwipeToDismissBoxValue.EndToStart },
                    positionalThreshold = { it * 0.32f })
                LaunchedEffect(swipe.currentValue) {
                    if (swipe.currentValue == SwipeToDismissBoxValue.EndToStart) {
                        deleting = session; swipe.reset()
                    }
                }
                SwipeToDismissBox(state = swipe, enableDismissFromStartToEnd = false,
                    backgroundContent = {
                        Row(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFE8483F)).padding(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Delete, tr("删除对话"), Modifier.size(22.dp), tint = Color.White)
                        }
                    }) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .combinedClickable(enabled = !state.generating, onClick = { val match=session.messages.lastOrNull { it.content.contains(query,true)||it.reasoning.contains(query,true) }; if(query.isNotBlank()&&match!=null)vm.selectSearchResult(session.id,match.id) else vm.selectSession(session.id); onSelect() },
                        onLongClick = { menu = true }).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (session.pinned) Icon(Icons.Outlined.PushPin, "已置顶", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(vertical = 11.dp, horizontal = 4.dp)) {
                        Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (query.isNotBlank()) {
                            val matched = session.messages.firstOrNull { it.content.contains(query, true) }
                            if (matched != null) MutedNote(matched.content.take(120))
                        }
                    }
                    if (active || managing) Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Outlined.MoreHoriz, tr("管理对话"), Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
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
        }
        Row(Modifier.fillMaxWidth().clickable(onClick = onSettings).heightIn(min = 68.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LocalAvatar(state.preferences.avatarPath, 32.dp)
            Text(state.account?.username ?: "访客", maxLines = 1, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            Icon(Icons.Outlined.MoreHoriz, tr("打开设置"), Modifier.size(21.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
