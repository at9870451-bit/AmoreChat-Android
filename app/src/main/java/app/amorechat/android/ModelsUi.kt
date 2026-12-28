@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.URI

@Composable
internal fun ModelPicker(state: AppState, onDismiss: () -> Unit, onSelect: (String) -> Unit, onManage: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(tr("选择模型"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            item(key = "server-heading") { MutedNote(tr("服务端模型"), Modifier.padding(12.dp)) }
            if (state.serverModels.isEmpty()) item(key = "server-empty") {
                MutedNote(if (state.account == null) tr("登录后可使用账户的服务端模型。") else tr("暂无可用服务端模型，可在账号页刷新。"), Modifier.padding(12.dp))
            }
            items(state.serverModels, key = { "server-${it.id}" }) { profile ->
                ModelChoice(profile, profile.id == state.preferences.selectedModelId, !state.generating) { onSelect(profile.id) }
            }
            item(key = "local-heading") { MutedNote(tr("本机 API 配置"), Modifier.padding(12.dp)) }
            if (state.models.isEmpty()) item(key = "local-empty") { MutedNote(tr("还没有添加本机模型。"), Modifier.padding(12.dp)) }
            items(state.models, key = { "local-${it.id}" }) { profile ->
                ModelChoice(profile, profile.id == state.preferences.selectedModelId, !state.generating) { onSelect(profile.id) }
            }
        }
        TextButton(onClick = onManage, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Tune, null); Spacer(Modifier.width(8.dp)); Text(tr("添加模型 / 管理配置"))
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ModelChoice(profile: ModelProfile, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 64.dp)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(profile.name, style = MaterialTheme.typography.bodyLarge)
            MutedNote(profile.model + if (profile.server || profile.id.startsWith("server:")) tr(" · 账户额度") else tr(" · 自备 API"))
            ModelCapabilityTags(profile)
        }
        if (selected) Icon(Icons.Outlined.Check, tr("已选择"), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun ModelsUi(vm: AmoreViewModel, state: AppState, onClose: () -> Unit) {
    var editor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ModelProfile?>(null) }
    var deleting by remember { mutableStateOf<ModelProfile?>(null) }
    BackHandler { if (editor) editor = false else onClose() }
    if (editor) {
        ModelEditor(vm, editing, onClose = { editor = false })
        return
    }
    Column(Modifier.fillMaxSize().backgroundSettings()) {
        PageHeader(tr("模型与服务商"), onClose) {
            ActionIcon(Icons.Outlined.Add, tr("添加本机模型"), enabled = !state.generating) { editing = null; editor = true }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "intro") { AdBanner(state.config);MutedNote(tr("选择一个真实模型后才可发送。服务端模型使用账户额度；本机配置直接请求你填写的 HTTPS 接口。")) }
            item(key = "server-title") { Text(tr("服务端模型"), style = MaterialTheme.typography.titleSmall) }
            if (state.serverModels.isEmpty()) item(key = "server-empty") { MutedNote(if (state.account == null) tr("请在设置 → 账号管理中登录；也可以无需登录添加自己的 API。") else tr("暂无服务端模型，请在账号管理中刷新。")) }
            items(state.serverModels, key = { "server-${it.id}" }) { profile ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
                    modifier = amoreStyle()?.let { Modifier.amoreThemedDashed(it, 16.dp) } ?: Modifier) {
                    ModelChoice(profile, state.preferences.selectedModelId == profile.id, !state.generating) { vm.selectModel(profile.id) }
                }
            }
            item(key = "local-title") { Text(tr("本机 API 配置"), style = MaterialTheme.typography.titleSmall) }
            if (state.models.isEmpty()) item(key = "local-empty") { MutedNote(tr("点击右上角 + 添加。可手填模型 ID，不依赖自动发现。")) }
            items(state.models, key = { "local-${it.id}" }) { profile ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
                    modifier = amoreStyle()?.let { Modifier.amoreThemedDashed(it, 16.dp) } ?: Modifier) {
                    Column {
                        ModelChoice(profile, state.preferences.selectedModelId == profile.id, !state.generating) { vm.selectModel(profile.id) }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { editing = profile; editor = true }, enabled = !state.generating,
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("编辑")) }
                            TextButton(onClick = { deleting = profile }, enabled = !state.generating,
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("删除"), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item(key = "add") { OutlinedButton(onClick = { editing = null; editor = true }, enabled = !state.generating,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("添加本机模型")) } }
        }
    }
    deleting?.let { profile -> ConfirmAction(tr("删除模型配置？"), "移除“${profile.name}”及其本机 API Key；聊天记录保留。", tr("删除"),
        onDismiss = { deleting = null }, destructive = true) { vm.deleteModel(profile.id); deleting = null } }
}

@Composable
internal fun Modifier.backgroundSettings(): Modifier = this.then(
    Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
)

@Composable
private fun ModelEditor(vm: AmoreViewModel, original: ModelProfile?, onClose: () -> Unit) {
    val id = remember(original?.id) { original?.id ?: newId() }
    fun inferProvider(url: String) = when {
        url.contains("deepseek.com") -> "DeepSeek"
        url.contains("openai.com") -> "OpenAI"
        url.contains("openrouter.ai") -> "OpenRouter"
        else -> "自定义"
    }
    var provider by remember { mutableStateOf(inferProvider(original?.baseUrl.orEmpty())) }
    var providerMenu by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var base by remember { mutableStateOf(original?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(original?.model.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var thinkingProtocol by remember { mutableStateOf(original?.thinkingProtocol ?: "auto") }
    var appendV1 by remember { mutableStateOf(original?.appendV1 ?: true) }
    var thinking by remember { mutableStateOf(original?.thinking ?: true) }
    var search by remember { mutableStateOf(original?.search ?: false) }
    var discovered by remember { mutableStateOf<List<String>>(emptyList()) }
    var discovering by remember { mutableStateOf(false) }
    var pickModels by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val validUrl = remember(base) {
        runCatching { URI(base.trim()).let { it.scheme == "https" && !it.host.isNullOrBlank() &&
            it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null } }.getOrDefault(false)
    }
    val sameTarget = original != null && original.baseUrl.trimEnd('/') == base.trim().trimEnd('/') &&
        original.appendV1 == appendV1 && inferProvider(original.baseUrl) == provider
    val valid = validUrl && name.isNotBlank() && model.isNotBlank() && !(appendV1 && base.trimEnd('/').endsWith("/v1")) &&
        (sameTarget || key.isNotBlank())
    fun save() {
        if (!valid || discovering) return
        vm.saveModel(ModelProfile(id = id, name = name.trim(), baseUrl = base.trim().trimEnd('/'),
            model = model.trim(), server = false, thinking = thinking, search = search,
            maxOutput = original?.maxOutput ?: 4096, thinkingProtocol = thinkingProtocol, appendV1 = appendV1), key.trim())
        key = ""; onClose()
    }
    BackHandler { key = ""; onClose() }
    Column(Modifier.fillMaxSize().backgroundSettings()) {
        PageHeader(if (original == null) tr("添加模型") else tr("编辑模型"), { key = ""; onClose() }) {
            TextButton(onClick = ::save, enabled = valid && !discovering, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(tr("保存"), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // 服务商
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("服务商"), style = MaterialTheme.typography.labelLarge)
                Box {
                    OutlinedButton(onClick = { providerMenu = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text(provider, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Start)
                        Icon(Icons.Outlined.ExpandMore, null)
                    }
                    AmoreDropdownMenu(providerMenu, { providerMenu = false }, modifier = Modifier.fillMaxWidth(0.9f)) {
                        listOf("DeepSeek" to "https://api.deepseek.com/v1", "OpenAI" to "https://api.openai.com/v1",
                            "OpenRouter" to "https://openrouter.ai/api/v1", "自定义" to "").forEach { (label, url) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = {
                                providerMenu = false; provider = label
                                val defaultUrl = when (label) {
                                    "DeepSeek" -> "https://api.deepseek.com/v1"
                                    "OpenAI" -> "https://api.openai.com/v1"
                                    "OpenRouter" -> "https://openrouter.ai/api/v1"
                                    else -> ""
                                }
                                if (base.isBlank() || base == "https://api.deepseek.com/v1" || base == "https://api.openai.com/v1" ||
                                    base == "https://openrouter.ai/api/v1") base = defaultUrl
                                appendV1 = true
                                if (name.isBlank() || name == "DeepSeek" || name == "OpenAI" || name == "OpenRouter") name = if (label == "自定义") "" else label
                                thinkingProtocol = when (label) { "DeepSeek" -> "thinking"; "OpenRouter" -> "openrouter"; "OpenAI" -> "reasoning_effort"; else -> "auto" }
                                thinking = label != "自定义"; search = label == "OpenRouter"
                                discovered = emptyList(); key = ""; error = ""
                            })
                        }
                    }
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text(tr("配置名称")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            MutedNote(tr("服务商选项只填写参考地址，不表示账号或模型已通过验证。自定义服务需兼容 OpenAI Chat Completions。"))
            // 连接地址
            Text(tr("连接地址"), style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(base, { base = it; discovered = emptyList(); error = "" }, label = { Text("https://…") },
                placeholder = { Text("https://api.example.com/v1") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = base.isNotBlank() && !validUrl, modifier = Modifier.fillMaxWidth())
            CapabilitySwitch(tr("地址后追加 /v1"), "", appendV1) { appendV1 = it }
            MutedNote(tr("按服务商文档填写基础地址。已包含 /v1 的地址请关闭追加选项；不需要 /v1 的服务也请关闭。"))
            // API 密钥
            Text(tr("API 密钥"), style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(key, { key = it; error = "" }, label = { Text(tr("输入 API 密钥")) }, singleLine = true,
                visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { IconButton(onClick = { showKey = !showKey }) {
                    Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        tr(if (showKey) "隐藏密钥" else "显示密钥"))
                } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            MutedNote(when {
                original == null -> tr("密钥仅交给本机加密存储保存，不写入普通偏好设置。")
                sameTarget -> tr("留空则继续使用此配置在本机保存的密钥；输入新密钥可替换。")
                else -> tr("服务商或地址已更改。为避免把旧密钥发送到新地址，请重新输入 API 密钥。")
            })
            // 模型 ID
            Text(tr("模型 ID"), style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(model, { model = it }, label = { Text(tr("输入模型 ID")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii), modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = {
                discovering = true; error = ""
                scope.launch {
                    try {
                        discovered = vm.discover(base.trim(), key.trim(), appendV1).distinct()
                        if (discovered.isEmpty()) error = tr("服务商未返回可选择的模型。仍可手动输入模型 ID。")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = tr("获取模型列表失败，请检查地址、密钥和网络；仍可手动输入模型 ID。") }
                    finally { discovering = false }
                }
            }, enabled = validUrl && key.isNotBlank() && !discovering, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (discovering) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Icon(Icons.Outlined.ArrowCircleDown, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(if (discovering) tr("正在获取模型") else tr("从服务商获取模型列表"))
            }
            if (discovered.isNotEmpty()) OutlinedButton(onClick = { pickModels = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Outlined.FormatListBulleted, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(tr("选择已获取的模型")); Spacer(Modifier.weight(1f)); Text(discovered.size.toString())
            }
            MutedNote(tr("可手动输入模型 ID；获取列表会使用上方地址和密钥向该服务商发送 /models 请求。能获取列表不保证模型可用于聊天。"))
            if (provider == "自定义") {
                Text(tr("模型能力"), style = MaterialTheme.typography.labelLarge)
                var protocols by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { protocols = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text(tr("深度思考协议") + "：" + when (thinkingProtocol) { "auto" -> "自动"; "none" -> "未配置"; else -> thinkingProtocol },
                            Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Start)
                        Icon(Icons.Outlined.ExpandMore, null)
                    }
                    AmoreDropdownMenu(protocols, { protocols = false }) {
                        listOf("auto" to "自动识别", "none" to "未配置", "thinking" to "thinking 参数",
                            "reasoning_effort" to "reasoning_effort", "openrouter" to "OpenRouter 推理",
                            "enable_thinking" to "enable_thinking", "anthropic" to "Anthropic thinking").forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { thinkingProtocol = value; protocols = false })
                        }
                    }
                }
                CapabilitySwitch(tr("兼容 OpenRouter 网页搜索插件"), "", search) { search = it }
                MutedNote(tr("只按服务商文档选用。兼容搜索发送 plugins: web；不兼容的接口可能报错或忽略选项。开启搜索仍需确认费用。"))
            }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }
    if (pickModels) AlertDialog(onDismissRequest = { pickModels = false },
        title = { Text(tr("选择已获取的模型")) },
        text = { LazyColumn(Modifier.heightIn(max = 380.dp)) { itemsIndexed(discovered, key = { index, found -> "$index:$found" }) { _, found ->
            Row(Modifier.fillMaxWidth().clickable { model = found; pickModels = false }.heightIn(min = 48.dp).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(found)
                    ModelCapabilityTags(ModelProfile(name = found, baseUrl = "", model = found,
                        thinking = false, search = false))
                }
                if (found == model) Icon(Icons.Outlined.Check, tr("已选"))
            }
        } } },
        confirmButton = { TextButton(onClick = { pickModels = false }) { Text(tr("取消")) } })
}

@Composable
internal fun CapabilitySwitch(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); if (description.isNotBlank()) MutedNote(description) }
        Switch(checked = checked, onCheckedChange = onChecked, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp))
    }
}


/**
 * 模型能力标签：图片 / 音色 / 搜索 / 推理。
 * 接口 capabilities 优先（连同 supportsThinking/supportsWebSearch 标志），
 * 接口没给能力时才按模型名兜底识别。
 */
internal fun modelCapabilityLabels(profile: ModelProfile): List<String> {
    val labels = LinkedHashSet<String>()
    fun add(label: String) { labels.add(label) }
    if (profile.capabilities.isNotEmpty()) {
        profile.capabilities.forEach { raw ->
            val cap = raw.lowercase()
            when {
                cap.contains("image") || cap.contains("vision") || cap.contains("multimodal") ||
                    cap.contains("图片") || cap.contains("视觉") || cap.contains("生图") -> add("图片")
                cap.contains("audio") || cap.contains("tts") || cap.contains("speech") ||
                    cap.contains("voice") || cap.contains("音色") || cap.contains("语音") -> add("音色")
                cap.contains("search") || cap.contains("web") ||
                    cap.contains("搜索") || cap.contains("联网") -> add("搜索")
                cap.contains("reason") || cap.contains("thinking") ||
                    cap.contains("推理") || cap.contains("思考") -> add("推理")
            }
        }
    } else {
        val name = (profile.name + " " + profile.model + " " + profile.stableModel).lowercase()
        if (listOf("gpt-image", "dall-e", "dalle", "flux", "stable-diffusion", "sdxl",
                "imagen", "midjourney", "qwen-image", "seedream", "nano-banana",
                "vision", "multimodal", "llava", "pixtral", "-vl", "vl-", "gpt-4o",
                "gemini", "claude").any { it in name } ||
            Regex("""\bimage\b""").containsMatchIn(name)) add("图片")
        if (listOf("tts", "speech", "audio", "voice", "whisper", "cosyvoice",
                "fish-speech", "elevenlabs", "realtime").any { it in name }) add("音色")
        if (listOf("search", "sonar", "perplexity", "web-").any { it in name }) add("搜索")
        if (listOf("reasoning", "thinking", "deepseek-r1", "qwq", "-r1", "think").any { it in name } ||
            Regex("""\bo[134]\b""").containsMatchIn(name)) add("推理")
    }
    if (profile.search) add("搜索")
    if (profile.thinking) add("推理")
    return listOf("图片", "音色", "搜索", "推理").filter { it in labels }
}

@Composable
internal fun ModelCapabilityTags(profile: ModelProfile) {
    val labels = modelCapabilityLabels(profile)
    if (labels.isEmpty()) return
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { label ->
            Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.primaryContainer) {
                Text(tr(label), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}
