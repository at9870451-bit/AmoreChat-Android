package app.amorechat.android

import android.net.Uri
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun WorldBookScreen(vm: AmoreViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var library by remember { mutableStateOf(vm.contextLibrary()) }
    var editing by remember { mutableStateOf<WorldBook?>(null) }
    var creating by remember { mutableStateOf(false) }
    fun save(next: ContextLibrary) { library = next; vm.updateContextLibrary(next) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PageHeader(tr("世界书"), onBack = onBack, trailing = {
            IconButton(onClick = { creating = true }) {
                Icon(Icons.Outlined.Add, tr("新增世界书"), Modifier.size(22.dp))
            }
        })
        if (library.worldBooks.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.MenuBook, null, Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text(tr("还没有世界书"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text(tr("添加名称、简介，并从 docx、md、txt 或 pdf 导入正文。"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { creating = true }) { Text(tr("新增世界书")) }
            }
        } else LazyColumn(Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(tr("启用的世界书（常驻与关键词条目）全文注入每次请求，不截断、不显示在聊天正文。"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            items(library.worldBooks, key = { it.id }) { book ->
                Surface(shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clickable { editing = book }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(book.name.ifBlank { tr("未命名世界书") }, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (book.description.isNotBlank()) Text(book.description,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text((if (book.constant) tr("常驻") else tr("关键词：") + book.keywords.ifBlank { tr("未填") }) +
                                " · " + if (book.content.isBlank()) tr("暂无正文") else tr("${book.content.length} 字"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        Switch(checked = book.enabled, onCheckedChange = { on ->
                            save(library.copy(worldBooks = library.worldBooks.map {
                                if (it.id == book.id) it.copy(enabled = on) else it
                            }))
                        })
                    }
                }
            }
        }
    }

    val newDraft = remember(creating) { if (creating) WorldBook() else null }
    val draft = editing ?: newDraft
    if (draft != null) {
        WorldBookEditor(vm, draft, onDismiss = { editing = null; creating = false }) { saved ->
            val next = if (library.worldBooks.any { it.id == saved.id })
                library.copy(worldBooks = library.worldBooks.map { if (it.id == saved.id) saved else it })
            else library.copy(worldBooks = library.worldBooks + saved)
            save(next); editing = null; creating = false
        }
    }
}

@Composable
private fun WorldBookEditor(vm: AmoreViewModel, initial: WorldBook, onDismiss: () -> Unit,
                            onSave: (WorldBook) -> Unit) {
    val scope = rememberCoroutineScope()
    var value by remember(initial.id) { mutableStateOf(initial) }
    var error by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            importing = true; error = ""
            scope.launch {
                runCatching { vm.importContextText(uri) }
                    .onSuccess { (name, text) ->
                        // 自动识别填入：名字/简介/正文都从文件里认，不用手填。
                        val parsed = ContextJson.imported(name, text)
                        value = value.copy(
                            name = parsed.name.ifBlank { value.name },
                            description = parsed.description.ifBlank { value.description },
                            content = parsed.body)
                    }
                    .onFailure { error = it.message ?: tr("导入失败。") }
                importing = false
            }
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("世界书")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value.name, { value = value.copy(name = it.take(120)) },
                label = { Text(tr("名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value.description, { value = value.copy(description = it) },
                label = { Text(tr("简介")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("常驻条目"))
                    Text(tr("关掉则为关键词条目；启用后两者都每轮全文注入。"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = value.constant, onCheckedChange = { value = value.copy(constant = it) })
            }
            if (!value.constant) OutlinedTextField(value.keywords,
                { value = value.copy(keywords = it) },
                label = { Text(tr("触发关键词（逗号分隔）")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    runCatching { picker.launch("*/*") }.onFailure { error = tr("无法打开文件选择器。") }
                }, enabled = !importing) { Icon(Icons.Outlined.UploadFile, null, Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text(tr("导入 docx/md/txt/pdf")) }
                if (importing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            OutlinedTextField(value.content, { value = value.copy(content = it) },
                label = { Text(tr("正文")) }, minLines = 8, maxLines = 16, modifier = Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("启用"), Modifier.weight(1f))
                Switch(checked = value.enabled, onCheckedChange = { value = value.copy(enabled = it) })
            }
        }
    }, confirmButton = {
        TextButton(onClick = {
            if (value.name.isBlank() && value.content.isBlank()) { error = tr("请填写名称或正文。"); return@TextButton }
            onSave(value.copy(name = value.name.trim().ifBlank { "世界书" }))
        }) { Text(tr("保存")) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消")) } })
}

@Composable
internal fun PersonaScreen(vm: AmoreViewModel, onBack: () -> Unit) {
    var library by remember { mutableStateOf(vm.contextLibrary()) }
    var editing by remember { mutableStateOf<PersonaProfile?>(null) }
    var creating by remember { mutableStateOf(false) }
    fun save(next: ContextLibrary) { library = next; vm.updateContextLibrary(next) }

    val newPersona = remember(creating) { if (creating) PersonaProfile() else null }
    if (editing != null || newPersona != null) {
        PersonaEditor(vm, editing ?: newPersona!!, onBack = { editing = null; creating = false }) { saved ->
            val exists = library.personas.any { it.id == saved.id }
            val next = if (exists) library.copy(personas = library.personas.map { if (it.id == saved.id) saved else it })
            else library.copy(personas = library.personas + saved, selectedPersonaId = saved.id)
            save(next); editing = null; creating = false
        }
        return
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PageHeader(tr("人设"), onBack = onBack, trailing = {
            IconButton(onClick = { creating = true }) {
                Icon(Icons.Outlined.Add, tr("新增人设"), Modifier.size(22.dp))
            }
        })
        if (library.personas.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.Person, null, Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text(tr("还没有人设"), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Text(tr("基础设置、提示词和长期记忆会作为独立系统上下文注入。"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { creating = true }) { Text(tr("新增人设")) }
            }
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(tr("同时只启用一个人设；点按编辑，勾选切换当前人设。"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            items(library.personas, key = { it.id }) { persona ->
                Surface(shape = RoundedCornerShape(18.dp),
                    color = if (persona.id == library.selectedPersonaId) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clickable { editing = persona }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(persona.name.ifBlank { tr("未命名人设") }, fontWeight = FontWeight.SemiBold)
                            if (persona.description.isNotBlank()) Text(persona.description,
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(tr("注入类型：${persona.globalInjectionType.label}"), fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        RadioButton(selected = persona.id == library.selectedPersonaId, onClick = {
                            save(library.copy(selectedPersonaId = if (library.selectedPersonaId == persona.id) "" else persona.id))
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonaEditor(vm: AmoreViewModel, initial: PersonaProfile, onBack: () -> Unit, onSave: (PersonaProfile) -> Unit) {
    val context = LocalContext.current
    var value by remember(initial.id) { mutableStateOf(initial) }
    var tab by rememberSaveable(initial.id) { mutableIntStateOf(0) }
    var importError by remember { mutableStateOf("") }
    var showAllowedApps by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching { vm.importContextText(uri) }.onSuccess { (fileName, text) ->
                // txt/md/docx/pdf/json 都自动识别填入名字/简介/设定，
                // 不再只认角色卡 JSON、其余文件直接报错。
                val p = ContextJson.persona(text)
                val parsed = ContextJson.imported(fileName, text)
                value = value.copy(
                    name = parsed.name.ifBlank { value.name },
                    description = parsed.description.ifBlank { value.description },
                    basic = parsed.body.ifBlank { value.basic },
                    systemPrompt = p?.systemPrompt?.ifBlank { value.systemPrompt } ?: value.systemPrompt,
                    instruction = p?.instruction?.ifBlank { value.instruction } ?: value.instruction)
                importError = ""
            }.onFailure { importError = it.message ?: tr("导入失败。") }
        }
    }
    val tabs = listOf(tr("基础设置"), tr("提示词"), tr("记忆"), tr("音色与主动"))
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PageHeader(if (initial.name.isBlank()) tr("新增人设") else tr("编辑人设"), onBack = onBack, trailing = {
            TextButton(onClick = {
                onSave(value.copy(name = value.name.trim().ifBlank { tr("未命名人设") }))
            }) { Text(tr("保存"), fontWeight = FontWeight.SemiBold) }
        })
        TabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { i, title -> Tab(selected = tab == i, onClick = { tab = i },
                text = { Text(title) }) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (tab) {
                0 -> {
                    OutlinedTextField(value.name, { value = value.copy(name = it.take(120)) },
                        label = { Text(tr("人设名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value.description, { value = value.copy(description = it) },
                        label = { Text(tr("简介")) }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value.basic, { value = value.copy(basic = it) },
                        label = { Text(tr("基础设置")) }, minLines = 6, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { runCatching { picker.launch("*/*") }.onFailure { importError = tr("无法打开文件选择器。") } }) {
                        Icon(Icons.Outlined.UploadFile, null, Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text(tr("导入文件自动识别"))
                    }
                    if (importError.isNotBlank()) Text(importError, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    Text(tr("全局注入类型"), fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlobalInjectionType.entries.forEach { type ->
                            FilterChip(selected = value.globalInjectionType == type,
                                onClick = { value = value.copy(globalInjectionType = type) },
                                label = { Text(type.label) })
                        }
                    }
                    Text(tr("选择“自动”时不添加类型标签。"), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                1 -> {
                    OutlinedTextField(value.systemPrompt, { value = value.copy(systemPrompt = it) },
                        label = { Text(tr("系统提示词")) }, minLines = 5, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("独立对话系统提示")); Text(tr("与普通系统提示词分开保存"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.independentEnabled, onCheckedChange = { value = value.copy(independentEnabled = it) })
                    }
                    OutlinedTextField(value.independentPrompt, { value = value.copy(independentPrompt = it) },
                        label = { Text(tr("独立对话系统提示词")) }, minLines = 4, modifier = Modifier.fillMaxWidth(),
                        enabled = value.independentEnabled)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("独立对话指令注入")); Text(tr("作为额外指令发送"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.instructionEnabled, onCheckedChange = { value = value.copy(instructionEnabled = it) })
                    }
                    OutlinedTextField(value.instruction, { value = value.copy(instruction = it) },
                        label = { Text(tr("指令")) }, minLines = 4, modifier = Modifier.fillMaxWidth(),
                        enabled = value.instructionEnabled)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("追加当前时间")); Text(tr("每次请求注入本机当前时间"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.appendTime, onCheckedChange = { value = value.copy(appendTime = it) })
                    }
                }
                2 -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("使用长期记忆")); Text(tr("保存并启用记忆检索"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.memoryEnabled, onCheckedChange = { value = value.copy(memoryEnabled = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("允许回忆过去对话")); Text(tr("只在开启长期记忆后生效"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.recallPast, onCheckedChange = { value = value.copy(recallPast = it) },
                            enabled = value.memoryEnabled)
                    }
                    NumberField(tr("记忆注入条数"), value.memoryCount, 0, 50) { value = value.copy(memoryCount = it) }
                    Text(tr("启用的世界书（常驻与关键词条目）全部全文注入，不再按条数截断。"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(tr("记忆检索只读取本机已有会话，按当前问题做有限关键词匹配，不请求服务器，也不上传统计。"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    Text(tr("人设音色"), fontWeight = FontWeight.SemiBold)
                    Text(tr("朗读与主动语音按这个音色合成；不选则跟随全局远程音色，再不行改系统朗读。"),
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RemoteVoicePicker(vm, value.voiceId, tr("跟随全局音色")) { voiceId ->
                        value = value.copy(voiceId = voiceId)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("语音输出（主动语音）"))
                            Text(tr("关闭后该人设只回文字：全局「AI语音回复」开着也不合成语音条、不自动朗读。开启后全局开则每条语音，全局关则按下方频率。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.proactiveVoice,
                            onCheckedChange = { value = value.copy(proactiveVoice = it) })
                    }
                    if (value.proactiveVoice) FrequencyChips(value.proactiveVoiceFrequency) {
                        value = value.copy(proactiveVoiceFrequency = it)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("主动图片"))
                            Text(tr("回复后按频率自动生成配图并显示在消息下。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.proactiveImage,
                            onCheckedChange = { value = value.copy(proactiveImage = it) })
                    }
                    if (value.proactiveImage) FrequencyChips(value.proactiveImageFrequency) {
                        value = value.copy(proactiveImageFrequency = it)
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("人设引擎（活人感 + 记忆）"))
                            Text(tr("默认开启：说话口语半截话、具体动作禁抽象词、记仇记恩翻旧账带细节；关键记忆本地提取、世界书按相关性注入。全局开关在设置里。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.engineEnabled,
                            onCheckedChange = { value = value.copy(engineEnabled = it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("自主模式"))
                            Text(tr("你没对话时，TA 也会自己在小手机里活动：按频率真调当前模型，轮换写笔记、日记、假微信消息和动态，存本机并横幅提醒你。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.autonomousEnabled,
                            onCheckedChange = { value = value.copy(autonomousEnabled = it) })
                    }
                    if (value.autonomousEnabled) {
                        Text(tr("生成间隔"), fontWeight = FontWeight.SemiBold)
                        AutonomousInterval.entries.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { interval ->
                                    FilterChip(
                                        selected = value.autonomousCustomMinutes <= 0 &&
                                            value.autonomousInterval == interval,
                                        onClick = { value = value.copy(
                                            autonomousInterval = interval,
                                            autonomousCustomMinutes = 0) },
                                        label = { Text(tr(interval.label)) })
                                }
                            }
                        }
                        CustomIntervalRow(value.autonomousCustomMinutes) { minutes ->
                            value = value.copy(autonomousCustomMinutes = minutes)
                        }
                        Text(tr("App 打开时定时循环生成；后台由系统周期任务尽力生成（可能被系统推迟），重新打开会补跑错过的轮次（最多补 3 轮，防刷额度）。每次生成都会消耗当前模型的额度，失败会静默重试、不写假内容。"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(vm.autonomousStatus(value.id), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = {
                            // 先保存当前设置，再立即生成一轮试运行（结果横幅提醒）。
                            onSave(value.copy(name = value.name.trim()
                                .ifBlank { tr("未命名人设") }))
                            vm.generateAutonomousNow(value.id)
                        }) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp)); Text(tr("保存并立即生成一次"))
                        }
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("会话自主聊天"))
                            Text(tr("开启后 TA 会按频率主动在会话里找你聊天，直接发到当前会话。每次都会消耗当前模型额度，失败自动重试、不写假内容。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.autonomousChatEnabled,
                            onCheckedChange = { value = value.copy(autonomousChatEnabled = it) })
                    }
                    if (value.autonomousChatEnabled) {
                        Text(tr("聊天频率"), fontWeight = FontWeight.SemiBold)
                        AutonomousInterval.entries.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { interval ->
                                    FilterChip(
                                        selected = value.autonomousChatCustomMinutes <= 0 &&
                                            value.autonomousChatInterval == interval,
                                        onClick = { value = value.copy(
                                            autonomousChatInterval = interval,
                                            autonomousChatCustomMinutes = 0) },
                                        label = { Text(tr(interval.label)) })
                                }
                            }
                        }
                        CustomIntervalRow(value.autonomousChatCustomMinutes) { minutes ->
                            value = value.copy(autonomousChatCustomMinutes = minutes)
                        }
                        Text(vm.autonomousChatStatus(value.id), fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = {
                            // 保存后立刻让 TA 主动发一条，验证主动聊天通不通。
                            onSave(value.copy(name = value.name.trim()
                                .ifBlank { tr("未命名人设") }))
                            vm.generateAutonomousChatNow(value.id)
                        }) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp)); Text(tr("保存并立即让 TA 发一条"))
                        }
                    }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(tr("给 TA 锁手机的权利"))
                            Text(tr("开启只是授权，不会立刻锁手机。保存后由 TA 自己决定锁不锁、锁多久：TA 决定锁了，锁定期内打开未勾选的其他 App 才会被拦回 AmoreChat，到期自动解开，TA 也能提前解锁。需要使用情况权限和悬浮窗权限；系统设置放行，方便回去关权限。主聊天里要选中这个人设，TA 才知道自己有这个权利（会话自主聊天不受影响）。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Switch(checked = value.phoneLockEnabled, onCheckedChange = { on ->
                            value = value.copy(phoneLockEnabled = on)
                            if (on && !PhoneLock.hasUsageAccess(context))
                                PhoneLock.openUsageSettings(context)
                            else if (on && !android.provider.Settings.canDrawOverlays(context))
                                PhoneLock.openOverlaySettings(context)
                        })
                    }
                    if (value.phoneLockEnabled) {
                        val usageOk = PhoneLock.hasUsageAccess(context)
                        val overlayOk = android.provider.Settings.canDrawOverlays(context)
                        Text(tr(if (usageOk && overlayOk) "两项权限已开。保存后等 TA 决定，不会立刻锁；关掉开关并保存会立刻解锁并收回权利。"
                            else "权限还没开齐：使用情况${if (usageOk) "已开" else "未开"}，悬浮窗${if (overlayOk) "已开" else "未开"}。"),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!usageOk) OutlinedButton(onClick = { PhoneLock.openUsageSettings(context) }) {
                            Text(tr("去开使用情况权限"))
                        }
                        if (!overlayOk) OutlinedButton(onClick = { PhoneLock.openOverlaySettings(context) }) {
                            Text(tr("去开悬浮窗权限"))
                        }
                        OutlinedButton(onClick = { showAllowedApps = true }) {
                            Text(tr("勾选能打开的 App（已选 ${value.phoneLockAllowedPackages.size} 个）"))
                        }
                        if (value.phoneLockAllowedPackages.isEmpty())
                            Text(tr("未勾选任何 App：TA 锁手机期间，除 AmoreChat 外全部拦住。"),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    if (showAllowedApps) AllowedAppsDialog(
        selected = value.phoneLockAllowedPackages,
        onDismiss = { showAllowedApps = false },
        onChange = { value = value.copy(phoneLockAllowedPackages = it.distinct()) })
}

@Composable
private fun AllowedAppsDialog(selected: List<String>, onDismiss: () -> Unit,
                              onChange: (List<String>) -> Unit) {
    val context = LocalContext.current
    val apps = remember { PhoneLock.launchableApps(context) }
    var query by remember { mutableStateOf("") }
    val shown = apps.filter { query.isBlank() ||
        it.second.contains(query, true) || it.first.contains(query, true) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("勾选能打开的 App")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("勾选的 App 在 TA 锁手机期间也能打开，其余打开会被拦回 AmoreChat。TA 没锁时都不拦。系统设置始终放行。"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(query, { query = it }, label = { Text(tr("搜索 App")) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                if (apps.isEmpty()) Text(tr("没读到已安装 App 列表。"),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(shown, key = { it.first }) { (pkg, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                onChange(if (pkg in selected) selected - pkg else selected + pkg)
                            }.padding(vertical = 4.dp)) {
                            Checkbox(checked = pkg in selected, onCheckedChange = { on ->
                                onChange(if (on) selected + pkg else selected - pkg)
                            })
                            Column(Modifier.weight(1f)) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(pkg, fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("完成")) } })
}

@Composable
private fun NumberField(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    OutlinedTextField(value.toString(), { raw ->
        raw.filter { it.isDigit() }.take(2).toIntOrNull()?.let { onChange(it.coerceIn(min, max)) }
    }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

/**
 * 自定义间隔：填数字选分钟/小时（1 分钟到 7 天），填了就盖过预设档位；
 * 清空回到预设。输入中不强行改写文本，失焦/保存时以分钟数落盘。
 */
@Composable
private fun CustomIntervalRow(customMinutes: Int, onChange: (Int) -> Unit) {
    var hours by remember(customMinutes) {
        mutableStateOf(customMinutes >= 60 && customMinutes % 60 == 0)
    }
    var text by remember(customMinutes) {
        mutableStateOf(when {
            customMinutes <= 0 -> ""
            customMinutes >= 60 && customMinutes % 60 == 0 -> (customMinutes / 60).toString()
            else -> customMinutes.toString()
        })
    }
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { raw ->
            val digits = raw.filter { it.isDigit() }.take(5)
            text = digits
            val amount = digits.toIntOrNull()
            onChange(when {
                amount == null || amount <= 0 -> 0
                hours -> (amount * 60).coerceAtMost(PersonaProfile.MAX_CUSTOM_MINUTES)
                else -> amount.coerceAtMost(PersonaProfile.MAX_CUSTOM_MINUTES)
            })
        }, label = { Text(tr("自定义时间")) }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            modifier = Modifier.weight(1f))
        FilterChip(selected = !hours, onClick = {
            if (hours) { hours = false
                text.toIntOrNull()?.let { text = (it * 60).toString() } }
        }, label = { Text(tr("分钟")) })
        FilterChip(selected = hours, onClick = {
            if (!hours) { hours = true
                text.toIntOrNull()?.let { text = maxOf(1, it / 60).toString()
                    onChange((maxOf(1, it / 60) * 60)
                        .coerceAtMost(PersonaProfile.MAX_CUSTOM_MINUTES)) } }
        }, label = { Text(tr("小时")) })
    }
    Text(if (customMinutes > 0)
        tr("已自定义：每 ${autonomousIntervalLabel(customMinutes)} 一次（盖过上面的预设，保存后生效）")
        else tr("不填就用上面的预设；可填 1 分钟到 7 天。后台系统周期最快约 15 分钟检查一次，更短的间隔主要靠 App 打开时触发。"),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun FrequencyChips(selected: ProactiveFrequency, onSelect: (ProactiveFrequency) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProactiveFrequency.entries.forEach { frequency ->
            FilterChip(selected = selected == frequency,
                onClick = { onSelect(frequency) },
                label = { Text(tr(frequency.label)) })
        }
    }
}
