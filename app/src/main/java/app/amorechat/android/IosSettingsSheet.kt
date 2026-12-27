package app.amorechat.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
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
                if (pink && showPinkStickers) {
                    // 设置首页对照 iOS：标题居中 28 粗体、左右粉/蓝蝴蝶结、右上白色关闭圆，
                    // 不再左上角返回箭头 + 顶部大面积空白。
                    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(42.dp))
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center) {
                            AmoreSticker(R.drawable.amore_bow_pink, 54.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(tr(title), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                                color = AmorePink.text, textAlign = TextAlign.Center)
                            Spacer(Modifier.width(8.dp))
                            AmoreSticker(R.drawable.amore_bow_blue, 38.dp)
                        }
                        Surface(shape = androidx.compose.foundation.shape.CircleShape,
                            color = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(42.dp).amorePinkDashed(21.dp)) {
                            Box(Modifier.clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Close, tr("关闭"), Modifier.size(20.dp),
                                    tint = AmorePink.text)
                            }
                        }
                    }
                } else {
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
                }
                Column(Modifier.fillMaxWidth().weight(1f), content = content)
            }
            if (pink && showPinkStickers) {
                // 女孩小贴纸右上（对照 iOS header 右下小女孩），不再占一整行大图。
                AmoreSticker(R.drawable.amore_girl_settings, 76.dp,
                    Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 54.dp))
            }
          }
        }
    }
}
