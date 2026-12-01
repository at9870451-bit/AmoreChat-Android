package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DataUi(vm: AmoreViewModel, state: AppState) {
    var clear by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var pickerError by remember { mutableStateOf("") }
    var webImport by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                // Explicit user-selected directory only. Root conversations.json, no broad or recursive scan.
                val treeId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(uri, treeId)
                var selected: android.net.Uri? = null
                context.contentResolver.query(children, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                    var count = 0
                    while (cursor.moveToNext() && ++count <= 2000) {
                        if (cursor.getString(1).equals("conversations.json", ignoreCase = true)) {
                            require(selected == null)
                            selected = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                        }
                    }
                }
                selected?.let(vm::prepareImport) ?: run { pickerError = tr("所选目录根层没有 conversations.json。请选择官网原始 ZIP，或包含该文件的导出目录；不会递归读取其他文件。") }
            }.onFailure { pickerError = tr("无法读取所选目录，请改用官网原始 ZIP。") }
        }
    }
    if (webImport) { DeepSeekWebImportUi(vm) { webImport = false }; return }
    val importing = state.importPreview != null
    val ready = !state.loading && !state.generating && !importing
    val input = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.prepareImport(uri)
    }
    val output = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportTo(uri)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SectionCard(tr("本机数据")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${state.sessions.size} 段对话 · ${state.sessions.sumOf { it.messages.size }} 条消息", style = MaterialTheme.typography.titleMedium)
                MutedNote(tr("聊天保存在当前设备。卸载应用或清除应用存储可能永久删除数据，建议定期导出。登录不是聊天云同步。"))
            }
        }
        SectionCard(tr("备份与迁移")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("从 JSON 或 DeepSeek ZIP 导入"), style = MaterialTheme.typography.titleMedium)
                MutedNote(tr("通过系统文件选择器读取兼容的 AmoreChat JSON。先预览对话数量、重复记录及警告，再由你确认合并；不会直接覆盖本机记录。"))
                OutlinedButton(onClick = {
                    runCatching { input.launch(arrayOf("application/json", "text/json", "application/zip", "application/x-zip-compressed", "text/plain", "application/octet-stream")) }
                        .onFailure { pickerError = tr("无法打开系统文件选择器。") }
                }, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.FileOpen, null); Spacer(Modifier.width(8.dp)); T("选择文件并预览")
                }
                OutlinedButton(onClick = {
                    runCatching { folder.launch(null) }.onFailure { pickerError = tr("无法打开系统目录选择器。") }
                }, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("选择目录") }
                MutedNote(tr("目录导入只选择根层 conversations.json；不递归扫描，也不迁移目录附件。完整官方导出优先选择原始 ZIP。"))
                OutlinedButton(onClick = { webImport = true }, enabled = ready, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("DeepSeek 官网导入") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(tr("导出 JSON"), style = MaterialTheme.typography.titleMedium)
                MutedNote(tr("由系统“创建文件”选择保存位置。备份含聊天正文，请谨慎保存和分享。账号登录凭据与 API Key 不属于聊天归档。缺失的本机附件无法凭路径迁移恢复。"))
                OutlinedButton(onClick = { export = true }, enabled = ready,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.width(8.dp)); Text(tr("导出聊天备份"))
                }
            }
        }
        SectionCard(tr("危险操作")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("清空聊天"), style = MaterialTheme.typography.titleMedium)
                MutedNote(tr("移除本机所有对话和草稿。不会注销账号，也不会删除模型配置。此操作不可撤销。"))
                OutlinedButton(onClick = { clear = true }, enabled = ready && state.sessions.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp)); Text(tr("清空本机聊天"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (state.generating) MutedNote(tr("当前正在生成，请先停止回复再导入、导出或清理数据。"))
        if (pickerError.isNotBlank()) Text(pickerError, color = MaterialTheme.colorScheme.error)
    }
    if (clear) ConfirmAction(tr("清空所有本机聊天？"), "将移除 ${state.sessions.size} 段对话及草稿，无法撤销。请先导出需要保留的内容。", tr("确认清空"),
        onDismiss = { clear = false }, destructive = true) { clear = false; vm.clearChats() }
    if (export) ConfirmAction(tr("导出聊天备份？"), tr("生成包含聊天正文的 JSON 文件。请确认你信任所选保存位置，不要公开分享私人聊天。"), tr("选择保存位置"),
        onDismiss = { export = false }) {
        export = false
        runCatching { output.launch("AmoreChat-${java.time.LocalDate.now()}.json") }
            .onFailure { pickerError = tr("无法打开系统创建文件页面。") }
    }
}
