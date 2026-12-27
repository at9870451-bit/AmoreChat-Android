package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Public market. List/download anonymous; upload requires the existing account. */
@Composable
internal fun MarketScreen(vm: AmoreViewModel, state: AppState, onClose: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var items by remember { mutableStateOf<List<MarketItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(25L * 1024 * 1024) }
    var uploadUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var detail by remember { mutableStateOf<MarketItem?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) uploadUri = uri
    }
    LaunchedEffect(Unit) { runCatching { vm.marketLimit() }.onSuccess { limit = it } }
    LaunchedEffect(kind, query) {
        delay(160); loading = true; error = ""
        runCatching { vm.marketItems(kind.takeIf { it.isNotBlank() }?.let { MarketKind.from(it) }, query) }
            .onSuccess { items = it }
            .onFailure { error = it.message ?: "市场加载失败。" }
        loading = false
    }

    val pink = amorePinkActive()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (pink) AmorePinkBackground(Modifier.fillMaxSize())
    Column(Modifier.fillMaxSize()
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.ArrowBack, tr("关闭市场"),
                tint = if (pink) AmorePink.accentText else Color.Unspecified) }
            Text(tr("人设与世界书市场"), Modifier.weight(1f), fontSize = 18.sp,
                fontWeight = if (pink) FontWeight.Bold else null,
                color = if (pink) AmorePink.text else Color.Unspecified)
            IconButton(onClick = {
                focus.clearFocus(); keyboard?.hide()
                picker.launch("*/*")
            }) { Icon(Icons.Outlined.UploadFile, tr("上传人设或世界书"),
                tint = if (pink) AmorePink.accentText else Color.Unspecified) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("" to "全部", "PERSONA" to "人设", "WORLDBOOK" to "世界书", "OTHER" to "其他").forEach { (value, label) ->
                if (pink) {
                    val selected = kind == value
                    Box(Modifier.clip(CircleShape)
                        .background(if (selected) AmorePink.primary else AmorePink.card.copy(alpha = 0.96f))
                        .then(if (selected) Modifier else Modifier.amorePinkDashed(50.dp))
                        .clickable { kind = value }
                        .padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(label, fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else null,
                            color = if (selected) Color.White else AmorePink.accentText)
                    }
                } else {
                    FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(label) })
                }
            }
        }
        OutlinedTextField(query, { query = it }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
                .then(if (pink) Modifier.amorePinkDashed(50.dp) else Modifier),
            shape = if (pink) CircleShape else OutlinedTextFieldDefaults.shape,
            colors = if (pink) OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White.copy(alpha = 0.96f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.96f),
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedTextColor = AmorePink.text,
                unfocusedTextColor = AmorePink.text,
                cursorColor = AmorePink.primary,
            ) else OutlinedTextFieldDefaults.colors(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); keyboard?.hide() }),
            placeholder = { Text(tr("搜索标题、说明或文件名"),
                color = if (pink) AmorePink.muted else Color.Unspecified) },
            leadingIcon = { Icon(Icons.Outlined.Search, null,
                tint = if (pink) AmorePink.accentText else Color.Unspecified) },
            trailingIcon = if (pink && query.isNotEmpty()) {
                { IconButton(onClick = { query = "" }) {
                    Icon(Icons.Outlined.Close, tr("清除搜索"), tint = AmorePink.muted) } }
            } else null)
        if (error.isNotBlank()) Text(error, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
        if (loading) Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else if (items.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(tr("暂无公开内容，可以上传自己的第一份人设或世界书。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { item ->
                if (pink) {
                    Row(Modifier.fillMaxWidth().amorePinkCard(24.dp)
                        .clip(RoundedCornerShape(24.dp)).clickable { detail = item }
                        .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AmorePinkIconCircle(
                            when (item.kind) {
                                MarketKind.PERSONA -> Icons.Outlined.Face
                                MarketKind.WORLDBOOK -> Icons.Outlined.MenuBook
                                MarketKind.OTHER -> Icons.Outlined.Folder
                            },
                            when (item.kind) {
                                MarketKind.PERSONA -> 0
                                MarketKind.WORLDBOOK -> 1
                                MarketKind.OTHER -> 2
                            })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(item.title, Modifier.weight(1f), fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold, color = AmorePink.text,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.width(8.dp))
                                Text(formatBytes(item.sizeBytes), fontSize = 12.sp, color = AmorePink.muted)
                            }
                            if (item.description.isNotBlank()) Text(item.description, fontSize = 13.sp,
                                color = AmorePink.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.clip(CircleShape)
                                    .background(AmorePink.primary.copy(alpha = 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                    Text(item.kind.label, fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold, color = AmorePink.accentText)
                                }
                                Text("${item.owner} · ${item.createdAt.take(10)}", fontSize = 12.sp,
                                    color = AmorePink.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().clickable { detail = item }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row {
                            Text(item.kind.label, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.weight(1f))
                            Text(formatBytes(item.sizeBytes), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(item.title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (item.description.isNotBlank()) Text(item.description, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${item.owner} · ${item.createdAt.take(10)}", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                }
            }
        }
    }
    }
    uploadUri?.let { uri ->
        MarketUploadDialog(uri, limit, onDismiss = { uploadUri = null }, upload = { parsed, title, description ->
            vm.marketUpload(uri, parsed, title, description)
        }) { uploadUri = null }
    }
    detail?.let { item ->
        MarketDetailDialog(vm, state, item, onDismiss = { detail = null },
            onDeleted = { detail = null; items = items.filterNot { it.id == item.id } })
    }
}

@Composable
private fun MarketDetailDialog(vm: AmoreViewModel, state: AppState, item: MarketItem,
                               onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<((android.net.Uri?) -> Unit)?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) pendingAction?.let { it(uri) }
    }
    val signedIn = state.account != null

    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true; error = ""; notice = ""
        scope.launch {
            try { notice = block() } catch (e: Exception) { error = e.message ?: "操作失败。" }
            busy = false
        }
    }

    val pink = amorePinkActive()
    val pink = amorePinkActive()
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(if (pink) 24.dp else 28.dp),
        containerColor = if (pink) AmorePink.card else MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = if (pink) AmorePink.text else Color.Unspecified,
        textContentColor = if (pink) AmorePink.text else Color.Unspecified,
        confirmButton = {},
        shape = RoundedCornerShape(if (pink) 24.dp else 28.dp),
        containerColor = if (pink) AmorePink.card else MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = if (pink) AmorePink.text else Color.Unspecified,
        textContentColor = if (pink) AmorePink.text else Color.Unspecified,
        title = { Text(item.title, maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${item.kind.label} · ${formatBytes(item.sizeBytes)} · ${item.owner}", fontSize = 13.sp)
                if (item.description.isNotBlank()) Text(item.description)
                Text("文件：${item.fileName}", fontSize = 13.sp)
                Text("SHA-256：${item.sha256.take(24)}…", fontSize = 12.sp)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(onClick = {
                    pendingAction = { uri ->
                        if (uri != null) run { vm.marketDownload(item, uri); "已保存到所选位置。" }
                    }
                    save.launch(item.fileName)
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("保存到本地")) }
                Button(onClick = {
                    run { val text = vm.marketText(item); vm.injectMarketContext(text, item.title); "已注入当前会话。" }
                }, enabled = !busy && state.currentSessionId.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.currentSessionId.isBlank()) tr("注入当前会话（暂无会话）") else tr("注入当前会话"))
                }
                OutlinedButton(onClick = { history = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("选择历史会话注入")) }
                Button(onClick = {
                    run { val text = vm.marketText(item); vm.newSessionWithMarket(text, item.title); "已新建会话并注入。" }; onDismiss()
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("一键注入新会话")) }
                if (signedIn) OutlinedButton(onClick = { deleting = true }, enabled = !busy) { Text(tr("删除自己上传的内容")) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("关闭")) } })

    if (history) Dialog(onDismissRequest = { history = false }) {
        Surface(shape = RoundedCornerShape(20.dp),
            color = if (pink) AmorePink.card else MaterialTheme.colorScheme.surface,
            modifier = if (pink) Modifier.amorePinkDashed(20.dp) else Modifier) {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(12.dp)) {
                Text(tr("选择要注入的会话"), fontSize = 17.sp, modifier = Modifier.padding(8.dp))
                LazyColumn(Modifier.weight(1f, false)) {
                    items(state.sessions, key = { it.id }) { session ->
                        Column(Modifier.fillMaxWidth().clickable {
                            history = false
                            run { val text = vm.marketText(item); vm.injectMarketContext(text, item.title, session.id); "已注入所选会话。" }
                        }.padding(12.dp)) {
                            Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(session.messages.size.toString() + " 条消息", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                TextButton(onClick = { history = false }, modifier = Modifier.align(Alignment.End)) { Text(tr("取消")) }
            }
        }
    }
    if (deleting) ConfirmAction(tr("删除这条市场内容？"), tr("文件会同时删除，无法恢复。"), tr("删除"), onDismiss = { deleting = false }) {
        deleting = false
        run { vm.marketDelete(item.id); onDeleted(); "已删除。" }
    }
}

@Composable
private fun MarketUploadDialog(uri: android.net.Uri, limit: Long, onDismiss: () -> Unit,
                               upload: suspend (MarketKind, String, String) -> MarketItem,
                               onUploaded: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(MarketKind.PERSONA) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(uri) {
        runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0).substringBeforeLast('.') else ""
            }
        }.onSuccess { if (!it.isNullOrBlank()) title = it.take(120) }
    }
    val pink = amorePinkActive()
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(if (pink) 24.dp else 28.dp),
        containerColor = if (pink) AmorePink.card else MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = if (pink) AmorePink.text else Color.Unspecified,
        textContentColor = if (pink) AmorePink.text else Color.Unspecified,
        confirmButton = {
        TextButton(onClick = {
            if (title.trim().isBlank()) return@TextButton
            busy = true; error = ""
            scope.launch {
                try { upload(kind, title, description); onUploaded() } catch (e: Exception) { error = e.message ?: "上传失败。" }
                busy = false
            }
        }, enabled = !busy && title.trim().isNotBlank()) { Text(tr("上传")) }
    }, dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("取消")) } },
        title = { Text(tr("上传到市场")) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${tr("类型")} / ${tr("上限")} ${formatBytes(limit)}", fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MarketKind.entries.forEach { value ->
                        FilterChip(kind == value, { kind = value }, label = { Text(value.label) },
                            colors = if (pink) FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmorePink.primary,
                                selectedLabelColor = Color.White,
                                containerColor = AmorePink.card,
                                labelColor = AmorePink.accentText) else FilterChipDefaults.filterChipColors())
                    }
                }
                OutlinedTextField(title, { if (it.length <= 120) title = it }, label = { Text(tr("标题")) }, singleLine = true)
                OutlinedTextField(description, { if (it.length <= 1000) description = it }, label = { Text(tr("说明（可选）")) }, maxLines = 4)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        })
}

private fun formatBytes(value: Long): String = when {
    value >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", value / 1024.0 / 1024.0)
    value >= 1024 -> String.format(Locale.US, "%.1f KB", value / 1024.0)
    else -> "$value B"
}
