package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

private enum class SettingsPage(val title: String) {
    Home("设置"), Account("账号与 Token"), Data("数据管理"), Models("模型与服务商"),
    Theme("外观"), Font("字体大小"), Personalization("个性化"), Help("帮助与反馈"), Privacy("隐私与服务说明"),
}

internal fun tokenText(value: Long): String = NumberFormat.getIntegerInstance().format(value)

@Composable
fun SettingsUi(vm: AmoreViewModel, state: AppState, onClose: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.Home) }
    val back = { if (page == SettingsPage.Home) onClose() else page = SettingsPage.Home }
    BackHandler(onBack = back)
    if (page == SettingsPage.Models) {
        ModelsUi(vm, state) { page = SettingsPage.Home }
        return
    }
    Column(Modifier.fillMaxSize().backgroundSettings()) {
        PageHeader(page.title, back)
        when (page) {
            SettingsPage.Home -> SettingsHome(state) { page = it }
            SettingsPage.Account -> AccountUi(vm, state)
            SettingsPage.Data -> DataUi(vm, state)
            SettingsPage.Theme -> AppearanceUi(vm, state)
            SettingsPage.Font -> FontUi(vm, state)
            SettingsPage.Personalization -> PersonalizationUi(vm, state)
            SettingsPage.Help -> HelpUi(vm, state)
            SettingsPage.Privacy -> PrivacyUi()
            SettingsPage.Models -> Unit
        }
    }
}

@Composable
private fun SettingsHome(state: AppState, open: (SettingsPage) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)) {
        SectionCard("账户") {
            SettingsRow(Icons.Outlined.AccountCircle, "账号管理", state.account?.username ?: "访客 · 无需登录即可配置自己的模型") { open(SettingsPage.Account) }
            SettingsRow(Icons.Outlined.Bolt, "Token 额度", state.account?.let { tokenText(it.balance) } ?: "登录后查看") { open(SettingsPage.Account) }
            SettingsRow(Icons.Outlined.Storage, "数据管理", "本机导入、导出与清理") { open(SettingsPage.Data) }
        }
        SectionCard("AI 模型") {
            SettingsRow(Icons.Outlined.AddCircleOutline, "添加模型 / 服务商", state.selectedModel?.name ?: "尚未选择模型") { open(SettingsPage.Models) }
        }
        SectionCard("应用") {
            SettingsRow(Icons.Outlined.DarkMode, "外观", appearanceName(state.preferences.appearance)) { open(SettingsPage.Theme) }
            SettingsRow(Icons.Outlined.TextFields, "字体大小", "系统字号 × ${(state.preferences.fontScale * 100).toInt()}%") { open(SettingsPage.Font) }
            SettingsRow(Icons.Outlined.AutoAwesome, "个性化", "本机头像与思考折叠") { open(SettingsPage.Personalization) }
        }
        SectionCard("关于") {
            SettingsRow(Icons.Outlined.HelpOutline, "帮助与反馈", "服务端帮助与手动反馈") { open(SettingsPage.Help) }
            SettingsRow(Icons.Outlined.PrivacyTip, "隐私与服务说明") { open(SettingsPage.Privacy) }
            Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.Info, null, Modifier.size(22.dp))
                Text("AmoreChat Android", Modifier.weight(1f))
                Text(APP_VERSION, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        MutedNote("简体中文 · Android 8.0 及以上\n聊天保存在本机。Android 不保证后台持续生成；离开前可主动停止，进程终止后的未完成回复会标为中断。")
    }
}

private fun appearanceName(mode: String) = when (mode) { "light" -> "浅色"; "dark" -> "深色"; else -> "跟随系统" }

@Composable
private fun AppearanceUi(vm: AmoreViewModel, state: AppState) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard("主题") {
            listOf("system", "light", "dark").forEach { mode ->
                Row(Modifier.fillMaxWidth().clickable { vm.preferences { it.copy(appearance = mode) } }
                    .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(appearanceName(mode), Modifier.weight(1f))
                    RadioButton(selected = state.preferences.appearance == mode, onClick = null)
                }
            }
        }
        MutedNote("跟随系统时，外观随 Android 的深色模式设置变化。")
    }
}

@Composable
private fun FontUi(vm: AmoreViewModel, state: AppState) {
    var scale by remember(state.preferences.fontScale) { mutableFloatStateOf(state.preferences.fontScale.coerceIn(0.85f, 1.5f)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("应用字号 ${(scale * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
        Slider(value = scale, onValueChange = { scale = it }, valueRange = 0.85f..1.5f, steps = 12,
            onValueChangeFinished = { vm.preferences { it.copy(fontScale = scale) } }, modifier = Modifier.heightIn(min = 48.dp))
        MutedNote("在系统无障碍字号基础上缩放，不会覆盖系统的大字体偏好。滑动结束后应用。")
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("你好，有什么我能帮你的吗？", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("消息、设置与按钮会跟随字号缩放。长内容可以滚动阅读。", style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedButton(onClick = { scale = 1f; vm.preferences { it.copy(fontScale = 1f) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text("恢复系统大小") }
    }
}
