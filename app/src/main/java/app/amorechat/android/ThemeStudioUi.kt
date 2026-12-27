package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LegacyThemeGallery(vm: AmoreViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val account = vm.state.collectAsStateWithLifecycle().value.account?.id
    var draft by remember(account) { mutableStateOf<ThemeConfig?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var notice by remember(account) { mutableStateOf<String?>(null) }
    var refreshGeneration by remember { mutableIntStateOf(0) }
    val current = ThemeManager.config
    LaunchedEffect(account, refreshGeneration) { vm.refreshThemes(force = refreshGeneration > 0) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("主题中心"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { refreshGeneration++ }, enabled = !ThemeManager.busy) { Text(tr("刷新云端目录")) }
                TextButton(onClick = onClose) { Text(tr("关闭")) }
            }
            if (ThemeManager.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            (ThemeManager.lastError ?: notice)?.let {
                Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val editor = draft
            if (editor != null) ThemeEditor(vm, editor, { draft = it }, { draft = null }, account != null)
            else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("官方广场", "节日限定", "我的主题").forEachIndexed { index, label ->
                        FilterChip(selected = tab == index, onClick = { tab = index }, label = { Text(tr(label)) })
                    }
                }
                val models = when (tab) {
                    1 -> ThemeManager.gallery.filter { it.festival }
                    2 -> ThemeManager.favorites
                    else -> ThemeManager.gallery
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        SectionCard(tr("当前主题")) {
                            Column(Modifier.padding(12.dp)) {
                                Text(current.themeName ?: tr("默认主题"), style = MaterialTheme.typography.titleMedium)
                                Row(Modifier.horizontalScroll(rememberScrollState())) {
                                    TextButton(onClick = { draft = ThemeManager.draft() ?: current; notice = null }) { Text(tr("DIY 编辑器")) }
                                    TextButton(enabled = !ThemeManager.busy, onClick = {
                                        scope.launch { if (vm.resetTheme()) notice = tr("已恢复默认主题") }
                                    }) { Text(tr("恢复默认")) }
                                }
                            }
                        }
                    }
                    if (models.isEmpty()) item { MutedNote(tr(if (tab == 2) "尚无收藏，可保存自己的主题草稿。" else "暂无可用在线主题。")) }
                    items(models, key = { it.id }) { theme ->
                        ThemeSurface(current.cards, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.surfaceContainer, 16f,
                            dashed = AmorePink.isActive(current)) {
                            Column(Modifier.fillMaxWidth()) {
                                theme.previewUrl?.let { reference ->
                                    ThemeImage(reference, Modifier.fillMaxWidth().height(116.dp))
                                }
                                Column(Modifier.padding(12.dp)) {
                                    Text(theme.name, style = MaterialTheme.typography.titleMedium)
                                    Text("v${theme.version} · ${categoryLabel(theme.category)}${if (theme.id < 0) " · ${tr("本机预设")}" else ""}", style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        TextButton(enabled = !ThemeManager.busy && current.themeId != theme.id, onClick = {
                                            scope.launch { if (vm.applyTheme(theme.id)) notice = tr("已应用：") + theme.name }
                                        }) { Text(tr(if (current.themeId == theme.id) "使用中" else "使用")) }
                                        TextButton(enabled = !ThemeManager.busy, onClick = {
                                            scope.launch { vm.favoriteTheme(theme) }
                                        }) { Text(tr(if (ThemeManager.favorites.any { it.id == theme.id }) "取消收藏" else "收藏")) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThemeChatPreview(config: ThemeConfig, mode: String) {
    val palette = MaterialTheme.colorScheme
    val input = config.input(mode)
    var draft by remember { mutableStateOf("") }
    var think by remember { mutableStateOf(true) }
    var search by remember { mutableStateOf(false) }
    val buttons = input.child("buttons")
    val labels = input.child("labels")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))) {
        ThemeBackground(config.page("chat"), Modifier.matchParentSize(), palette.background, config.assets.text("background"), config)
        ThemeAmbient(Modifier.matchParentSize(), config)
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            val nav = config.navigation
            ThemeSurface(nav.over(config.glass), Modifier.fillMaxWidth(), palette.surface, 12f) {
                Text(tr("聊天预览"), Modifier.padding(10.dp), fontSize = (nav.number("titleSize", 10f..36f) ?: 16f).sp,
                    color = nav.color("fg", palette.onSurface))
            }
            PreviewBubble(config.userBubble, "你好，今天聊点什么？", Modifier.align(Alignment.End), palette.primaryContainer)
            PreviewBubble(config.assistantBubble, "你好！这条消息只用于预览。", Modifier, palette.surfaceContainer)
            ThemeSurface(input, Modifier.fillMaxWidth(), palette.surface, 23f, palette.outline, 0.7f) {
                Column(Modifier.padding(horizontal = (input.number("paddingX", 0f..64f) ?: 10f).coerceAtMost(22f).dp,
                    vertical = (input.number("paddingY", 0f..64f) ?: 6f).coerceAtMost(20f).dp)) {
                    ThemeInputField(draft, { draft = it }, input)
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        ThemeModeChip(tr("深度思考"), Icons.Outlined.AutoAwesome, think, true, labels.child("thinking"), buttons.child("thinking")) { think = !think }
                        ThemeModeChip(tr("智能搜索"), Icons.Outlined.Language, search, true, labels.child("search"), buttons.child("search")) { search = !search }
                        ThemeControlButton(buttons.child("attach"), Icons.Outlined.Add, tr("附件预览"), true, {})
                        ThemeControlButton(buttons.child("voice"), Icons.Outlined.Mic, tr("语音预览"), true, {})
                        ThemeControlButton(buttons.child("send"), Icons.Outlined.ArrowUpward, tr("发送外观预览"), true, {},
                            input.color("sendBg", palette.primary), input.color("sendFg", palette.onPrimary), 0f)
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewBubble(style: ThemeStyle, content: String, modifier: Modifier, fallback: Color) {
    val ratio = style.number("maxWidthRatio", 0.35f..1f) ?: 0.8f
    ThemeSurface(style, modifier.widthIn(max = (590f * ratio).dp), fallback, 18f) {
        Text(tr(content), Modifier.padding(horizontal = (style.number("paddingX", 0f..64f) ?: 12f).dp,
            vertical = (style.number("paddingY", 0f..64f) ?: 8f).dp), color = style.color("fg", MaterialTheme.colorScheme.onSurface),
            fontSize = (style.number("fontSize", 10f..36f) ?: 16f).sp, fontWeight = style.weight())
    }
}

private fun categoryLabel(code: String) = tr(when (code) {
    "official" -> "官方"; "christmas" -> "圣诞节"; "spring" -> "春节"; "valentine" -> "情人节"
    "summer" -> "夏日"; "festival" -> "节日限定"; "diy" -> "用户 DIY"; "amore-pink" -> "粉蓝梦境"; else -> code
})
