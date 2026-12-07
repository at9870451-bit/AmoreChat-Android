package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class EditNumber(val key: String, val label: String, val range: ClosedFloatingPointRange<Float>, val fallback: Float)
private val alphaNumbers = listOf(EditNumber("alpha", "透明度", 0f..1f, 1f))
private val baseNumbers = alphaNumbers + listOf(EditNumber("radius", "圆角", 0f..64f, 18f),
    EditNumber("borderWidth", "边框粗细", 0f..8f, 0f), EditNumber("shadow", "阴影强度", 0f..64f, 0f),
    EditNumber("paddingX", "水平内边距", 0f..64f, 12f), EditNumber("paddingY", "垂直内边距", 0f..64f, 8f))
private val fontSize = EditNumber("fontSize", "字号", 10f..36f, 16.5f)
private val inputNumbers = baseNumbers + listOf(EditNumber("blur", "模糊程度", 0f..64f, 0f),
    EditNumber("glassAlpha", "玻璃透明度", 0f..1f, 1f), EditNumber("height", "最小高度", 32f..220f, 44f),
    EditNumber("bottomInset", "底部间距", 0f..64f, 10f))
private val surfaceColors = listOf("bg" to "背景", "fg" to "文字", "borderColor" to "边框", "shadowColor" to "阴影")
private val weights = listOf("regular" to "标准", "medium" to "中等", "semibold" to "半粗", "bold" to "加粗")

@Composable
internal fun ThemeEditor(vm: AmoreViewModel, draft: ThemeConfig, change: (ThemeConfig) -> Unit, close: () -> Unit, signedIn: Boolean) {
    var zone by remember { mutableStateOf("background") }
    var sub by remember(zone) { mutableStateOf("") }
    var mode by remember { mutableStateOf("default") }
    var name by remember { mutableStateOf(draft.themeName ?: "我的主题") }
    var working by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val path = when (zone) {
        "background" -> if (sub.isBlank()) listOf(zone) else listOf(zone, "perPage", sub)
        "input_bar" -> if (sub.isBlank()) listOf(zone) else listOf(zone, "states", sub)
        "controls" -> listOf("input_bar", "buttons", sub.ifBlank { "attach" })
        "labels" -> listOf("input_bar", "labels", sub.ifBlank { "thinking" })
        "effects" -> listOf("animations", sub.ifBlank { "snow" })
        "chrome" -> when (sub) {
            "drawer", "bottom" -> listOf("navigation", sub)
            "actionBar", "avatar" -> listOf("cards", sub)
            "floating" -> listOf("buttons", sub)
            "icons", "glass_effect", "cards", "typography" -> listOf(sub)
            else -> listOf("navigation")
        }
        else -> listOf(zone)
    }
    val target = path.drop(1).fold(ThemeStyle(draft.toJson().optJSONObject(path.first()))) { base, key -> base.child(key) }
    val put: (String, Any?) -> Unit = { key, value -> change(draft.editing(path, key, value)) }
    val currentPut by rememberUpdatedState(put)
    val picked = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            working = true
            val imagePath = path
            scope.launch {
                try {
                    val local = vm.cacheThemeImage(uri)
                    change(draft.editing(imagePath, "imageUrl", local).let {
                        if (zone == "background") it.editing(imagePath, "type", "image") else it
                    })
                    note = tr("图片已保存到本机并预览")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { note = tr("图片上传失败，请检查网络和图片大小。") }
                finally { working = false }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("background" to "背景", "user_bubble" to "用户气泡", "assistant_bubble" to "AI 气泡",
                "input_bar" to "输入框", "controls" to "功能按钮", "labels" to "功能标签", "chrome" to "导航与卡片", "effects" to "节日与动画")
                .forEach { (key, title) -> FilterChip(zone == key, { if (!working) zone = key }, { Text(tr(title)) }) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                ThemeChatPreview(draft, mode)
                Choice(tr("预览输入状态"), mode, themeInputStates.map { it to stateTitle(it) }) { mode = it }
            }
            item {
                when (zone) {
                    "background" -> {
                        Choice(tr("背景页面"), sub, listOf("" to "全局", "chat" to "聊天", "sidebar" to "抽屉", "settings" to "设置")) { sub = it }
                        Choice(tr("填充"), target.text("type") ?: "color", listOf("color" to "纯色", "gradient" to "渐变", "image" to "图片")) { type ->
                            var next = draft.editing(path, "type", type)
                            if (type == "gradient" && target.colors().isEmpty()) next = next.editing(path, "colors", org.json.JSONArray(listOf("#1D3557", "#457B9D")))
                            change(next)
                        }
                        ColorEditor("底色", target.hex("color"), "#FFFFFF") { put("color", it) }
                        if (target.text("type") == "gradient") {
                            val colors = target.colors().ifEmpty { listOf(Color(0xFF1D3557), Color(0xFF457B9D)) }
                            colors.forEachIndexed { index, color -> ColorEditor("渐变色 ${index+1}", hex(color), hex(color)) { value ->
                                put("colors", org.json.JSONArray(colors.mapIndexed { i, c -> if (i == index) value else hex(c) }))
                            } }
                        }
                        NumberEditors(target, alphaNumbers + listOf(EditNumber("angle", "渐变角度", 0f..360f, 90f),
                            EditNumber("blur", "模糊", 0f..64f, 0f), EditNumber("overlayAlpha", "遮罩", 0f..1f, 0f),
                            EditNumber("scale", "缩放", 1f..3f, 1f), EditNumber("cropX", "裁剪横向位置", 0f..1f, 0.5f),
                            EditNumber("cropY", "裁剪纵向位置", 0f..1f, 0.5f)), put)
                        Choice(tr("图片裁剪方式"), target.text("fit") ?: "fill", listOf("fill" to "铺满", "fit" to "完整")) { put("fit", it) }
                    }
                    "user_bubble", "assistant_bubble" -> {
                        ColorEditors(target, surfaceColors, put)
                        NumberEditors(target, baseNumbers + fontSize + EditNumber("maxWidthRatio", "最大宽度比例", 0.35f..1f, 0.8f), put)
                        Choice(tr("字重"), target.text("fontWeight") ?: "regular", weights) { put("fontWeight", it) }
                    }
                    "input_bar" -> {
                        Choice(tr("编辑状态"), sub, listOf("" to "基础") + themeInputStates.map { it to stateTitle(it) }) { sub = it; mode = it.ifBlank { "default" } }
                        ColorEditors(target, surfaceColors, put)
                        NumberEditors(target, inputNumbers, put)
                        if (sub.isBlank()) {
                            ColorEditors(target, listOf("placeholder" to "占位文字", "caret" to "光标", "innerBg" to "输入区域背景"), put)
                            NumberEditors(target, listOf(fontSize, EditNumber("lineSpacing", "行间距", 0f..64f, 0f),
                                EditNumber("innerAlpha", "输入区域透明度", 0f..1f, 1f)), put)
                            Choice(tr("字重"), target.text("fontWeight") ?: "regular", weights) { put("fontWeight", it) }
                            Choice(tr("输入文字对齐"), target.text("alignment") ?: "start", listOf("start" to "起始", "center" to "居中", "end" to "末尾")) { put("alignment", it) }
                        }
                    }
                    "controls" -> ControlEditor(sub.ifBlank { "attach" }, { sub = it }, target, put, draft, path, change)
                    "labels" -> {
                        Choice(tr("标签"), sub.ifBlank { "thinking" }, listOf("thinking" to "深度思考", "search" to "智能搜索")) { sub = it }
                        ColorEditors(target, surfaceColors.take(3) + listOf("icon" to "图标", "onBg" to "选中背景", "onFg" to "选中文字", "onIcon" to "选中图标"), put)
                        NumberEditors(target, baseNumbers.take(3) + EditNumber("gap", "图标间距", 0f..64f, 5f), put)
                    }
                    "chrome" -> ChromeEditor(sub, { sub = it }, target, put)
                    "effects" -> {
                        Choice(tr("节日效果"), sub.ifBlank { "snow" }, listOf("snow" to "飘雪", "fireworks" to "烟花", "splash" to "启动装饰")) { sub = it }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("启用效果"), Modifier.weight(1f)); Switch(target.enabled() == true, { put("enabled", it) })
                        }
                        if (sub == "splash") Choice(tr("节日"), target.text("festival").orEmpty(), listOf("christmas" to "圣诞", "spring" to "春节")) { put("festival", it) }
                        else NumberEditors(target, listOf(EditNumber("density", "粒子密度", 1f..48f, 24f),
                            EditNumber("speed", "动画速度", 0.25f..3f, 1f)), put)
                    }
                }
                if (zone in listOf("background", "user_bubble", "assistant_bubble") || (zone == "input_bar" && sub.isBlank()) || (zone == "effects" && sub == "splash")) {
                    target.imageUrl?.let { ThemeImage(it, Modifier.fillMaxWidth().height(100.dp)) }
                    Row {
                        TextButton(onClick = { picked.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = signedIn && !working) { Text(tr("选择并上传图片")) }
                        if (target.imageUrl != null) TextButton(onClick = { currentPut("imageUrl", null) }, enabled = !working) { Text(tr("去掉图片")) }
                    }
                    if (!signedIn) Text(tr("登录后可上传图片"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        (ThemeManager.lastError ?: note.takeIf { it.isNotBlank() })?.let { Text(it, Modifier.padding(horizontal = 12.dp)) }
        if (signedIn) Text(tr("主题只保存在本机，此应用不会同步到其他设备。"), Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true, label = { Text(tr("主题名称")) })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
            TextButton(onClick = close, enabled = !working) { Text(tr("返回")) }
            TextButton(onClick = { if (ThemeManager.saveDraft(draft.custom(name))) note = tr("已保存本机草稿") }, enabled = !working) { Text(tr("保存草稿")) }
            Button(enabled = !working && !ThemeManager.busy, onClick = { scope.launch {
                if (vm.saveCustomTheme(draft.custom(name))) {
                    ThemeManager.saveDraft(null); note = tr("已本机应用；主题收藏和应用不会同步到其他设备")
                }
            } }) { Text(tr("本机应用")) }
        }
    }
}

@Composable
private fun ControlEditor(kind: String, choose: (String) -> Unit, style: ThemeStyle, put: (String, Any?) -> Unit,
                          draft: ThemeConfig, path: List<String>, change: (ThemeConfig) -> Unit) {
    Choice(tr("功能按钮"), kind, themeButtons.zip(listOf("附件", "发送", "语音", "电话配置", "思考", "搜索", "图片", "文件")), choose)
    if (kind == "call") Text(tr("此客户端没有 AI 电话控件；配置可保留供兼容客户端使用。"))
    ColorEditors(style, listOf("bg" to "按钮底色", "icon" to "图标", "borderColor" to "边框"), put)
    NumberEditors(style, baseNumbers.take(3) + listOf(EditNumber("iconSize", "图标尺寸", 10f..32f, 19f),
        EditNumber("minSize", "按键尺寸", 44f..64f, 44f), EditNumber("pressedAlpha", "按下透明度", 0f..1f, 0.85f),
        EditNumber("disabledAlpha", "禁用透明度", 0f..1f, 0.35f)), put)
    Choice(tr("图标形状"), style.text("glyph") ?: "default", listOf("default" to "原有", "circle" to "圆形", "star" to "星", "heart" to "心", "sparkle" to "闪光")) { put("glyph", it) }
    for (state in listOf("pressed" to "按下", "disabled" to "禁用")) {
        Text(tr(state.second), style = MaterialTheme.typography.titleSmall)
        ColorEditors(style.child(state.first), listOf("bg" to "背景", "icon" to "图标")) { key, value ->
            change(draft.editing(path + state.first, key, value))
        }
    }
}

@Composable
private fun ChromeEditor(sub: String, select: (String) -> Unit, style: ThemeStyle, put: (String, Any?) -> Unit) {
    Choice(tr("组件"), sub, listOf("" to "顶部导航", "drawer" to "左侧抽屉", "bottom" to "底部栏",
        "cards" to "卡片", "actionBar" to "消息操作", "floating" to "悬浮按钮", "avatar" to "头像", "icons" to "图标", "typography" to "字体", "glass_effect" to "毛玻璃"), select)
    when (sub) {
        "icons" -> { ColorEditors(style, listOf("tint" to "图标颜色"), put); NumberEditors(style, listOf(EditNumber("size", "图标尺寸", 10f..32f, 20f)), put) }
        "typography" -> {
            ColorEditors(style, listOf("fg" to "正文颜色", "muted" to "辅助文字"), put)
            NumberEditors(style, listOf(EditNumber("titleSize", "标题字号", 10f..36f, 22f), EditNumber("bodySize", "正文字号", 10f..36f, 16.5f),
                EditNumber("captionSize", "辅助字号", 10f..36f, 12f), EditNumber("lineHeight", "行高倍率", 1f..2.5f, 1.18f)), put)
            Choice(tr("字体"), style.text("fontFamily") ?: "sans-serif", listOf("sans-serif" to "系统", "serif" to "衬线", "monospace" to "等宽")) { put("fontFamily", it) }
        }
        "glass_effect" -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("启用毛玻璃"), Modifier.weight(1f)); Switch(style.enabled() == true, { put("enabled", it) })
            }
            ColorEditors(style, listOf("tint" to "色调"), put)
            NumberEditors(style, alphaNumbers + EditNumber("blur", "模糊程度", 0f..64f, 0f), put)
        }
        else -> {
            ColorEditors(style, surfaceColors + listOf("divider" to "分割线"), put)
            NumberEditors(style, baseNumbers.take(4) + listOf(EditNumber("blur", "模糊程度", 0f..64f, 0f),
                EditNumber("titleSize", "标题字号", 10f..36f, 17f)), put)
        }
    }
}

@Composable
private fun Choice(label: String, current: String, values: List<Pair<String, String>>, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(tr(values.firstOrNull { it.first == current }?.second ?: "选择")) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                values.forEach { (key, title) -> DropdownMenuItem(text = { Text(tr(title)) }, onClick = { open = false; change(key) }) }
            }
        }
    }
}

@Composable
private fun NumberEditors(style: ThemeStyle, fields: List<EditNumber>, change: (String, Any?) -> Unit) {
    for (field in fields) {
        val current = style.number(field.key, field.range) ?: field.fallback
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(field.label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(String.format(java.util.Locale.ROOT, "%.2f", current), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { change(field.key, null) }) { Text(tr("默认")) }
        }
        Slider(current, { change(field.key, it) }, Modifier.fillMaxWidth(), valueRange = field.range)
    }
}

@Composable
private fun ColorEditors(style: ThemeStyle, fields: List<Pair<String, String>>, change: (String, Any?) -> Unit) {
    for ((key, title) in fields) ColorEditor(title, style.hex(key), if (key in setOf("fg", "icon", "onFg")) "#202124" else "#FFFFFF") { change(key, it) }
}

private fun hex(color: Color): String {
    val a = color.toArgb()
    return String.format(java.util.Locale.ROOT, "#%08X", (a.toLong() and 0xFFFFFF) shl 8 or ((a.toLong() ushr 24) and 255))
}

@Composable
private fun ColorEditor(label: String, value: String?, fallback: String, change: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val selected = parseThemeColor(value ?: fallback) ?: Color.White
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(tr(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { open = true }) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(selected).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            Spacer(Modifier.width(6.dp)); Text(value ?: tr("系统默认"))
        }
        if (value != null) TextButton(onClick = { change(null) }) { Text(tr("清除")) }
    }
    if (open) {
        var r by remember { mutableFloatStateOf(selected.red) }; var g by remember { mutableFloatStateOf(selected.green) }
        var b by remember { mutableFloatStateOf(selected.blue) }; var a by remember { mutableFloatStateOf(selected.alpha) }
        val color = Color(r,g,b,a)
        AlertDialog(onDismissRequest = { open = false }, title = { Text(tr(label)) }, text = {
            Column {
                Box(Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(color))
                Text(hex(color))
                Slider(r, { r = it }); Slider(g, { g = it }); Slider(b, { b = it }); Slider(a, { a = it })
            }
        }, confirmButton = { TextButton(onClick = { change(hex(color)); open = false }) { Text(tr("使用颜色")) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(tr("取消")) } })
    }
}

private fun stateTitle(value: String) = when(value) {
    "keyboard" -> "键盘"; "focus" -> "聚焦"; "typing" -> "输入中"; "expanded" -> "多行展开"
    "sending" -> "发送中"; "recording" -> "录音"; "call" -> "通话配置"; else -> "默认"
}
