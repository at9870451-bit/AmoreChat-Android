package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Theme centre for Android: applies the same protocol v1 documents the iOS
 * client uses. No Compose theme object is replaced — ThemeManager's snapshot
 * state feeds `AmoreTheme`, so switching is instant and keeps the session.
 */
@Composable
fun ThemeStudioSheet(vm: AmoreViewModel, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val gallery = ThemeManager.gallery
    val busy = ThemeManager.busy
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.refreshThemes() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("主题中心"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshThemes() }) { Text(tr("刷新")) }
                TextButton(onClick = onClose) { Text(tr("关闭")) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            notice?.let {
                Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    SectionCard(tr("当前主题")) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(ThemeManager.appliedName ?: tr("默认主题"), Modifier.weight(1f))
                            TextButton(onClick = {
                                vm.resetTheme(); notice = tr("已恢复默认主题")
                            }) { Text(tr("恢复默认")) }
                        }
                    }
                }
                if (gallery.isEmpty()) {
                    item { MutedNote(tr("暂无在线主题；可在后台主题中心新建并发布。")) }
                }
                items(gallery) { theme ->
                    val applied = ThemeManager.appliedName == theme.name
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                            .clickable {
                                vm.applyTheme(theme.id, theme.name)
                                notice = tr("已应用：") + theme.name
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(theme.name, fontWeight = FontWeight.SemiBold)
                            Text("v${theme.version} · ${categoryLabel(theme.category)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (applied) {
                            Text(tr("使用中"), color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium)
                        } else {
                            TextButton(onClick = { vm.applyTheme(theme.id, theme.name) }) { Text(tr("使用")) }
                        }
                    }
                }
            }
        }
    }
}

private fun categoryLabel(code: String) = when (code) {
    "official" -> tr("官方")
    "christmas" -> tr("圣诞节")
    "spring" -> tr("春节")
    "valentine" -> tr("情人节")
    "summer" -> tr("夏日")
    "festival" -> tr("节日限定")
    "diy" -> tr("用户 DIY")
    else -> code
}