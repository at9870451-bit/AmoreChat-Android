@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                    ModelChoice(profile, state.preferences.selectedModelId == profile.id, !state.generating) { vm.selectModel(profile.id) }
                }
            }
            item(key = "local-title") { Text(tr("本机 API 配置"), style = MaterialTheme.typography.titleSmall) }
            if (state.models.isEmpty()) item(key = "local-empty") { MutedNote(tr("点击右上角 + 添加。可手填模型 ID，不依赖自动发现。")) }
            items(state.models, key = { "local-${it.id}" }) { profile ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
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
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var base by remember { mutableStateOf(original?.baseUrl.orEmpty()) }
    var model by remember { mutableStateOf(original?.model.orEmpty()) }
    // Never retrieve an existing secret into Compose, nor save entered secrets with rememberSaveable.
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var thinkingProtocol by remember { mutableStateOf(original?.thinkingProtocol ?: "auto") }
    var appendV1 by remember { mutableStateOf(original?.appendV1 ?: true) }
    var thinking by remember { mutableStateOf(original?.thinking ?: true) }
    var search by remember { mutableStateOf(original?.search ?: false) }
    var output by remember { mutableStateOf((original?.maxOutput ?: 4096).toString()) }
    var discovered by remember { mutableStateOf<List<String>>(emptyList()) }
    var discovering by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val validUrl = remember(base) {
        runCatching { URI(base.trim()).let { it.scheme == "https" && !it.host.isNullOrBlank() &&
            it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null } }.getOrDefault(false)
    }
    val sameTarget = original != null && original.baseUrl.trimEnd('/') == base.trim().trimEnd('/') && original.model == model.trim()
    val valid = validUrl && name.isNotBlank() && model.isNotBlank() &&
        (sameTarget || key.isNotBlank()) && (output.toIntOrNull() ?: 0) in 1..1_000_000
    BackHandler { key = ""; onClose() }
    Column(Modifier.fillMaxSize().backgroundSettings()) {
        PageHeader(if (original == null) tr("添加模型") else tr("编辑模型"), { key = ""; onClose() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            MutedNote(tr("OpenAI 兼容 API。请填写接口的基础地址（例如 https://api.example.com/v1）。只允许 HTTPS，不接受 URL 中的账号密码、查询参数或片段。"))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("DeepSeek" to "https://api.deepseek.com/v1","OpenAI" to "https://api.openai.com/v1","OpenRouter" to "https://openrouter.ai/api/v1").forEach { (label,url)->
                    AssistChip(onClick={base=url;key="";discovered=emptyList();if(name.isBlank())name=label;thinkingProtocol=if(label=="OpenRouter")"openrouter" else if(label=="DeepSeek")"thinking" else "reasoning_effort"},label={Text(label)})
                }
            }
            var protocols by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick={protocols=true}) { Text(tr("思考协议")+": "+thinkingProtocol) }
                DropdownMenu(protocols,{protocols=false}) {
                    listOf("auto" to "自动识别","none" to "不发送","thinking" to "thinking 参数","reasoning_effort" to "reasoning_effort","openrouter" to "OpenRouter 推理","enable_thinking" to "enable_thinking","anthropic" to "Anthropic thinking").forEach { (value,label)->
                        DropdownMenuItem(text={Text(label)},onClick={thinkingProtocol=value;protocols=false})
                    }
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text(tr("显示名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(base, { base = it; discovered = emptyList(); error = "" }, label = { Text("HTTPS Base URL") },
                placeholder = { Text("https://api.example.com/v1") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                isError = base.isNotBlank() && !validUrl, modifier = Modifier.fillMaxWidth())
            CapabilitySwitch("追加 /v1","关闭后保持基础地址原路径；不会重复添加 /v1。",appendV1) { appendV1=it }
            OutlinedTextField(key, { key = it; error = "" }, label = { Text("API Key") }, singleLine = true,
                visualTransformation = if(showKey)androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { IconButton(onClick={showKey=!showKey}) { Icon(if(showKey)Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,if(showKey)tr("隐藏密码") else tr("显示密码")) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            MutedNote(if (original == null) tr("密钥只保存到本机加密存储，不在界面回显。")
                else tr("密钥始终留空显示。相同接口与模型留空可保留旧密钥；更换接口或模型必须重新输入密钥。自动发现需要手动输入密钥。"))
            OutlinedTextField(model, { model = it }, label = { Text(tr("模型 ID（可手动输入）")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = {
                discovering = true; error = ""
                scope.launch {
                    try {
                        discovered = vm.discover(base.trim(), key.trim(),appendV1).distinct()
                        if (discovered.isEmpty()) error = tr("接口未返回可用模型；仍可手动填写模型 ID。")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = tr("发现失败，请检查 HTTPS 地址、密钥和网络；可手动填写模型 ID。") }
                    finally { discovering = false }
                }
            }, enabled = validUrl && key.isNotBlank() && !discovering,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (discovering) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                Text(if (discovering) tr("正在发现模型…") else tr("从接口发现模型"))
            }
            if (discovered.isNotEmpty()) Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    discovered.forEach { found ->
                        Row(Modifier.fillMaxWidth().clickable { model = found; if (name.isBlank()) name = found }
                            .heightIn(min = 48.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(found, Modifier.weight(1f))
                            if (found == model) Icon(Icons.Outlined.Check, tr("已选"))
                        }
                    }
                }
            }
            SectionCard(tr("声明模型能力")) {
                CapabilitySwitch(tr("深度思考"), tr("仅在服务商支持思考协议时开启"), thinking) { thinking = it }
                CapabilitySwitch(tr("智能搜索"), tr("需服务商实际支持搜索，可能额外计费"), search) { search = it }
            }
            OutlinedTextField(output, { output = it.filter(Char::isDigit).take(7) }, label = { Text(tr("最大输出 Token")) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = (output.toIntOrNull() ?: 0) !in 1..1_000_000, modifier = Modifier.fillMaxWidth())
            if (!sameTarget && key.isBlank()) MutedNote(tr("新配置或更换目标后需填写 API Key 才能保存。"))
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = {
                vm.saveModel(ModelProfile(id = id, name = name.trim(), baseUrl = base.trim().trimEnd('/'),
                    model = model.trim(), server = false, thinking = thinking, search = search, maxOutput = output.toInt(),thinkingProtocol=thinkingProtocol,appendV1=appendV1), key.trim())
                key = ""; onClose()
            }, enabled = valid && !discovering, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("保存模型")) }
            MutedNote(tr("能力开关是接口声明，不会为不支持的模型虚构搜索或思考结果。模型响应由所选接口提供。"))
        }
    }
}

@Composable
internal fun CapabilitySwitch(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); if (description.isNotBlank()) MutedNote(description) }
        Switch(checked = checked, onCheckedChange = onChecked, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp))
    }
}
