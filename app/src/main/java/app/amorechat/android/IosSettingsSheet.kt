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
                              embedded: Boolean = false,
                              content: @Composable ColumnScope.() -> Unit) {
    val guardedBack = { if(ThemeExitBridge.handler?.invoke()!=true)(onBack ?: onClose)() }
    BackHandler(onBack = guardedBack)
    // embedded：作为底部「设置」tab 的覆盖页内嵌渲染，不开 Dialog，
    // 否则全屏窗口会盖住底部 tab 栏；safeDrawing 由外层统一处理。
    if (embedded) {
        IosSettingsSheetBody(title, onClose, guardedBack, showPinkStickers, embedded, content)
        return
    }
    Dialog(onDismissRequest = guardedBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false,
            dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        IosSettingsSheetBody(title, onClose, guardedBack, showPinkStickers, embedded, content)
    }
}

@Composable
private fun IosSettingsSheetBody(title: String, onClose: () -> Unit, guardedBack: () -> Unit,
                                 showPinkStickers: Boolean, embedded: Boolean,
                                 content: @Composable ColumnScope.() -> Unit) {
        val pink = amorePinkActive()
        val yujie = amoreYujieActive()
        val themed = pink || yujie
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Box(Modifier.fillMaxSize()) {
            // 二级页主题底：蜜桃粉渐变+波点 / 御姐酒红墨紫渐变+金闪，其余保持原背景。
            if (pink) AmorePinkBackground(Modifier.matchParentSize())
            if (yujie) AmoreYujieBackground(Modifier.matchParentSize())
            Column(Modifier.fillMaxSize().then(if (embedded) Modifier else Modifier.safeDrawingPadding())) {
                if (themed && showPinkStickers) {
                    // 设置首页对照 iOS：标题居中 28 粗体、左右粉/蓝蝴蝶结、右上白色关闭圆，
                    // 不再左上角返回箭头 + 顶部大面积空白。
                    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(42.dp))
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center) {
                            if (yujie) AmoreSticker(R.drawable.yujie_rose, 36.dp)
                            else AmoreSticker(R.drawable.amore_bow_pink, 54.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(tr(title), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                                color = if (yujie) AmoreYujie.text else AmorePink.text,
                                textAlign = TextAlign.Center)
                            Spacer(Modifier.width(8.dp))
                            if (yujie) AmoreSticker(R.drawable.yujie_crown, 44.dp)
                            else AmoreSticker(R.drawable.amore_bow_blue, 38.dp)
                        }
                        Surface(shape = androidx.compose.foundation.shape.CircleShape,
                            color = if (yujie) AmoreYujie.card else androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(42.dp)
                                .then(if (yujie) Modifier.amoreYujieDashed(21.dp) else Modifier.amorePinkDashed(21.dp))) {
                            Box(Modifier.clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Close, tr("关闭"), Modifier.size(20.dp),
                                    tint = if (yujie) AmoreYujie.text else AmorePink.text)
                            }
                        }
                    }
                } else {
                Row(Modifier.fillMaxWidth().height(58.dp)
                    .then(if (themed) Modifier else Modifier.background(MaterialTheme.colorScheme.background))
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = androidx.compose.foundation.shape.CircleShape,
                        color = when {
                            yujie -> AmoreYujie.card
                            pink -> androidx.compose.ui.graphics.Color.White
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier.size(if (themed) 42.dp else 36.dp)
                            .then(when {
                                yujie -> Modifier.amoreYujieDashed(21.dp)
                                pink -> Modifier.amorePinkDashed(21.dp)
                                else -> Modifier
                            })) {
                        Box(Modifier.clickable(onClick = guardedBack), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ArrowBack, tr("返回"), Modifier.size(20.dp),
                                tint = when {
                                    yujie -> AmoreYujie.text
                                    pink -> AmorePink.text
                                    else -> MaterialTheme.colorScheme.onSurface
                                })
                        }
                    }
                    Text(tr(title), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(if (themed) 42.dp else 36.dp))
                }
                }
                Column(Modifier.fillMaxWidth().weight(1f), content = content)
            }
            if (themed && showPinkStickers) {
                // 设置横幅图右上：蜜桃女孩 / 御姐主图，不占一整行大图。
                if (yujie) AmoreSticker(R.drawable.yujie_woman, 72.dp,
                    Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 54.dp))
                else AmoreSticker(R.drawable.amore_girl_settings, 76.dp,
                    Modifier.align(Alignment.TopEnd).offset(x = (-4).dp, y = 54.dp))
            }
          }
        }
}
