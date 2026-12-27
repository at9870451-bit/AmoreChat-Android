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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 主题中心两区：「主题」内置十四套角色主题网格（+ 云端/节日限定列表），
 * 「自定义主题」用户自己建的（新建/DIY 编辑器/草稿/当前自定义/我的收藏）。
 * 选中态跨区唯一：当前为自定义（category=diy 或 Operit 自定义叠加）时
 * 内置网格无选中，反之自定义区无选中；默认仍蜜桃云朵。
 */
@Composable
internal fun LegacyThemeGallery(vm: AmoreViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val account = vm.state.collectAsStateWithLifecycle().value.account?.id
    var draft by remember(account) { mutableStateOf<ThemeConfig?>(null) }
    var notice by remember(account) { mutableStateOf<String?>(null) }
    var refreshGeneration by remember { mutableIntStateOf(0) }
    val current = ThemeManager.config
    LaunchedEffect(account, refreshGeneration) { vm.refreshThemes(force = refreshGeneration > 0) }
    // 自定义判定：DIY 编辑器保存为 category=diy；Operit 工作室保存带 operit 叠加。
    val customActive = current.themeCategory == "diy" || current.operit.enabled
    val builtinIds = AmoreStyles.all.map { it.presetId }.toSet()
    val cloudThemes = ThemeManager.gallery.filter { it.id !in builtinIds }
    val savedDraft = remember(account, draft == null) { ThemeManager.draft() }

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
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    SectionCard(tr("当前主题")) {
                        Column(Modifier.padding(12.dp)) {
                            Text(current.themeName ?: tr("默认主题"), style = MaterialTheme.typography.titleMedium)
                            Text(tr(if (customActive) "自定义主题" else "主题"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(enabled = !ThemeManager.busy, onClick = {
                                scope.launch { if (vm.resetTheme()) notice = tr("已恢复默认主题") }
                            }) { Text(tr("恢复默认")) }
                        }
                    }
                }
                // ---- 一区：主题（内置十四套网格） ----
                item { ThemeSectionTitle(tr("主题")) }
                items(AmoreStyles.all.chunked(2), key = { row -> row.first().category }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { style ->
                            val name = ThemeManager.gallery.firstOrNull { it.id == style.presetId }?.name
                                ?: categoryLabel(style.category)
                            val selected = !customActive && current.themeCategory == style.category
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                                    .background(Brush.linearGradient(style.gradientStops.map { it.second }))
                                    .border(if (selected) 2.5.dp else 1.dp,
                                        if (selected) style.primary else style.dash.copy(alpha = 0.6f),
                                        RoundedCornerShape(20.dp))
                                    .clickable(enabled = !ThemeManager.busy && !selected) {
                                        scope.launch {
                                            if (vm.applyTheme(style.presetId)) notice = tr("已应用：") + name
                                        }
                                    }
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AmoreSticker(style.heroRes, 72.dp)
                                Text(name, color = style.text, fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(tr(if (selected) "使用中 ✓" else "使用"),
                                    color = if (selected) style.accentText else style.muted,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (cloudThemes.isNotEmpty()) {
                    item { ThemeSectionTitle(tr("云端 / 节日限定")) }
                    items(cloudThemes, key = { it.id }) { theme ->
                        ThemeSummaryCard(theme,
                            selected = !customActive && current.themeId == theme.id,
                            favorite = ThemeManager.favorites.any { it.id == theme.id },
                            onApply = { scope.launch { if (vm.applyTheme(theme.id)) notice = tr("已应用：") + theme.name } },
                            onFavorite = { scope.launch { vm.favoriteTheme(theme) } })
                    }
                }
                // ---- 二区：自定义主题（用户自己建的） ----
                item { ThemeSectionTitle(tr("自定义主题")) }
                item {
                    SectionCard(tr("我的自定义")) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (customActive) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text((current.themeName ?: tr("我的主题")) + " · " + tr("使用中 ✓"),
                                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { draft = current; notice = null }) { Text(tr("编辑")) }
                            }
                            Button(onClick = { draft = savedDraft ?: current; notice = null },
                                modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text(tr("新建主题"))
                            }
                            if (savedDraft != null) OutlinedButton(
                                onClick = { draft = savedDraft; notice = null },
                                modifier = Modifier.fillMaxWidth()) { Text(tr("继续编辑草稿")) }
                            Text(tr("DIY 编辑器可改颜色、气泡、输入栏并导入图片，保存后在本机应用。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item { ThemeSectionTitle(tr("我的收藏")) }
                if (ThemeManager.favorites.isEmpty())
                    item { MutedNote(tr("尚无收藏，可保存自己的主题草稿。")) }
                // 收藏里的内置主题选中态只在上方网格显示，保证跨区唯一。
                items(ThemeManager.favorites, key = { it.id }) { theme ->
                    ThemeSummaryCard(theme,
                        selected = !customActive && theme.id !in builtinIds && current.themeId == theme.id,
                        favorite = true,
                        onApply = { scope.launch { if (vm.applyTheme(theme.id)) notice = tr("已应用：") + theme.name } },
                        onFavorite = { scope.launch { vm.favoriteTheme(theme) } })
                }
            }
        }
    }
}

@Composable
private fun ThemeSectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun ThemeSummaryCard(theme: ThemeSummary, selected: Boolean, favorite: Boolean,
                             onApply: () -> Unit, onFavorite: () -> Unit) {
    ThemeSurface(ThemeManager.config.cards, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.surfaceContainer, 16f,
        dashed = AmoreStyles.forConfig(ThemeManager.config) != null) {
        Column(Modifier.fillMaxWidth()) {
            theme.previewUrl?.let { reference ->
                ThemeImage(reference, Modifier.fillMaxWidth().height(116.dp))
            }
            Column(Modifier.padding(12.dp)) {
                Text(theme.name, style = MaterialTheme.typography.titleMedium)
                Text("v${theme.version} · ${categoryLabel(theme.category)}${if (theme.id < 0) " · ${tr("本机预设")}" else ""}",
                    style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(enabled = !ThemeManager.busy && !selected, onClick = onApply) {
                        Text(tr(if (selected) "使用中 ✓" else "使用"))
                    }
                    TextButton(enabled = !ThemeManager.busy, onClick = onFavorite) {
                        Text(tr(if (favorite) "取消收藏" else "收藏"))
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
    val buttons = input.child("buttons")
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
                    // 单行胶囊预览：左 +、中间输入、右麦克风/发送（深度思考/智能搜索已内置，无胶囊按钮）。
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ThemeControlButton(buttons.child("attach"), Icons.Outlined.Add, tr("附件预览"), true, {})
                        Box(Modifier.weight(1f)) { ThemeInputField(draft, { draft = it }, input) }
                        if (draft.isBlank())
                            ThemeControlButton(buttons.child("voice"), Icons.Outlined.Mic, tr("语音预览"), true, {})
                        else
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
    "summer" -> "夏日"; "festival" -> "节日限定"; "diy" -> "用户 DIY"; "amore-pink" -> "粉蓝梦境"; "amore-yujie" -> "玫瑰夜幕"
    "amore-shaonian" -> "少年·清风"; "amore-guofeng" -> "国风·青竹"; "amore-cyber" -> "赛博·霓虹"; "amore-senxi" -> "森系·精灵"
    "amore-bazong" -> "霸总·夜幕"; "amore-yangguang" -> "阳光·学长"; "amore-gongzi" -> "公子·竹影"; "amore-cyberboy" -> "赛博·少年"
    "amore-knight" -> "骑士·银辉"; "amore-vampire" -> "血族·夜宴"; "amore-doctor" -> "医生·温柔"; "amore-esports" -> "电竞·少年"; else -> code
})
