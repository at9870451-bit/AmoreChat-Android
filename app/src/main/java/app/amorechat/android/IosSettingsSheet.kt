package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Full-screen settings, matching the original DeepSeek layout: black canvas and a back arrow. */
@Composable
internal fun IosSettingsSheet(title: String = "设置", onClose: () -> Unit, onBack: (() -> Unit)? = null,
                              content: @Composable ColumnScope.() -> Unit) {
    val guardedBack = { if(ThemeExitBridge.handler?.invoke()!=true)(onBack ?: onClose)() }
    BackHandler(onBack = guardedBack)
    Dialog(onDismissRequest = guardedBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false,
            dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().height(58.dp).background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(36.dp)) {
                        Box(Modifier.clickable(onClick = guardedBack), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ArrowBack, tr("返回"), Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Text(tr(title), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(36.dp))
                }
                Column(Modifier.fillMaxWidth().weight(1f), content = content)
            }
        }
    }
}
