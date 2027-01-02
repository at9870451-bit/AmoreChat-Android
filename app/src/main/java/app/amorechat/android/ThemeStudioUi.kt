@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.amorechat.android

import androidx.activity.compose.BackHandler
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
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 主题中心两区：「主题」内置十四套角色主题网格（+ 云端/节日限定列表），
 * 「自定义主题」用户自己建的（新建/DIY 编辑器/草稿/当前自定义/我的收藏）。
 * 选中态跨区唯一：当前为自定义（category=diy 或 Operit 自定义叠加）时
 * 内置网格无选中，反之自定义区无选中；默认仍蜜桃云朵。
 */
@Composable
internal fun LegacyThemeGallery(vm: AmoreViewModel, onClose: () -> Unit,
                                onEditCustom: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val appState = vm.state.collectAsStateWithLifecycle().value
    val account = appState.account?.id
    var draft by remember(account) { mutableStateOf<ThemeConfig?>(null) }
    var notice by remember(account) { mutableStateOf<String?>(null) }
    var refreshGeneration by remember { mutableIntStateOf(0) }
    var showCloud by remember { mutableStateOf(false) }
    var showAiTheme by remember { mutableStateOf(false) }
    val aiThemeContext = LocalContext.current
    var aiThemes by remember(account) { mutableStateOf(loadAiThemes(aiThemeContext)) }
    BackHandler(enabled = showCloud) { showCloud = false }
    val current = ThemeManager.config
    LaunchedEffect(account, refreshGeneration) { vm.refreshThemes(force = refreshGeneration > 0) }
    // 自定义判定：DIY 编辑器保存为 category=diy；Operit 工作室保存带 operit 叠加。
    val customActive = current.themeCategory == "diy" || current.operit.enabled
    val builtinIds = AmoreStyles.all.map { it.presetId }.toSet()
    val cloudThemes = ThemeManager.gallery.filter { it.id !in builtinIds }
    val savedDraft = remember(account, draft == null) { ThemeManager.draft() }

    if (showAiTheme) AiThemeEditDialog(vm = vm, base = current,
        onDismiss = { showAiTheme = false },
        onTheme = { cfg ->
            scope.launch {
                if (vm.saveCustomTheme(cfg)) {
                    val entry = (cfg.themeName ?: "AI 主题") to cfg.toJson().toString()
                    aiThemes = (listOf(entry) + aiThemes.filterNot { it.first == entry.first }).take(12)
                    saveAiThemes(aiThemeContext, aiThemes)
                    notice = tr("已应用：") + entry.first
                    showAiTheme = false
                } else notice = ThemeManager.lastError ?: tr("AI 主题应用失败，请重试。")
            }
        })
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Box(Modifier.fillMaxSize()) {
        amoreStyle()?.let { AmoreThemedBackground(it, Modifier.matchParentSize()) }
        Column(Modifier.fillMaxSize()) {
            // iOS 工具栏：左「关闭」、中「主题中心」、右「恢复默认」。
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (showCloud) showCloud = false else onClose() }) {
                    Text(tr(if (showCloud) "返回" else "关闭"))
                }
                Text(tr("主题中心"), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
                TextButton(enabled = !ThemeManager.busy, onClick = {
                    scope.launch { if (vm.resetTheme()) notice = tr("已恢复默认主题") }
                }) { Text(tr("恢复默认")) }
            }
            if (ThemeManager.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            (ThemeManager.lastError ?: notice)?.let {
                Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val editor = draft
            if (editor != null) ThemeEditor(vm, editor, { draft = it }, { draft = null }, account != null)
            else if (showCloud) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { ThemeSectionTitle(tr("云主题与收藏"), tr("云端 / 节日限定")) }
                if (cloudThemes.isEmpty()) item { MutedNote(tr("暂无云主题。")) }
                items(cloudThemes, key = { "cloud-" + it.id }) { theme ->
                    ThemeSummaryCard(theme,
                        selected = !customActive && current.themeId == theme.id,
                        favorite = ThemeManager.favorites.any { it.id == theme.id },
                        onApply = { scope.launch { if (vm.applyTheme(theme.id)) notice = tr("已应用：") + theme.name } },
                        onFavorite = { scope.launch { vm.favoriteTheme(theme) } })
                }
            }
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Palette, null, Modifier.size(20.dp),
                            tint = amoreStyle()?.accentText ?: MaterialTheme.colorScheme.primary)
                        Text(renderTheme().themeName ?: tr("默认主题"),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
                    }
                }
                // DeepSeek 外观三档：浅色 / 深色 / 跟随系统，与设置页同一
                // preferences.appearance 持久化，只切深浅不卸主题。
                if (current.themeCategory == "amore-deepseek") item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("外观"), style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("light", "dark", "system").forEach { mode ->
                                val selected = appState.preferences.appearance == mode
                                Box(Modifier.weight(1f).clip(RoundedCornerShape(50))
                                    .background(if (selected) Color(0xFF4D6BFE)
                                        else amoreStyle()?.card ?: MaterialTheme.colorScheme.surfaceContainer)
                                    .border(1.dp, if (selected) Color(0xFF4D6BFE)
                                        else amoreStyle()?.dash ?: MaterialTheme.colorScheme.outline,
                                        RoundedCornerShape(50))
                                    .clickable { vm.selectAppearance(mode) }
                                    .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(tr(appearanceName(mode)),
                                        color = if (selected) Color.White
                                            else amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                // ---- 一区：主题（内置十四套网格） ----
                item { ThemeSectionTitle(tr("主题"), tr("内置主题"), "${AmoreStyles.all.size} 个") }
                items(AmoreStyles.all.chunked(2), key = { row -> row.first().category }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { baseStyle ->
                            // DeepSeek 预览跟当前三档走：浅色白底、深色 #111111。
                            val style = if (baseStyle.category == "amore-deepseek")
                                AmoreStyles.deepSeek(appearanceIsDark(
                                    appState.preferences.appearance,
                                    androidx.compose.foundation.isSystemInDarkTheme()))
                                else baseStyle
                            val name = ThemeManager.gallery.firstOrNull { it.id == style.presetId }?.name
                                ?: categoryLabel(style.category)
                            val selected = !customActive && current.themeCategory == style.category
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(20.dp))
                                    .background(style.card.copy(alpha = style.cardAlpha))
                                    .then(if (selected) Modifier.border(2.5.dp, style.dash, RoundedCornerShape(20.dp))
                                          else Modifier.amoreThemedDashed(style, 20.dp))
                                    .clickable(enabled = !ThemeManager.busy && !selected) {
                                        scope.launch {
                                            if (vm.applyTheme(style.presetId)) notice = tr("已应用：") + name
                                        }
                                    }
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // iOS 预览区：主题渐变底高 110、主图高 96、圆角 14。
                                Box(Modifier.fillMaxWidth().height(110.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Brush.linearGradient(style.gradientStops.map { it.second })),
                                    contentAlignment = Alignment.Center) {
                                    AmoreSticker(style.heroRes, stickerWidth(style.heroRes, 150.dp, 96.dp))
                                }
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(name, color = style.text, fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                        modifier = Modifier.weight(1f, fill = false))
                                    if (style.category == AmorePink.CATEGORY) Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(style.primaryContainer)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)) {
                                        Text(tr("默认"), fontSize = 11.sp, color = style.text)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (selected) Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(15.dp),
                                            tint = style.accentText)
                                        Text(tr("使用中"), color = style.accentText,
                                            fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                }
                // ---- 二区：自定义主题（与 iOS 同序：新建 / 编辑导入+云主题 / 当前 / 草稿 / 收藏网格） ----
                item { ThemeSectionTitle(tr("自定义主题"), tr("自己建的主题")) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = {
                                if (onEditCustom != null) onEditCustom() else { draft = savedDraft ?: current; notice = null }
                            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Icon(Icons.Outlined.AddCircle, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("新建自定义主题"), fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(onClick = { showAiTheme = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("让AI改主题"), fontWeight = FontWeight.SemiBold)
                        }
                        // AI 生成的主题存自定义区，可点选应用、可删除。
                        aiThemes.forEach { aiTheme ->
                            val aiSelected = customActive && current.themeName == aiTheme.first
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(amoreStyle()?.card?.copy(alpha = 0.55f)
                                    ?: MaterialTheme.colorScheme.surface)
                                .border(if (aiSelected) 2.5.dp else 1.dp,
                                    amoreStyle()?.dash ?: MaterialTheme.colorScheme.outline,
                                    RoundedCornerShape(16.dp))
                                .clickable(enabled = !ThemeManager.busy) {
                                    scope.launch {
                                        val cfg = runCatching {
                                            ThemeCodec.parseObject(JSONObject(aiTheme.second))
                                        }.getOrNull()
                                        if (cfg != null && vm.saveCustomTheme(cfg))
                                            notice = tr("已应用：") + aiTheme.first
                                        else notice = tr("这个 AI 主题读不出来了，请重新生成。")
                                    }
                                }
                                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(22.dp),
                                    tint = amoreStyle()?.accentText ?: MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text(aiTheme.first, fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
                                    Text(tr(if (aiSelected) "使用中 · AI 生成" else "AI 生成 · 点选应用"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = amoreStyle()?.muted
                                            ?: MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = {
                                    aiThemes = aiThemes.filterNot { it === aiTheme }
                                    saveAiThemes(aiThemeContext, aiThemes)
                                }) {
                                    Icon(Icons.Outlined.DeleteOutline, tr("删除 AI 主题"),
                                        tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = {
                                    if (onEditCustom != null) onEditCustom() else { draft = savedDraft ?: current; notice = null }
                                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text(tr("编辑 / 导入"))
                            }
                            OutlinedButton(onClick = { showCloud = true; refreshGeneration++ },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Icon(Icons.Outlined.Cloud, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text(tr("云主题与收藏"))
                            }
                        }
                        if (customActive) CustomThemeRow(
                            current.themeName ?: tr("自定义主题"), tr("使用中"), selected = true) {
                            if (onEditCustom != null) onEditCustom() else { draft = current; notice = null }
                        }
                        if (savedDraft != null) CustomThemeRow(tr("本机草稿"), tr("继续编辑"), selected = false) {
                            if (onEditCustom != null) onEditCustom() else { draft = savedDraft; notice = null }
                        }
                        val customFavorites = ThemeManager.favorites.filter { it.id !in builtinIds }
                        if (!customActive && savedDraft == null && customFavorites.isEmpty() && aiThemes.isEmpty())
                            Text(tr("还没有自定义主题，点「新建自定义主题」创建，或从「云主题与收藏」里挑。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = amoreStyle()?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // 自定义收藏：2 列网格（内置收藏只在上方网格呈现，选中跨区唯一）。
                val customFavorites = ThemeManager.favorites.filter { it.id !in builtinIds }
                items(customFavorites.chunked(2), key = { row -> "fav-" + row.first().id }) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { theme ->
                            Box(Modifier.weight(1f)) {
                                ThemeSummaryCard(theme,
                                    selected = !customActive && current.themeId == theme.id,
                                    favorite = true,
                                    onApply = { scope.launch { if (vm.applyTheme(theme.id)) notice = tr("已应用：") + theme.name } },
                                    onFavorite = { scope.launch { vm.favoriteTheme(theme) } })
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
      }
    }
}

@Composable
private fun ThemeSectionTitle(title: String, subtitle: String = "", trailing: String? = null) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = amoreStyle()?.text ?: MaterialTheme.colorScheme.onSurface)
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
            color = amoreStyle()?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall,
            color = amoreStyle()?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** iOS customRow：图标 + 名字/说明 + 右箭头，选中 2.5 实线、未选虚线。 */
@Composable
private fun CustomThemeRow(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val style = amoreStyle()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(style?.card?.copy(alpha = style.cardAlpha) ?: MaterialTheme.colorScheme.surface)
        .then(when {
            style == null -> Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
            selected -> Modifier.border(2.5.dp, style.dash, RoundedCornerShape(16.dp))
            else -> Modifier.amoreThemedDashed(style, 16.dp)
        })
        .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.Brush, null,
            Modifier.size(22.dp), tint = style?.accentText ?: MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1,
                style = MaterialTheme.typography.bodyMedium,
                color = style?.text ?: MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp),
            tint = style?.muted ?: MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ThemeSummaryCard(theme: ThemeSummary, selected: Boolean, favorite: Boolean,
                             onApply: () -> Unit, onFavorite: () -> Unit) {
    ThemeSurface(renderTheme().cards, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.surfaceContainer, 16f,
        dashed = amoreStyle() != null) {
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
internal fun ThemeChatPreview(rawConfig: ThemeConfig, mode: String) {
    // DeepSeek 浅色预览走同一投影：白底 + 浅蓝用户气泡。
    val config = if (rawConfig.themeCategory == "amore-deepseek" &&
        LocalAmoreDark.current == false) deepSeekLightConfig(rawConfig) else rawConfig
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
            ThemeSurface(input, Modifier.fillMaxWidth(), palette.surface, 23f, palette.outline, 0.7f, capsule = true) {
                Column(Modifier.padding(horizontal = (input.number("paddingX", 0f..64f) ?: 10f).coerceAtMost(22f).dp,
                    vertical = (input.number("paddingY", 0f..64f) ?: 6f).coerceAtMost(20f).dp)) {
                    if (config.themeCategory == "amore-deepseek") {
                        // DeepSeek 输入框：上输入、下 + / 深度思考 / 智能搜索蓝胶囊 / 麦克风。
                        ThemeInputField(draft, { draft = it }, input)
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThemeControlButton(buttons.child("attach"), Icons.Outlined.Add, tr("附件预览"), true, {})
                            ThemeModeChip(tr("深度思考"), Icons.Outlined.AutoAwesome, true, true,
                                input.child("labels").child("thinking"), buttons.child("thinking")) {}
                            ThemeModeChip(tr("智能搜索"), Icons.Outlined.Language, true, true,
                                input.child("labels").child("search"), buttons.child("search")) {}
                            Spacer(Modifier.weight(1f))
                            if (draft.isBlank())
                                ThemeControlButton(buttons.child("voice"), Icons.Outlined.Mic, tr("语音预览"), true, {})
                            else
                                ThemeControlButton(buttons.child("send"), Icons.Outlined.ArrowUpward, tr("发送外观预览"), true, {},
                                    input.color("sendBg", palette.primary), input.color("sendFg", palette.onPrimary), 0f)
                        }
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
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

// ---------------- 让AI改主题 ----------------

private fun loadAiThemes(context: Context): List<Pair<String, String>> {
    val raw = context.getSharedPreferences("amore_ai_themes", Context.MODE_PRIVATE)
        .getString("themes", null) ?: return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val config = o.optString("config").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            name to config
        }
    }.getOrDefault(emptyList())
}

private fun saveAiThemes(context: Context, themes: List<Pair<String, String>>) {
    context.getSharedPreferences("amore_ai_themes", Context.MODE_PRIVATE).edit()
        .putString("themes", JSONArray(themes.map {
            JSONObject().put("name", it.first).put("config", it.second)
        }).toString()).apply()
}

@Composable
private fun AiThemeEditDialog(vm: AmoreViewModel, base: ThemeConfig,
                              onDismiss: () -> Unit, onTheme: (ThemeConfig) -> Unit) {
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
                    ChatMessage(role = "system", content = AI_THEME_SYSTEM_PROMPT),
                    ChatMessage(role = "user", content = wish)))
                onTheme(buildAiThemeConfig(base, raw))
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                error = e.message?.takeIf { it.isNotBlank() }
                    ?: "AI 生成主题失败，请检查模型后重试。"
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("让AI改主题")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("描述想要的风格，AI 会生成配色、边框、气泡圆角、粒子和小人，存进自定义主题。用的是你当前选的模型。"),
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text(tr("比如：雪夜玻璃、樱花奶油、深海蓝")) },
                    minLines = 2, maxLines = 4, enabled = !busy)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("雪夜玻璃", "樱花奶油", "赛博霓虹").forEach { example ->
                        AssistChip(onClick = { input = example }, enabled = !busy,
                            label = { Text(tr(example), fontSize = 12.sp) })
                    }
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(tr("AI 正在调配主题…"), fontSize = 14.sp)
                }
                if (error.isNotBlank()) Text(error, fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = !busy && input.isNotBlank()) {
                Text(tr(if (error.isNotBlank()) "重试" else "生成并应用"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("取消")) }
        })
}
