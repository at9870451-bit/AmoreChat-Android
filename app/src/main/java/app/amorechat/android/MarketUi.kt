package app.amorechat.android

import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray

/** 市场配色：角色主题走 token 表，其它主题回落 Material 配色。 */
private class MarketColors(style: AmoreStyle?, scheme: androidx.compose.material3.ColorScheme) {
    val style = style
    val text = style?.text ?: scheme.onSurface
    val muted = style?.muted ?: scheme.onSurfaceVariant
    val accent = style?.accentText ?: scheme.primary
    val primary = style?.primary ?: scheme.primary
    val selectedFg = style?.selectedFg ?: scheme.onPrimary
    val card = style?.card ?: scheme.surfaceContainerLow
    val cardAlpha = style?.cardAlpha ?: 1f
}

@Composable
private fun marketColors(): MarketColors = MarketColors(amoreStyle(), MaterialTheme.colorScheme)

/**
 * 市场。列表/下载匿名；上传需已有账号。
 * 顶部搜索胶囊（热词轮换）+ 分类横滑文字栏（推荐/人设/世界书/其他+
 * 标签聚合）+ 双列大封面卡 + 右上「+ 上传」。
 */
@Composable
internal fun MarketScreen(vm: AmoreViewModel, state: AppState, onClose: () -> Unit,
                          onOpenSettings: () -> Unit = {}) {
    var category by rememberSaveable { mutableStateOf("推荐") }
    var query by rememberSaveable { mutableStateOf("") }
    var items by remember { mutableStateOf<List<MarketItem>>(emptyList()) }
    var allItems by remember { mutableStateOf<List<MarketItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(25L * 1024 * 1024) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var searchOpen by remember { mutableStateOf(false) }
    var uploadChooser by remember { mutableStateOf(false) }
    var uploadFormKind by remember { mutableStateOf<MarketKind?>(null) }
    var fileUploadUri by remember { mutableStateOf<Uri?>(null) }
    var detail by remember { mutableStateOf<MarketItem?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) fileUploadUri = uri
    }
    val kindFilter = when (category) {
        "人设" -> MarketKind.PERSONA
        "世界书" -> MarketKind.WORLDBOOK
        "其他" -> MarketKind.OTHER
        else -> null
    }
    val tagFilter = category.takeIf { it !in setOf("推荐", "人设", "世界书", "其他") }
    LaunchedEffect(Unit) { runCatching { vm.marketLimit() }.onSuccess { limit = it } }
    // 全量列表只为聚合标签分类与热词，失败不挡主列表。
    LaunchedEffect(reloadTick) {
        runCatching { vm.marketItems(null, "") }.onSuccess { allItems = it }
    }
    LaunchedEffect(kindFilter, query, reloadTick) {
        delay(160); loading = true; error = ""
        runCatching { vm.marketItems(kindFilter, query) }
            .onSuccess { items = it }
            .onFailure { error = it.message ?: "市场加载失败。" }
        loading = false
    }
    val tagCategories = remember(allItems) {
        allItems.flatMap { it.tags }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }.take(16)
    }
    val displayed = if (tagFilter == null) items else items.filter { tagFilter in it.tags }
    val hotWords = remember(allItems, tagCategories) {
        (tagCategories + allItems.map { it.title } +
            listOf("治愈系", "古风", "校园", "悬疑", "科幻", "日常陪伴", "冒险世界", "温柔姐姐"))
            .map { it.trim() }.filter { it.isNotBlank() }.distinct().take(24)
    }
    var hotIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(hotWords) {
        while (hotWords.size > 1) { delay(3000); hotIndex = (hotIndex + 1) % hotWords.size }
    }

    val colors = marketColors()
    val style = colors.style
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (style != null) AmoreThemedBackground(style, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.ArrowBack, tr("关闭市场"), tint = colors.accent)
                }
                Text(tr("市场"), Modifier.weight(1f), fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, color = colors.text)
                // 右上角「+ 上传」胶囊
                Box(Modifier.clip(CircleShape).background(colors.primary)
                    .clickable { uploadChooser = true }
                    .semantics { contentDescription = tr("上传") }
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(18.dp), tint = colors.selectedFg)
                        Text(tr("上传"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = colors.selectedFg)
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            // 顶部搜索胶囊：占位轮换热词，右侧相机图标+「搜索」字，点开搜索页。
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)
                .height(42.dp).clip(CircleShape)
                .background(colors.card.copy(alpha = colors.cardAlpha))
                .then(style?.let { Modifier.amoreThemedDashed(it, 50.dp) } ?: Modifier)
                .clickable { searchOpen = true }
                .semantics { contentDescription = tr("搜索") }
                .padding(start = 16.dp, end = 8.dp),
                contentAlignment = Alignment.CenterStart) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = colors.muted)
                    Spacer(Modifier.width(8.dp))
                    Text(query.ifBlank { hotWords.getOrNull(hotIndex) ?: tr("搜索人设、世界书") },
                        Modifier.weight(1f), fontSize = 15.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (query.isBlank()) colors.muted else colors.text)
                    Icon(Icons.Outlined.PhotoCamera, tr("拍照搜索"),
                        Modifier.size(22.dp), tint = colors.muted)
                    Spacer(Modifier.width(10.dp))
                    Text(tr("搜索"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = colors.accent, modifier = Modifier.padding(end = 8.dp))
                }
            }
            // 分类横滑文字栏：选中加粗放大。
            val categories = listOf("推荐", "人设", "世界书", "其他") + tagCategories
            LazyRow(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                items(categories, key = { it }) { label ->
                    val selected = category == label
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, fontSize = if (selected) 18.sp else 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) colors.text else colors.muted,
                            modifier = Modifier.clickable { category = label }
                                .padding(vertical = 2.dp))
                        Box(Modifier.size(width = if (selected) 18.dp else 0.dp, height = 3.dp)
                            .clip(CircleShape).background(colors.primary))
                    }
                }
            }
            if (notice.isNotBlank()) Text(notice, Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                color = colors.accent, fontSize = 13.sp)
            if (error.isNotBlank()) Text(error, Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                displayed.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(tr("暂无公开内容，可以上传自己的第一份人设或世界书。"),
                        color = colors.muted, modifier = Modifier.padding(horizontal = 32.dp))
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    // 底部留白，避免最后一行被底部 tab 压住。
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 88.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(displayed, key = { it.id }) { item ->
                        MarketCoverCard(item, colors) { detail = item }
                    }
                }
            }
        }
        if (searchOpen) MarketSearchPage(hotWords, colors,
            onClose = { searchOpen = false },
            onSearch = { word -> query = word; searchOpen = false })
        uploadFormKind?.let { kind ->
            MarketUploadForm(vm, state, kind, colors,
                onClose = { uploadFormKind = null },
                onOpenSettings = { uploadFormKind = null; onOpenSettings() },
                onUploaded = { message ->
                    uploadFormKind = null; notice = message; reloadTick++
                })
        }
        detail?.let { item ->
            MarketDetailPage(vm, state, item, colors,
                onClose = { detail = null },
                onStartChat = { detail = null; onClose() },
                onDeleted = { detail = null; reloadTick++ })
        }
    }
    if (uploadChooser) AlertDialog(onDismissRequest = { uploadChooser = false },
        shape = RoundedCornerShape(24.dp),
        containerColor = colors.card, titleContentColor = colors.text, textContentColor = colors.text,
        title = { Text(tr("上传到市场")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MarketChooserRow(Icons.Outlined.Face, tr("人设"), tr("按新建人物表单填写"), colors) {
                    uploadChooser = false; uploadFormKind = MarketKind.PERSONA
                }
                MarketChooserRow(Icons.Outlined.MenuBook, tr("世界书"), tr("封面、简介与条目内容"), colors) {
                    uploadChooser = false; uploadFormKind = MarketKind.WORLDBOOK
                }
                MarketChooserRow(Icons.Outlined.UploadFile, tr("文件上传"), tr("txt、md、json、docx、pdf"), colors) {
                    uploadChooser = false; filePicker.launch("*/*")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { uploadChooser = false }) { Text(tr("取消")) } })
    fileUploadUri?.let { uri ->
        MarketUploadDialog(vm, uri, limit, colors, onDismiss = { fileUploadUri = null },
            upload = { parsed, title, description -> vm.marketUpload(uri, parsed, title, description) }) {
            fileUploadUri = null; notice = tr("已上传到市场。"); reloadTick++
        }
    }
}

@Composable
private fun MarketChooserRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String,
                             subtitle: String, colors: MarketColors, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth()
        .then(colors.style?.let { Modifier.amoreThemedCard(it, 20.dp) } ?: Modifier
            .background(colors.card, RoundedCornerShape(20.dp)))
        .clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (colors.style != null) AmoreThemedIconCircle(colors.style, icon, title.length)
        else Icon(icon, null, Modifier.size(26.dp), tint = colors.accent)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
            Text(subtitle, fontSize = 12.sp, color = colors.muted)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = colors.muted)
    }
}

/** 双列大封面卡：封面满幅圆角 24、底部渐变遮罩、左下名字+简介、标签 chips。 */
@Composable
private fun MarketCoverCard(item: MarketItem, colors: MarketColors, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(24.dp))
        .background(colors.card).clickable(onClick = onClick)
        .semantics { contentDescription = item.title }) {
        MarketCover(item, colors, Modifier.fillMaxSize())
        // 左上类型标签：人设 / 世界书 / 其他。
        Box(Modifier.align(Alignment.TopStart).padding(10.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(tr(item.kind.label), fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White, maxLines = 1)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item.tags.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                item.tags.take(2).forEach { tag ->
                    Box(Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.28f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)) {
                        Text(tag, fontSize = 10.sp, color = Color.White, maxLines = 1)
                    }
                }
            }
            Text(item.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 封面图：异步加载+内存缓存+采样解码；无封面用主题渐变+图标占位。 */
@Composable
private fun MarketCover(item: MarketItem, colors: MarketColors, modifier: Modifier = Modifier) {
    val url = item.coverUrl
    val image = if (url.isNullOrBlank()) null else rememberMarketCover(url)
    if (image != null) {
        Image(image, null, modifier, contentScale = ContentScale.Crop)
    } else {
        val style = colors.style
        val brush = if (style != null) Brush.linearGradient(
            listOf(style.iconBackground(item.id.toInt()), style.primary, style.accentText))
        else Brush.linearGradient(listOf(colors.primary, colors.accent))
        // 无封面占位只用类型图标，不再把主题主图贴到每张卡上。
        Box(modifier.background(brush), contentAlignment = Alignment.Center) {
            Icon(when (item.kind) {
                MarketKind.PERSONA -> Icons.Outlined.Face
                MarketKind.WORLDBOOK -> Icons.Outlined.MenuBook
                MarketKind.OTHER -> Icons.Outlined.Folder
            }, null, Modifier.size(52.dp), tint = Color.White.copy(alpha = 0.9f))
        }
    }
}

private val marketCoverCache = object : LruCache<String, ImageBitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width.toLong() * value.height * 4 / 1024).toInt().coerceAtLeast(1)
}
private val marketCoverClient by lazy { isolatedClient() }

/**
 * 封面地址只接受同源相对路径或已配置后端域名（防任意外链），
 * 下载限 8MB、采样到长边 ≤900px 后入 LRU，滚动不重复解码。
 */
@Composable
private fun rememberMarketCover(raw: String): ImageBitmap? {
    val image by produceState<ImageBitmap?>(marketCoverCache.get(raw), raw) {
        // Keys change on recycle: drop the previous item's cover first.
        value = marketCoverCache.get(raw)
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val absolute = when {
                    raw.startsWith("/api/") -> BackendRoutes.shared.select() + raw
                    validEndpointOrigin(raw.substringBeforeLast('/')) != null -> raw
                    else -> return@withContext null
                }
                val request = Request.Builder().url(absolute)
                    .header("Accept", "image/jpeg,image/png,image/webp").build()
                useCall(marketCoverClient.newCall(request)) { response ->
                    if (!response.isSuccessful) return@useCall null
                    val body = response.body ?: return@useCall null
                    if (body.contentLength() > 8L * 1024 * 1024) return@useCall null
                    val bytes = BackgroundRefresh.readBounded(body.byteStream(), 8 * 1024 * 1024)
                    // 宽容解码：HEIC/WebP/CMYK/超宽图都不再因 bounds 被误判。
                    decodeCoverBytes(bytes, 900)?.asImageBitmap()
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }?.also { marketCoverCache.put(raw, it) }
    }
    return image
}

/** 搜索页：猜你想搜两列+换一换、历史记录本地存可清除、点词搜索。 */
@Composable
private fun MarketSearchPage(hotWords: List<String>, colors: MarketColors,
                             onClose: () -> Unit, onSearch: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("amore_market", android.content.Context.MODE_PRIVATE) }
    var history by remember {
        mutableStateOf(runCatching {
            val array = JSONArray(prefs.getString("search_history", "[]"))
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(emptyList()))
    }
    var text by rememberSaveable { mutableStateOf("") }
    var shuffleSeed by remember { mutableIntStateOf(0) }
    val guesses = remember(hotWords, shuffleSeed) {
        if (shuffleSeed == 0) hotWords.take(10)
        else hotWords.shuffled(Random(shuffleSeed)).take(10)
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun submit(word: String) {
        val value = word.trim().take(60)
        if (value.isBlank()) return
        history = (listOf(value) + history.filterNot { it == value }).take(20)
        prefs.edit().putString("search_history", JSONArray(history).toString()).apply()
        onSearch(value)
    }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (colors.style != null) AmoreThemedBackground(colors.style, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.ArrowBack, tr("返回"), tint = colors.accent)
                }
                OutlinedTextField(text, { text = it }, singleLine = true,
                    modifier = Modifier.weight(1f).focusRequester(focus)
                        .then(colors.style?.let { Modifier.amoreThemedDashed(it, 50.dp) } ?: Modifier),
                    shape = CircleShape,
                    colors = marketFieldColors(colors),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(text) }),
                    placeholder = { Text(tr("搜索人设、世界书、标签"), color = colors.muted) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = colors.muted) },
                    trailingIcon = if (text.isNotEmpty()) {
                        { IconButton(onClick = { text = "" }) {
                            Icon(Icons.Outlined.Close, tr("清除"), tint = colors.muted) } }
                    } else null)
                Text(tr("搜索"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                    modifier = Modifier.clickable { submit(text) }.padding(6.dp))
            }
            if (history.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.History, null, Modifier.size(18.dp), tint = colors.muted)
                    Spacer(Modifier.width(6.dp))
                    Text(tr("历史记录"), Modifier.weight(1f), fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, color = colors.text)
                    IconButton(onClick = {
                        history = emptyList()
                        prefs.edit().remove("search_history").apply()
                    }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, tr("清除历史记录"), tint = colors.muted)
                    }
                }
                history.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 8.dp)) {
                        row.forEach { word ->
                            Box(Modifier.clip(CircleShape)
                                .background(colors.card.copy(alpha = colors.cardAlpha))
                                .then(colors.style?.let { Modifier.amoreThemedDashed(it, 50.dp) } ?: Modifier)
                                .clickable { submit(word) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)) {
                                Text(word, fontSize = 13.sp, color = colors.text, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(tr("猜你想搜"), Modifier.weight(1f), fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.text)
                Row(Modifier.clickable { shuffleSeed++ }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Outlined.Refresh, null, Modifier.size(16.dp), tint = colors.muted)
                    Text(tr("换一换"), fontSize = 13.sp, color = colors.muted)
                }
            }
            guesses.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { word ->
                        Text(word, fontSize = 15.sp, color = colors.text, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable { submit(word) }
                                .padding(vertical = 10.dp))
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun marketFieldColors(colors: MarketColors) = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = colors.card.copy(alpha = colors.cardAlpha),
    unfocusedContainerColor = colors.card.copy(alpha = colors.cardAlpha),
    focusedBorderColor = if (colors.style != null) Color.Transparent
        else MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = if (colors.style != null) Color.Transparent
        else MaterialTheme.colorScheme.outline,
    focusedTextColor = colors.text,
    unfocusedTextColor = colors.text,
    cursorColor = colors.primary,
)

@Composable
private fun MarketField(label: String, value: String, onValue: (String) -> Unit,
                        colors: MarketColors, maxLength: Int = 200, minLines: Int = 1,
                        placeholder: String = "") {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
        OutlinedTextField(value, { if (it.length <= maxLength) onValue(it) },
            modifier = Modifier.fillMaxWidth()
                .then(colors.style?.let { Modifier.amoreThemedDashed(it, 20.dp) } ?: Modifier),
            shape = RoundedCornerShape(20.dp), colors = marketFieldColors(colors),
            minLines = minLines, maxLines = if (minLines > 1) 12 else 1,
            singleLine = minLines == 1,
            placeholder = if (placeholder.isNotBlank()) {
                { Text(placeholder, color = colors.muted) }
            } else null)
    }
}

/** 分段选择（性别/基础-对话等）：选中主色底。 */
@Composable
private fun MarketSegment(options: List<String>, selected: String, colors: MarketColors,
                          onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape)
        .background(colors.card.copy(alpha = colors.cardAlpha))
        .then(colors.style?.let { Modifier.amoreThemedDashed(it, 50.dp) } ?: Modifier)
        .padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEach { option ->
            val active = option == selected
            Box(Modifier.weight(1f).clip(CircleShape)
                .background(if (active) colors.primary else Color.Transparent)
                .clickable { onSelect(option) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center) {
                Text(option, fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) colors.selectedFg else colors.muted)
            }
        }
    }
}

/** 自定义标签：输入添加 chips，可删，最多 12 个。 */
@Composable
private fun MarketTagEditor(tags: List<String>, colors: MarketColors,
                            onChange: (List<String>) -> Unit) {
    var input by remember { mutableStateOf("") }
    fun add() {
        val value = input.trim().take(30)
        if (value.isNotBlank() && value !in tags && tags.size < 12) onChange(tags + value)
        input = ""
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("自定义标签"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
        if (tags.isNotEmpty()) {
            // 简单按 3 个一行排 chips，避免引入 FlowRow 实验 API。
            tags.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { tag ->
                        Row(Modifier.clip(CircleShape).background(colors.primary.copy(alpha = 0.16f))
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(tag, fontSize = 13.sp, color = colors.accent, maxLines = 1)
                            IconButton(onClick = { onChange(tags - tag) },
                                modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Outlined.Close, tr("删除标签"),
                                    Modifier.size(14.dp), tint = colors.accent)
                            }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(input, { if (it.length <= 30) input = it }, singleLine = true,
                modifier = Modifier.weight(1f)
                    .then(colors.style?.let { Modifier.amoreThemedDashed(it, 50.dp) } ?: Modifier),
                shape = CircleShape, colors = marketFieldColors(colors),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                placeholder = { Text(tr("输入标签，如：治愈系"), color = colors.muted) })
            TextButton(onClick = { add() }, enabled = input.isNotBlank() && tags.size < 12) {
                Text(tr("添加"))
            }
        }
    }
}

/**
 * 封面选择：优先系统 Photo Picker（免权限）；设备不支持时降级文件选择器；
 * 选后校验类型与可解码性，失败给明确中文提示并清掉选择（不静默丢图）。
 * 3:4 预览框居中裁剪，上传时真裁（见 AmoreViewModel.prepareMarketCover）。
 */
@Composable
private fun MarketCoverPicker(coverUri: Uri?, colors: MarketColors,
                              onPick: (Uri?) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    fun accept(uri: Uri?) {
        if (uri == null) return
        // 不按 MIME 魔数拦截：HEIC 等格式不少 provider 报 octet-stream
        // 或空类型，误判会把 iOS 能传的照片挡在门外。能不能用以下面的
        // 宽容解码预览为准，解不出才报错。
        onError(""); onPick(uri)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { accept(it) }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { accept(it) }
    val preview by produceState<ImageBitmap?>(null, coverUri) {
        value = if (coverUri == null) null else withContext(Dispatchers.IO) {
            // 与上传同一套宽容解码（HEIC/WebP/PNG/JPG、CMYK/灰度、大图
            // 降采样、EXIF 转正），预览能显示就保证上传能转 JPEG。
            decodeCoverBitmap(context, coverUri, 450)?.asImageBitmap()
        }
        // 选了图却所有路径都解不出来（真损坏）：明确提示并清掉。
        if (coverUri != null && value == null) {
            onError(tr("封面图片无法识别，请换一张图片。")); onPick(null)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("封面"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.text)
        Box(Modifier.width(132.dp).aspectRatio(0.75f).clip(RoundedCornerShape(20.dp))
            .background(colors.card.copy(alpha = colors.cardAlpha))
            .then(colors.style?.let { Modifier.amoreThemedDashed(it, 20.dp) } ?: Modifier)
            .clickable {
                runCatching {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }.onFailure {
                    runCatching { documentPicker.launch("image/*") }
                        .onFailure { onError(tr("无法打开相册或文件选择器，请检查系统相册应用。")) }
                }
            }
            .semantics { contentDescription = tr("选择封面") },
            contentAlignment = Alignment.Center) {
            val bitmap = preview
            if (bitmap != null) {
                Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Image, null, Modifier.size(34.dp), tint = colors.muted)
                    Text(tr("选择封面"), fontSize = 13.sp, color = colors.muted)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("3:4 居中裁剪"), fontSize = 12.sp, color = colors.muted)
            if (coverUri != null) Text(tr("移除封面"), fontSize = 12.sp, color = colors.accent,
                modifier = Modifier.clickable { onPick(null); onError("") }.padding(4.dp))
        }
    }
}

/** 上传表单：人设版按新建人物，世界书版封面/名字/简介/标签/条目。 */
@Composable
private fun MarketUploadForm(vm: AmoreViewModel, state: AppState, kind: MarketKind,
                             colors: MarketColors, onClose: () -> Unit,
                             onOpenSettings: () -> Unit, onUploaded: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var coverUri by remember { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var intro by rememberSaveable { mutableStateOf("") }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }
    // 人设字段
    var gender by rememberSaveable { mutableStateOf("未知") }
    var section by rememberSaveable { mutableStateOf("基础") }
    var setting by rememberSaveable { mutableStateOf("") }
    var voice by rememberSaveable { mutableStateOf("默认声线") }
    var voiceMenu by remember { mutableStateOf(false) }
    var language by rememberSaveable { mutableStateOf("中文") }
    var relation by rememberSaveable { mutableStateOf("") }
    var callMe by rememberSaveable { mutableStateOf("") }
    var styleText by rememberSaveable { mutableStateOf("") }
    var userSetting by rememberSaveable { mutableStateOf("") }
    var actionDesc by rememberSaveable { mutableStateOf(true) }
    var maxReplies by rememberSaveable { mutableIntStateOf(3) }
    // 世界书字段
    var entries by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var loginPrompt by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    // 从文件导入自动识别填入名字/简介/设定或条目/标签/性别。
    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            importing = true; error = ""
            scope.launch {
                runCatching { vm.importContextText(uri) }.onSuccess { (fileName, text) ->
                    val parsed = ContextJson.imported(fileName, text)
                    if (parsed.name.isNotBlank()) name = parsed.name
                    if (parsed.description.isNotBlank()) intro = parsed.description.take(500)
                    if (parsed.tags.isNotEmpty()) tags = parsed.tags
                    if (parsed.gender.isNotBlank()) gender = parsed.gender
                    if (kind == MarketKind.PERSONA) setting = parsed.body.take(20000)
                    else entries = parsed.body.take(50000)
                }.onFailure { error = it.message ?: tr("导入失败。") }
                importing = false
            }
        }
    }
    val signedIn = state.account != null

    fun assembledText(): String = if (kind == MarketKind.PERSONA) {
        buildString {
            append("【人设】").append(name.trim()).append('\n')
            append("性别：").append(gender).append('\n')
            if (intro.isNotBlank()) append("简介：").append(intro.trim()).append('\n')
            append("\n人物设定：\n").append(setting.trim()).append('\n')
            append("\n声线：").append(voice)
            append("\n交流语言：").append(language.trim().ifBlank { "中文" })
            if (relation.isNotBlank()) append("\n我是TA的：").append(relation.trim())
            if (callMe.isNotBlank()) append("\nTA称呼我：").append(callMe.trim())
            if (styleText.isNotBlank()) append("\n表达风格：").append(styleText.trim())
            if (userSetting.isNotBlank()) append("\n用户设定：").append(userSetting.trim())
            append("\n动作描述：").append(if (actionDesc) "开启" else "关闭")
            append("\n单次最多回复：").append(maxReplies).append(" 条")
            if (tags.isNotEmpty()) append("\n标签：").append(tags.joinToString("、"))
        }
    } else {
        buildString {
            append("【世界书】").append(name.trim()).append('\n')
            if (intro.isNotBlank()) append("简介：").append(intro.trim()).append('\n')
            append("\n条目内容：\n").append(entries.trim())
            if (tags.isNotEmpty()) append("\n\n标签：").append(tags.joinToString("、"))
        }
    }

    fun submit() {
        if (busy) return
        if (name.trim().isBlank()) { error = tr("请填写名字。"); return }
        if (kind == MarketKind.PERSONA && setting.isBlank()) { error = tr("请填写人物设定。"); return }
        if (kind == MarketKind.WORLDBOOK && entries.isBlank()) { error = tr("请填写条目内容。"); return }
        if (!signedIn) { loginPrompt = true; return }
        busy = true; error = ""
        scope.launch {
            try {
                val result = vm.marketUploadForm(kind, name.trim(), intro.trim(), assembledText(),
                    coverUri, tags, if (kind == MarketKind.PERSONA) gender else "", intro.trim())
                onUploaded(if (result.coverDropped)
                    tr("已上传到市场，但后端未保存封面（封面字段暂未支持）。")
                    else tr("已上传到市场。"))
            } catch (e: Exception) {
                error = e.message ?: tr("上传失败。")
            }
            busy = false
        }
    }

    BackHandler(enabled = !busy, onBack = onClose)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (colors.style != null) AmoreThemedBackground(colors.style, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, enabled = !busy) {
                    Icon(Icons.Outlined.ArrowBack, tr("返回"), tint = colors.accent)
                }
                Text(if (kind == MarketKind.PERSONA) tr("上传人设") else tr("上传世界书"),
                    Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    color = colors.text)
                TextButton(onClick = { submit() }, enabled = !busy) {
                    Text(if (busy) tr("上传中…") else tr("发布"),
                        fontWeight = FontWeight.Bold, color = colors.accent)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!signedIn) Row(
                    Modifier.fillMaxWidth()
                        .then(colors.style?.let { Modifier.amoreThemedCard(it, 20.dp) } ?: Modifier
                            .background(colors.card, RoundedCornerShape(20.dp)))
                        .clip(RoundedCornerShape(20.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("上传需要登录账号。"), Modifier.weight(1f),
                        fontSize = 14.sp, color = colors.text)
                    TextButton(onClick = onOpenSettings) { Text(tr("去设置登录")) }
                }
                OutlinedButton(onClick = {
                    runCatching { importPicker.launch("*/*") }
                        .onFailure { error = tr("无法打开文件选择器。") }
                }, enabled = !importing && !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.UploadFile, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(if (importing) "正在识别文件…" else "导入文件自动识别填入"))
                }
                MarketCoverPicker(coverUri, colors, onPick = { coverUri = it }, onError = { error = it })
                MarketField(tr("名字"), name, { name = it }, colors, maxLength = 120,
                    placeholder = if (kind == MarketKind.PERSONA) tr("给TA起个名字") else tr("世界书名字"))
                if (kind == MarketKind.PERSONA) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("性别"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            color = colors.text)
                        MarketSegment(listOf("男", "女", "未知"), gender, colors) { gender = it }
                    }
                    MarketSegment(listOf("基础", "对话"), section, colors) { section = it }
                    if (section == "基础") {
                        MarketField(tr("人物设定"), setting, { setting = it }, colors,
                            maxLength = 20000, minLines = 6,
                            placeholder = tr("性格、背景、说话方式…"))
                        // 声线选择占位行
                        Box {
                            Row(Modifier.fillMaxWidth()
                                .then(colors.style?.let { Modifier.amoreThemedCard(it, 20.dp) } ?: Modifier
                                    .background(colors.card, RoundedCornerShape(20.dp)))
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { voiceMenu = true }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("声线"), Modifier.weight(1f), fontSize = 15.sp,
                                    color = colors.text)
                                Text(voice, fontSize = 14.sp, color = colors.muted)
                                Icon(Icons.Outlined.ChevronRight, null, tint = colors.muted)
                            }
                            AmoreDropdownMenu(voiceMenu, { voiceMenu = false }) {
                                listOf("默认声线", "温柔", "清冷", "活泼", "沉稳").forEachIndexed { index, option ->
                                    AmorePinkMenuItem(option, Icons.Outlined.Face, index) {
                                        voice = option; voiceMenu = false
                                    }
                                }
                            }
                        }
                        MarketField(tr("交流语言"), language, { language = it }, colors, maxLength = 30)
                        MarketField(tr("我是TA的"), relation, { relation = it }, colors,
                            maxLength = 60, placeholder = tr("如：朋友、恋人、搭档"))
                        MarketField(tr("TA称呼我"), callMe, { callMe = it }, colors,
                            maxLength = 60, placeholder = tr("如：小主人、名字"))
                    } else {
                        MarketField(tr("表达风格"), styleText, { styleText = it }, colors,
                            maxLength = 500, minLines = 3,
                            placeholder = tr("如：简短温柔，偶尔撒娇"))
                        MarketField(tr("用户设定"), userSetting, { userSetting = it }, colors,
                            maxLength = 2000, minLines = 4,
                            placeholder = tr("关于你的设定，TA会记住"))
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(tr("进阶选项"), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, color = colors.text)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr("动作描述"), fontSize = 15.sp, color = colors.text)
                                    Text(tr("回复中带动作/神态描写"), fontSize = 12.sp, color = colors.muted)
                                }
                                Switch(checked = actionDesc, onCheckedChange = { actionDesc = it })
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("单次最多回复"), Modifier.weight(1f),
                                    fontSize = 15.sp, color = colors.text)
                                IconButton(onClick = { if (maxReplies > 1) maxReplies-- },
                                    enabled = maxReplies > 1) {
                                    Text("−", fontSize = 20.sp, color = colors.accent)
                                }
                                Text(maxReplies.toString(), fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold, color = colors.text,
                                    modifier = Modifier.width(28.dp))
                                IconButton(onClick = { if (maxReplies < 10) maxReplies++ },
                                    enabled = maxReplies < 10) {
                                    Icon(Icons.Outlined.Add, tr("增加"), tint = colors.accent)
                                }
                            }
                        }
                    }
                } else {
                    MarketField(tr("条目内容"), entries, { entries = it }, colors,
                        maxLength = 50000, minLines = 10,
                        placeholder = tr("世界观、地点、势力、规则…"))
                }
                MarketField(tr("简介"), intro, { intro = it }, colors,
                    maxLength = 500, minLines = 2, placeholder = tr("一句话介绍，会显示在封面卡上"))
                MarketTagEditor(tags, colors) { tags = it }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error,
                    fontSize = 14.sp)
                Button(onClick = { submit() }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(if (busy) tr("上传中…") else tr("发布到市场"))
                }
                Spacer(Modifier.height(72.dp))
            }
        }
    }
    if (loginPrompt) AlertDialog(onDismissRequest = { loginPrompt = false },
        shape = RoundedCornerShape(24.dp), containerColor = colors.card,
        titleContentColor = colors.text, textContentColor = colors.text,
        title = { Text(tr("需要登录")) },
        text = { Text(tr("上传到市场需要登录账号，请先去设置登录。")) },
        confirmButton = {
            TextButton(onClick = { loginPrompt = false; onOpenSettings() }) {
                Text(tr("去设置登录"))
            }
        },
        dismissButton = {
            TextButton(onClick = { loginPrompt = false }) { Text(tr("取消")) }
        })
}

/** 详情页：封面大图、名字、标签、作者、简介、设定预览、开始聊天/导入。 */
@Composable
private fun MarketDetailPage(vm: AmoreViewModel, state: AppState, item: MarketItem,
                             colors: MarketColors, onClose: () -> Unit,
                             onStartChat: () -> Unit, onDeleted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<((Uri?) -> Unit)?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) pendingAction?.let { it(uri) }
    }
    val signedIn = state.account != null
    LaunchedEffect(item.id) {
        runCatching { vm.marketText(item) }.onSuccess { preview = it.take(4000) }
            .onFailure { error = it.message ?: tr("设定预览加载失败，可点开始聊天重试。") }
    }
    fun run(after: () -> Unit = {}, block: suspend () -> String) {
        if (busy) return
        busy = true; error = ""; notice = ""
        scope.launch {
            try { notice = block(); after() }
            catch (e: Exception) { error = e.message ?: "操作失败。" }
            busy = false
        }
    }
    BackHandler(enabled = !busy, onBack = onClose)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (colors.style != null) AmoreThemedBackground(colors.style, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose, enabled = !busy) {
                    Icon(Icons.Outlined.ArrowBack, tr("返回"), tint = colors.accent)
                }
                Text(item.kind.label, Modifier.weight(1f), fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.text)
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.15f)
                    .clip(RoundedCornerShape(24.dp)).background(colors.card)) {
                    MarketCover(item, colors, Modifier.fillMaxSize())
                }
                Text(item.title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = colors.text)
                if (item.tags.isNotEmpty() || item.gender.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf(item.gender).filter { it.isNotBlank() } + item.tags).take(6)
                            .forEach { tag ->
                                Box(Modifier.clip(CircleShape)
                                    .background(colors.primary.copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text(tag, fontSize = 12.sp, color = colors.accent)
                                }
                            }
                    }
                }
                Text("${tr("作者")} ${item.owner} · ${item.createdAt.take(10)} · ${formatBytes(item.sizeBytes)}",
                    fontSize = 13.sp, color = colors.muted)
                val intro = item.intro.ifBlank { item.description }
                if (intro.isNotBlank()) Text(intro, fontSize = 15.sp, color = colors.text)
                if (preview.isNotBlank()) {
                    Text(tr("设定预览"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = colors.text)
                    Box(Modifier.fillMaxWidth()
                        .then(colors.style?.let { Modifier.amoreThemedCard(it, 20.dp) } ?: Modifier
                            .background(colors.card, RoundedCornerShape(20.dp)))
                        .clip(RoundedCornerShape(20.dp)).padding(14.dp)) {
                        Text(preview, fontSize = 13.sp, color = colors.muted)
                    }
                }
                Text("${tr("文件")}：${item.fileName}", fontSize = 12.sp, color = colors.muted)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                if (notice.isNotBlank()) Text(notice, color = colors.accent)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Button(onClick = {
                    run(after = onStartChat) {
                        val text = vm.marketText(item)
                        // 人设/世界书只写入本地库（发送时由库注入），不再重复塞进会话背景。
                        if (vm.state.value.generating || vm.state.value.loading) throw AppFailure("busy", "请先停止生成或等待载入完成。")
                        if (item.kind == MarketKind.OTHER) {
                            vm.newSessionWithMarket(text, item.title); "已新建会话并注入。"
                        } else {
                            val message = vm.importMarketToLibrary(item, text)
                            vm.newSession(); message
                        }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(tr(when (item.kind) {
                        MarketKind.PERSONA -> "导入到人设库并开始聊天"
                        MarketKind.WORLDBOOK -> "导入到世界书库并开始聊天"
                        MarketKind.OTHER -> "开始聊天"
                    }))
                }
                if (item.kind != MarketKind.OTHER) OutlinedButton(onClick = {
                    run {
                        val text = vm.marketText(item)
                        vm.importMarketToLibrary(item, text)
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(tr(if (item.kind == MarketKind.PERSONA) "导入到人设库" else "导入到世界书库"))
                }
                if (item.kind == MarketKind.OTHER) {
                OutlinedButton(onClick = {
                    run {
                        val text = vm.marketText(item)
                        vm.injectMarketContext(text, item.title); "已导入当前会话。"
                    }
                }, enabled = !busy && state.currentSessionId.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (state.currentSessionId.isBlank()) tr("导入（暂无会话）") else tr("导入到当前会话"))
                }
                OutlinedButton(onClick = { history = true }, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(tr("选择历史会话导入"))
                }
                }
                OutlinedButton(onClick = {
                    pendingAction = { uri ->
                        if (uri != null) run { vm.marketDownload(item, uri); "已保存到所选位置。" }
                    }
                    save.launch(item.fileName)
                }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(tr("保存到本地"))
                }
                if (signedIn) TextButton(onClick = { deleting = true }, enabled = !busy) {
                    Text(tr("删除自己上传的内容"), color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(72.dp))
            }
        }
    }
    if (history) Dialog(onDismissRequest = { history = false }) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.card,
            modifier = colors.style?.let { Modifier.amoreThemedDashed(it, 20.dp) } ?: Modifier) {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(12.dp)) {
                Text(tr("选择要导入的会话"), fontSize = 17.sp, color = colors.text,
                    modifier = Modifier.padding(8.dp))
                LazyColumn(Modifier.weight(1f, false)) {
                    items(state.sessions, key = { it.id }) { session ->
                        Column(Modifier.fillMaxWidth().clickable {
                            history = false
                            run {
                                val text = vm.marketText(item)
                                vm.injectMarketContext(text, item.title, session.id)
                                "已导入所选会话。"
                            }
                        }.padding(12.dp)) {
                            Text(session.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = colors.text)
                            Text(session.messages.size.toString() + " 条消息", fontSize = 12.sp,
                                color = colors.muted)
                        }
                    }
                }
                TextButton(onClick = { history = false }, modifier = Modifier.align(Alignment.End)) {
                    Text(tr("取消"))
                }
            }
        }
    }
    if (deleting) ConfirmAction(tr("删除这条市场内容？"), tr("文件会同时删除，无法恢复。"),
        tr("删除"), onDismiss = { deleting = false }) {
        deleting = false
        run { vm.marketDelete(item.id); onDeleted(); "已删除。" }
    }
}

/** 原文件上传入口：选文件后填类型/标题/说明。 */
@Composable
private fun MarketUploadDialog(vm: AmoreViewModel, uri: Uri, limit: Long, colors: MarketColors, onDismiss: () -> Unit,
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
        // 自动识别文件内容填入类型/标题/说明，不用手填。
        runCatching { vm.importContextText(uri) }.onSuccess { (fileName, text) ->
            val parsed = ContextJson.imported(fileName, text)
            title = parsed.name.take(120)
            description = parsed.description.take(1000)
            kind = when {
                "世界书" in text.take(200) || "条目内容" in text.take(500) -> MarketKind.WORLDBOOK
                "人设" in text.take(200) || "人物设定" in text.take(500) -> MarketKind.PERSONA
                else -> kind
            }
        }.onFailure {
            runCatching {
                context.contentResolver.query(uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) it.getString(0).substringBeforeLast('.') else ""
                }
            }.onSuccess { if (!it.isNullOrBlank()) title = it.take(120) }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(24.dp), containerColor = colors.card,
        titleContentColor = colors.text, textContentColor = colors.text,
        confirmButton = {
            TextButton(onClick = {
                if (title.trim().isBlank()) return@TextButton
                busy = true; error = ""
                scope.launch {
                    try { upload(kind, title, description); onUploaded() }
                    catch (e: Exception) { error = e.message ?: "上传失败。" }
                    busy = false
                }
            }, enabled = !busy && title.trim().isNotBlank()) { Text(tr("上传")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("取消")) }
        },
        title = { Text(tr("上传到市场")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${tr("类型")} / ${tr("上限")} ${formatBytes(limit)}",
                    fontSize = 12.sp, color = colors.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MarketKind.entries.forEach { value ->
                        FilterChip(kind == value, { kind = value }, label = { Text(value.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.primary,
                                selectedLabelColor = colors.selectedFg,
                                containerColor = colors.card,
                                labelColor = colors.accent))
                    }
                }
                OutlinedTextField(title, { if (it.length <= 120) title = it },
                    label = { Text(tr("标题")) }, singleLine = true,
                    colors = marketFieldColors(colors))
                OutlinedTextField(description, { if (it.length <= 1000) description = it },
                    label = { Text(tr("说明（可选）")) }, maxLines = 4,
                    colors = marketFieldColors(colors))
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
