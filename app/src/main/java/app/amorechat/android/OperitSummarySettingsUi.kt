/* Adapted from Operit ContextSummarySettingsScreen, a3613c86176c555dce34e0274c997e3ffdc4ad3e.
 * LGPL-3.0-only. AmoreChat native Compose settings and accessibility, 2026-12-12. */
package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun OperitSummarySettingsUi(vm: AmoreViewModel, state: AppState) {
    val raw = state.preferences.summaryJson
    var editing by remember { mutableStateOf(state.selectedModel?.id.orEmpty()) }
    val model = state.allModels.firstOrNull { it.id == editing } ?: state.selectedModel ?: state.allModels.firstOrNull()
    var menu by remember { mutableStateOf(false) }
    var summaryMenu by remember { mutableStateOf(false) }
    var viewSummary by remember { mutableStateOf(false) }
    var memoryNetOpen by remember { mutableStateOf(false) }
    val rules = SummaryPreferences.rules(raw)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("会话压缩", style = MaterialTheme.typography.titleLarge)
        Text("摘要会单独请求模型，可能额外消耗 Token 或余额。失败或取消后不自动付费重试，可手动重试。原始历史、附件和媒体始终保留；摘要只用于后续请求。")
        if (model == null) Text("请先在“模型与服务商”添加或选择一个模型。")
        else {
            Box {
                OutlinedButton(onClick = { menu = true }) { Text("设置所属模型：${model.name}") }
                AmoreDropdownMenu(menu, { menu = false }) {
                    state.allModels.forEach { m -> DropdownMenuItem(text = { Text(m.name) }, onClick = { editing = m.id; menu = false }) }
                }
            }
            val settings = SummaryPreferences.settings(raw, model)
            SummaryToggle("启用会话压缩", settings.enabled) { vm.saveSummarySettings(model, settings.copy(enabled = it)) }
            Text("容量为本机估算窗口，1 Ki = 1024 Token；64 Ki / 扩展 200 Ki 是默认值，可填写更大窗口，不代表服务商硬限制。")
            SummaryNumber("模型窗口（Ki Token）", settings.contextKi.toString()) { value ->
                value.toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE / 1024 }?.let { vm.saveSummarySettings(model, settings.copy(contextKi = it)) }
            }
            SummaryToggle("使用扩展窗口", settings.maxMode) { vm.saveSummarySettings(model, settings.copy(maxMode = it)) }
            SummaryNumber("扩展模型窗口（Ki Token）", settings.maxContextKi.toString()) { value ->
                value.toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE / 1024 }?.let { vm.saveSummarySettings(model, settings.copy(maxContextKi = it)) }
            }
            SummaryNumber("Token 比例阈值（0 < 比例 ≤ 1）", settings.threshold.toString(), decimal = true) { value ->
                value.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 && it <= 1 }?.let { vm.saveSummarySettings(model, settings.copy(threshold = it)) }
            }
            SummaryToggle("按用户消息计数触发", settings.byCount) { vm.saveSummarySettings(model, settings.copy(byCount = it)) }
            SummaryNumber("摘要后累计用户消息数", settings.userTurns.toString()) { value ->
                value.toIntOrNull()?.takeIf { it > 0 }?.let { vm.saveSummarySettings(model, settings.copy(userTurns = it)) }
            }
            Text("默认达到窗口的 70%（最高 85%，抵达文本上限前自动压缩）或最近摘要后 16 条用户消息时触发；助手回复不计数。同一消息重试、继续回复不会再次自动请求摘要。摘要生成好之前若已超限，本轮请求会先裁最旧原文兜底，原记录完整保留。")
        OutlinedButton(onClick = { memoryNetOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("查看记忆网图（HTML）") }
        Text("记忆网由本机从会话提取关键记忆节点与关联，每轮按话题相关性召回注入；聊天里让 AI 发记忆网图也会出图。只在本机生成，不上传。")
        if (memoryNetOpen) MemoryNetDialog(state.sessions,
            ContextLibrary.decode(state.preferences.contextJson).selectedPersona?.name,
            ContextLibrary.decode(state.preferences.contextJson).selectedPersona?.id) {
            memoryNetOpen = false }
        }
        HorizontalDivider()
        val chosen = SummaryPreferences.summaryModel(raw)
        Box {
            OutlinedButton(onClick = { summaryMenu = true }) {
                Text("独立摘要模型：" + if (chosen.isBlank()) "跟随当前对话模型" else state.allModels.firstOrNull { it.id == chosen }?.name.orEmpty().ifBlank { "模型已移除，请重选" })
            }
            AmoreDropdownMenu(summaryMenu, { summaryMenu = false }) {
                DropdownMenuItem(text = { Text("跟随当前对话模型") }, onClick = { vm.selectSummaryModel(""); summaryMenu = false })
                state.allModels.forEach { m -> DropdownMenuItem(text = { Text(m.name) }, onClick = { vm.selectSummaryModel(m.id); summaryMenu = false }) }
            }
        }
        Text("四段摘要规则", style = MaterialTheme.typography.titleMedium)
        OperitSummaryPrompt.defaults.forEach { base ->
            val section = rules.sections.firstOrNull { it.id == base.id } ?: base
            fun save(value: SummarySection) = vm.saveSummaryRules(rules.copy(sections =
                OperitSummaryPrompt.defaults.map { d -> if (d.id == value.id) value else rules.sections.firstOrNull { it.id == d.id } ?: d }))
            SummaryToggle(base.title, section.enabled) { save(section.copy(enabled = it)) }
            SummaryText("${base.title}标题", section.title.ifBlank { base.title }) { save(section.copy(title = it)) }
            SummaryText("${base.title}要求", section.instruction.ifBlank { base.instruction }, multiline = true) { save(section.copy(instruction = it)) }
        }
        SummaryText("附加摘要规则", rules.customRules, multiline = true) { vm.saveSummaryRules(rules.copy(customRules = it)) }
        SummaryToggle("附带对话回顾", rules.dialogueReview) { vm.saveSummaryRules(rules.copy(dialogueReview = it)) }
        SummaryText("对话回顾标题", rules.dialogueReviewTitle.ifBlank { "对话回顾" }) { vm.saveSummaryRules(rules.copy(dialogueReviewTitle = it)) }
        HorizontalDivider()
        Text("当前会话：${state.current?.title.orEmpty()}", style = MaterialTheme.typography.titleMedium)
        val running = state.currentSessionId in state.summaryRunning
        val activeModel = state.selectedModel
        val enabled = activeModel?.let { SummaryPreferences.settings(raw, it).enabled } == true
        Text(state.summaryStatus[state.currentSessionId] ?: "尚未生成摘要。未提取文字的附件所在轮次及后续原文保留在模型请求中。",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Button(onClick = vm::compressNow, enabled = enabled && !running && state.current != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("立即压缩当前会话") }
        OutlinedButton(onClick = vm::cancelSummary, enabled = running,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("取消摘要") }
        OutlinedButton(onClick = { viewSummary = !viewSummary }, enabled = state.current?.compaction != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (viewSummary) "收起摘要" else "查看摘要") }
        if (viewSummary) state.current?.compaction?.let { cache ->
            Text("已覆盖 ${cache.coveredIds.size} 条记录；原记录完整保留。")
            SelectionContainer { Text(cache.summary) }
        }
        OutlinedButton(onClick = vm::clearSummary, enabled = state.current?.compaction != null || running,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("清除摘要（保留原始历史）") }
        Text("关闭压缩后，所有模型请求使用完整原历史；重新开启可复用仍有效的摘要。清除后需手动压缩恢复此会话的自动摘要。")
        Text("摘要功能改编自 Operit a3613c86176c555dce34e0274c997e3ffdc4ad3e · LGPL-3.0-only；AmoreChat 原生实现。",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SummaryToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, change, modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun SummaryNumber(label: String, value: String, decimal: Boolean = false, save: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { save(text) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("应用$label") }
}

@Composable
private fun SummaryText(label: String, value: String, multiline: Boolean = false, save: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = !multiline,
        minLines = if (multiline) 3 else 1, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { save(text) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("保存$label") }
}
