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
                              showPinkStickers: Boolean = false,
                              content: @Composable ColumnScope.() -> Unit) {
    val guardedBack = { if(ThemeExitBridge.handler?.invoke()!=true)(onBack ?: onClose)() }
    BackHandler(onBack = guardedBack)
    Dialog(onDismissRequest = guardedBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false,
            dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        val pink = amorePinkActive()
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Box(Modifier.fillMaxSize()) {
            // 二级页粉底：粉主题时整页渐变+波点，其余主题保持原背景。
            if (pink) AmorePinkBackground(Modifier.matchParentSize())
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().height(58.dp)
                    .then(if (pink) Modifier else Modifier.background(MaterialTheme.colorScheme.background))
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (pink) androidx.compose.ui.graphics.Color.White else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(if (pink) 42.dp else 36.dp)
                            .then(if (pink) Modifier.amorePinkDashed(21.dp) else Modifier)) {
                        Box(Modifier.clickable(onClick = guardedBack), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ArrowBack, tr("返回"), Modifier.size(20.dp),
                                tint = if (pink) AmorePink.text else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Text(tr(title), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(if (pink) 42.dp else 36.dp))
                }
                Column(Modifier.fillMaxWidth().weight(1f), content = content)
            }
            if (pink && showPinkStickers) {
                AmoreSticker(R.drawable.amore_bow_pink, 54.dp,
                    Modifier.align(Alignment.TopCenter).offset(x = (-64).dp, y = 30.dp))
                AmoreSticker(R.drawable.amore_bow_blue, 38.dp,
                    Modifier.align(Alignment.TopCenter).offset(x = 58.dp, y = 36.dp))
            }
          }
        }
    }
}
