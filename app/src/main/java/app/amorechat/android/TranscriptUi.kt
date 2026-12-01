@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.amorechat.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun Transcript(vm: AmoreViewModel, state: AppState, modifier: Modifier = Modifier) {
    val messages = state.current?.messages.orEmpty()
    val session = state.currentSessionId
    val list = rememberLazyListState(initialFirstVisibleItemIndex = messages.size)
    var follow by remember(session) { mutableStateOf(true) }
    val nearBottom by remember { derivedStateOf { !list.canScrollForward } }
    val scope = rememberCoroutineScope()
    val scrollConnection = remember(session) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) follow = false
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y < 0f && !list.canScrollForward) follow = true
                return Offset.Zero
            }
        }
    }
    val last = messages.lastOrNull()
    val viewport = list.layoutInfo.viewportEndOffset
    LaunchedEffect(session) {
        follow = true
        if (messages.isNotEmpty()) list.scrollToItem(messages.size)
    }
    LaunchedEffect(last?.id, last?.content?.length, last?.reasoning?.length, state.generating, viewport) {
        if (follow && !list.isScrollInProgress && messages.isNotEmpty()) list.scrollToItem(messages.size)
    }
    Box(modifier.fillMaxWidth()) {
        if (messages.isEmpty()) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Text("🐋", fontSize = 38.sp)
                Text("你好，有什么我能帮你的吗？", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                if (state.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        } else LazyColumn(state = list, modifier = Modifier.fillMaxSize().nestedScroll(scrollConnection),
            contentPadding = PaddingValues(start = 22.dp, end = 20.dp, top = 22.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            itemsIndexed(messages, key = { _, m -> m.id }, contentType = { _, m -> m.role }) { index, message ->
                MessageUi(vm, state, message, active = state.generating && index == messages.lastIndex)
            }
            item(key = "transcript-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if (!nearBottom && messages.isNotEmpty()) {
            FilledTonalButton(onClick = { follow = true; scope.launch { list.animateScrollToItem(messages.size) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.ArrowDownward, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("跳到最新")
            }
        }
    }
}

@Composable
private fun MessageUi(vm: AmoreViewModel, state: AppState, message: ChatMessage, active: Boolean) {
    val context = LocalContext.current
    val user = message.role == "user"
    var menu by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var branch by remember { mutableStateOf(false) }
    var reasoning by rememberSaveable(message.id) { mutableStateOf(!state.preferences.foldReasoning || active) }
    LaunchedEffect(active, state.preferences.foldReasoning) {
        if (!active && state.preferences.foldReasoning) reasoning = false
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Column(Modifier.widthIn(max = if (user) 300.dp else 780.dp).then(
            if (user) Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).combinedClickable(
                    onClick = {}, onLongClick = { menu = true }).padding(horizontal = 16.dp, vertical = 12.dp)
            else Modifier.fillMaxWidth()
        ), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!user && message.reasoning.isNotBlank()) {
                TextButton(onClick = { reasoning = !reasoning }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp)); Text(if (active) "思考中" else "思考过程")
                    Icon(if (reasoning) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
                if (reasoning) SelectionContainer {
                    Text(message.reasoning, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(start = 12.dp).border(width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(8.dp)).padding(12.dp))
                }
            }
            if (message.content.isNotBlank()) {
                if (user) Text(message.content, style = MaterialTheme.typography.bodyLarge)
                else MessageText(message.content)
            }
            message.attachments.forEach { attachment ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (attachment.mime.startsWith("image/")) Icons.Outlined.Image else Icons.Outlined.Description,
                        null, Modifier.size(18.dp))
                    Text(attachment.name + if (attachment.missing) "（本机文件缺失）" else "", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (active && message.content.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); MutedNote("正在回复…")
                }
            }
        }
        if (message.failure.isNotBlank() || message.status in setOf("failed", "error", "interrupted")) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.padding(top = 10.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(message.failure.ifBlank { "回复已中断，已有内容已保留。" },
                        color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    if (!user) TextButton(onClick = { vm.continueReply(message.id) }, enabled = !state.generating,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("继续回复") }
                }
            }
        }
        if (message.sources.isNotEmpty()) {
            Column(Modifier.padding(top = 10.dp)) {
                MutedNote("参考来源 · 点击将在浏览器打开")
                message.sources.forEachIndexed { index, source ->
                    TextButton(onClick = { openHttps(context, source.url) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("${index + 1}. ${source.title.ifBlank { source.url }}")
                    }
                }
            }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Icons.Outlined.ContentCopy, "复制消息", enabled = message.content.isNotEmpty()) {
                copyText(context, message.content)
            }
            ActionIcon(Icons.Outlined.Share, "分享消息", enabled = message.content.isNotEmpty()) {
                shareText(context, message.content)
            }
            ActionIcon(Icons.Outlined.TextFields, "选择消息文本", enabled = message.content.isNotEmpty()) { selection = true }
            Box {
                ActionIcon(Icons.Outlined.MoreHoriz, "更多消息操作") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    if (user) DropdownMenuItem(text = { Text("从这里重新执行（新分支）") }, enabled = !state.generating,
                        onClick = { menu = false; branch = true })
                    else {
                        DropdownMenuItem(text = { Text("重新生成") }, enabled = !state.generating,
                            onClick = { menu = false; vm.regenerate(message.id) })
                        DropdownMenuItem(text = { Text("继续回复") }, enabled = !state.generating,
                            onClick = { menu = false; vm.continueReply(message.id) })
                    }
                    DropdownMenuItem(text = { Text("删除此条及后续", color = MaterialTheme.colorScheme.error) },
                        enabled = !state.generating, onClick = { menu = false; delete = true })
                }
            }
        }
    }
    if (selection) AlertDialog(onDismissRequest = { selection = false }, title = { Text("选择文本") }, text = {
        SelectionContainer { Text(message.content, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) }
    }, confirmButton = { TextButton(onClick = { selection = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("完成") } })
    if (branch) ConfirmAction("创建新分支？", "将从这条用户消息重新发送，原对话保留。此操作会请求当前模型。", "重新执行",
        onDismiss = { branch = false }) { branch = false; vm.reexecute(message.id) }
    if (delete) ConfirmAction("删除消息？", "此消息及其后的本机消息会被删除，无法撤销。", "删除",
        onDismiss = { delete = false }, destructive = true) { delete = false; vm.deleteFrom(message.id) }
}

/** A deliberately small renderer: native selectable text and fenced code, not full Markdown/LaTeX. */
@Composable
private fun MessageText(content: String) {
    val parts = remember(content) { content.split("```") }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            parts.forEachIndexed { index, part ->
                if (part.isNotEmpty()) {
                    if (index % 2 == 0) Text(part.trim('\n'), style = MaterialTheme.typography.bodyLarge,
                        lineHeight = 26.sp)
                    else Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Text(part.trim('\n'), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(14.dp))
                    }
                }
            }
        }
    }
}
