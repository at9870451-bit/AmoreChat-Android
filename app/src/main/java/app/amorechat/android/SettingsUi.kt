package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.NumberFormat

internal enum class SettingsPage(val title: String) {
    Home("设置"), Account("账号与 Token"), Data("数据管理"), Models("模型与服务商"),
    Theme("外观"), Font("字体大小"), Personalization("个性化"), Help("帮助与反馈"), Privacy("隐私与服务说明"),
    Language("语言"), Voice("系统语音"), Background("后台刷新"), Update("检查更新"), Summary("会话压缩"),
}

internal fun tokenText(value: Long): String = NumberFormat.getIntegerInstance().format(value)

@Composable
fun SettingsUi(vm: AmoreViewModel, state: AppState, onClose: () -> Unit) {
    LocalConfiguration.current
    Localization.applyLanguage(state.preferences.language)
    val context = LocalContext.current
    LaunchedEffect(state.preferences.backgroundRefresh) {
        runCatching { BackgroundRefresh.configure(context, state.preferences.backgroundRefresh) }
    }
    var page by rememberSaveable { mutableStateOf(SettingsPage.Home) }
    val back = { if (page == SettingsPage.Home) onClose() else page = SettingsPage.Home }
    BackHandler(onBack = back)
    if (page == SettingsPage.Models) {
        ModelsUi(vm, state) { page = SettingsPage.Home }
        return
    }
    IosSettingsSheet(title=tr(page.title),onClose=onClose,onBack=if(page==SettingsPage.Home)null else back,
        showPinkStickers = page == SettingsPage.Home, embedded = true) {
        when (page) {
            SettingsPage.Home -> SettingsHome(vm, state) { page = it }
            SettingsPage.Account -> AccountUi(vm, state)
            SettingsPage.Data -> DataUi(vm, state)
            SettingsPage.Theme -> AppearanceUi(vm, state)
            SettingsPage.Font -> FontUi(vm, state)
            SettingsPage.Personalization -> PersonalizationUi(vm, state)
            SettingsPage.Help -> HelpUi(vm, state)
            SettingsPage.Privacy -> PrivacyUi()
            SettingsPage.Language -> LanguageUi(vm, state)
            SettingsPage.Voice -> VoiceSettingsUi(vm, state)
            SettingsPage.Background -> BackgroundRefreshUi(vm, state)
            SettingsPage.Update -> UpdateUi()
            SettingsPage.Summary -> OperitSummarySettingsUi(vm, state)
            SettingsPage.Models -> Unit
        }
    }
}

@Composable
internal fun SettingsHome(vm: AmoreViewModel, state: AppState, open: (SettingsPage) -> Unit) {
    // 图标圆颜色顺序与 iOS SettingsView.iconIndex 对齐（粉0/紫1/蓝2）：
    // 账号粉 Token紫 数据蓝 / 添加粉 压缩紫 / 语言蓝 外观紫 字体粉 个性化蓝 / 朗读粉 / 更新蓝 协议紫 / 帮助粉。
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        IosSettingsGroup("账户") {
            IosSettingsRow(Icons.Outlined.Person, "账号管理", state.account?.username ?: tr("访客"),
                index = 0, onClick = { open(SettingsPage.Account) })
            IosSettingsRow(Icons.Outlined.Bolt, "Token 额度",
                state.account?.let { tokenText(it.balance) } ?: "—",
                index = 1, onClick = { open(SettingsPage.Account) })
            IosSettingsRow(Icons.Outlined.Storage, "数据管理", last = true, index = 2, onClick = { open(SettingsPage.Data) })
        }
        IosSettingsGroup("AI 模型") {
            IosSettingsRow(Icons.Outlined.AddCircleOutline, "添加模型 / 服务商",
                state.selectedModel?.name ?: "", index = 0, onClick = { open(SettingsPage.Models) })
            IosSettingsRow(Icons.Outlined.Summarize, "会话压缩 / 摘要", last = true,
                index = 1, onClick = { open(SettingsPage.Summary) })
        }
        IosSettingsGroup("应用") {
            IosSettingsRow(Icons.Outlined.Language, "语言", languageName(state.preferences.language), index = 2, onClick = { open(SettingsPage.Language) })
            IosSettingsRow(Icons.Outlined.DarkMode, "外观", tr(appearanceName(ThemeManager.config.appearanceMode(state.preferences.appearance))), index = 1, onClick = { open(SettingsPage.Theme) })
            IosSettingsRow(Icons.Outlined.TextFields, "字体大小", disclosure = "›", index = 0,
                pinkLabel = "格式", onClick = { open(SettingsPage.Font) })
            IosSettingsRow(Icons.Outlined.AutoAwesome, "个性化", last = true, index = 2, onClick = { open(SettingsPage.Personalization) })
        }
        IosSettingsGroup("语音") {
            IosSettingsRow(Icons.Outlined.VolumeUp, "朗读音色", last = true, index = 0, onClick = { open(SettingsPage.Voice) })
        }
        IosSettingsGroup("关于") {
            IosSettingsRow(Icons.Outlined.Info, "检查更新", APP_VERSION, index = 2, onClick = { open(SettingsPage.Update) })
            IosSettingsRow(Icons.Outlined.Description, "服务协议", last = true, index = 1, onClick = { open(SettingsPage.Privacy) })
        }
        IosSettingsGroup {
            IosSettingsRow(Icons.Outlined.HelpOutline, "帮助与反馈", last = true, index = 0, onClick = { open(SettingsPage.Help) })
        }
        Spacer(Modifier.height(20.dp))
        IosSettingsGroup {
            IosSettingsRow(Icons.Outlined.Logout, "退出登录", last = true, disclosure = "",
                index = 0, onClick = { vm.logout() })
        }
    }
    if (amorePinkActive()) {
        // 小猫左侧小贴纸（对照 iOS cat_left 52pt 在 AI 模型组左侧），随内容区定位不占行高。
        AmoreSticker(R.drawable.amore_cat_left, 52.dp,
            Modifier.align(Alignment.TopStart).offset(x = (-14).dp, y = 318.dp))
    }
    if (amoreYujieActive()) {
        // 御姐黑猫左侧小贴纸，同位置不占行高。
        AmoreSticker(R.drawable.yujie_cat, 40.dp,
            Modifier.align(Alignment.TopStart).offset(x = (-10).dp, y = 318.dp))
    }
    }
}

private fun appearanceName(mode: String) = when (mode) { "light" -> "浅色"; "dark" -> "深色"; else -> "系统" }

@Composable
private fun AppearanceUi(vm: AmoreViewModel, state: AppState) {
    var studio by remember { mutableStateOf(false) }
    if (studio) {
        // Do not open a second Dialog inside the full-screen settings sheet: nested
        // windows lose the available height and intercept horizontal gestures.
        ThemeStudioSheet(vm) { studio = false }
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard(tr("主题")) {
            listOf("system", "light", "dark").forEach { mode ->
                Row(Modifier.fillMaxWidth().clickable { vm.selectAppearance(mode) }
                    .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(appearanceName(mode)), Modifier.weight(1f))
                    RadioButton(selected = ThemeManager.config.appearanceMode(state.preferences.appearance) == mode, onClick = null)
                }
            }
        }
        MutedNote(tr("跟随系统时，外观随 Android 的深色模式设置变化。"))
        SectionCard(tr("在线主题")) {
            Row(Modifier.fillMaxWidth().clickable { studio = true }
                .heightIn(min = 58.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("主题中心"), Modifier.weight(1f))
                ThemeManager.config.themeName?.let {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                }
                Text(tr("›"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
        MutedNote(tr("在系统无障碍字号基础上缩放，不会覆盖系统的大字体偏好。滑动结束后应用。"))
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("你好，有什么我能帮你的吗？"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(tr("消息、设置与按钮会跟随字号缩放。长内容可以滚动阅读。"), style = MaterialTheme.typography.bodyLarge)
            }
        }
        OutlinedButton(onClick = { scale = 1f; vm.preferences { it.copy(fontScale = 1f) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("恢复系统大小")) }
    }
}

private fun languageName(value: String): String = when (value) {
    "zh-Hans" -> "中文 (简体中文)"; "zh-Hant" -> "中文 (繁體中文)"; "en" -> "English"; else -> tr("跟随系统")
}

@Composable
private fun LanguageUi(vm: AmoreViewModel, state: AppState) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard(tr("语言")) {
            listOf("system", "zh-Hans", "zh-Hant", "en").forEach { language ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable {
                    Localization.applyLanguage(language)
                    vm.preferences { it.copy(language = language) }
                }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(languageName(language), Modifier.weight(1f))
                    RadioButton(state.preferences.language == language, onClick = null)
                }
            }
        }
        MutedNote(tr("语言切换立即应用于已接入的页面；部分页面与服务端内容尚未翻译。"))
    }
}

@Composable
private fun BackgroundRefreshUi(vm: AmoreViewModel, state: AppState) {
    val context = LocalContext.current
    var error by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionCard(tr("后台刷新")) {
            CapabilitySwitch(tr("允许匿名后台刷新"), tr("仅刷新公开配置；不读取账号、凭据、Cookie、聊天，不生成回复或产生模型费用。"), state.preferences.backgroundRefresh) { enabled ->
                runCatching { BackgroundRefresh.configure(context, enabled) }.onSuccess {
                    error = false; vm.preferences { it.copy(backgroundRefresh = enabled) }
                }.onFailure { error = true }
            }
        }
        MutedNote(tr("由 Android 尽力安排，最短间隔 15 分钟，单次最多 20 秒；不是后台聊天保活。关闭会取消任务。"))
        MutedNote(tr("公开缓存最多保留 7 天，只有回到前台后才可能采用。"))
        if (error) Text(tr("当前设备无法安排后台刷新，未启用。"), color = MaterialTheme.colorScheme.error)
    }
}
