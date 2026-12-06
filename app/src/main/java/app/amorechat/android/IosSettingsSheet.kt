package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Full-height rounded settings sheet like iOS: dimmed backdrop, 32dp top corners, centered title. */
@Composable
internal fun IosSettingsSheet(title: String = "设置", onClose: () -> Unit, onBack: (() -> Unit)? = null,
                              content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack ?: onClose)
    var shown by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(160), label = "settingsFade")
    LaunchedEffect(Unit) { shown = true }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(Color(0x66000000))) {
            val config = ThemeManager.config
            val nav = config.navigation
            Box(Modifier.fillMaxSize().padding(top = 38.dp).graphicsLayer { this.alpha = alpha }
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))) {
            ThemeBackground(config.page("settings"), Modifier.matchParentSize(), MaterialTheme.colorScheme.surfaceContainerLow)
            Column(Modifier.fillMaxSize()) {
                val fg = nav.color("fg", MaterialTheme.colorScheme.onSurface)
                Row(Modifier.fillMaxWidth().height(56.dp).background(nav.color("bg", Color.Transparent)).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                            Icon(Icons.Outlined.ArrowBack, tr("返回"))
                        }
                    } else Spacer(Modifier.width(46.dp))
                    Text(tr(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        color = fg, textAlign = TextAlign.Center)
                    Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
                        .clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Close, tr("关闭设置"), Modifier.size(23.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Column(Modifier.fillMaxWidth().weight(1f), content=content)
            }
            }
        }
    }
}
