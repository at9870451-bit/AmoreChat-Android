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
        val style = amoreStyle()
        val themed = style != null
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Box(Modifier.fillMaxSize()) {
            // 二级页主题底：角色主题渐变+点缀，其余保持原背景。
            if (style != null) AmoreThemedBackground(style, Modifier.matchParentSize())
            Column(Modifier.fillMaxSize().then(if (embedded) Modifier else Modifier.safeDrawingPadding())) {
                if (style != null && showPinkStickers) {
                    // 设置首页对照 iOS：标题居中 28 粗体；标题两侧不再贴主图
                    // 贴纸，横幅图在列表首行独占一行（见 SettingsHome），
                    // 不挡账号行。embedded（底部 tab）隐藏关闭圆，与 iOS 一致。
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(42.dp))
                        // 与 iOS 一致：标题两侧各一个小贴纸。
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            if (style.category == AmorePink.CATEGORY) AmoreSticker(R.drawable.amore_bow_pink, 36.dp)
                            else if (style.category == "amore-yujie") AmoreSticker(R.drawable.yujie_crown, 34.dp)
                            Text(tr(title), Modifier.padding(horizontal = 6.dp), fontSize = 28.sp,
                                fontWeight = FontWeight.Bold, color = style.text)
                            if (style.category == AmorePink.CATEGORY) AmoreSticker(R.drawable.amore_bow_blue, 28.dp)
                            else if (style.category == "amore-yujie") AmoreSticker(R.drawable.yujie_rose, 26.dp)
                        }
                        if (embedded) Spacer(Modifier.width(42.dp))
                        else Surface(shape = androidx.compose.foundation.shape.CircleShape,
                            color = if (style.dark) style.card else androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(42.dp)
                                .then(Modifier.amoreThemedDashed(style, 21.dp))) {
                            Box(Modifier.clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Close, tr("关闭"), Modifier.size(20.dp),
                                    tint = style.text)
                            }
                        }
                    }
                } else {
                Row(Modifier.fillMaxWidth().height(52.dp)
                    .then(if (themed) Modifier else Modifier.background(MaterialTheme.colorScheme.background))
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = androidx.compose.foundation.shape.CircleShape,
                        color = when {
                            style == null -> MaterialTheme.colorScheme.surfaceVariant
                            style.dark -> style.card
                            else -> androidx.compose.ui.graphics.Color.White
                        },
                        modifier = Modifier.size(if (themed) 42.dp else 36.dp)
                            .then(style?.let { Modifier.amoreThemedDashed(it, 21.dp) } ?: Modifier)) {
                        Box(Modifier.clickable(onClick = guardedBack), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.ArrowBack, tr("返回"), Modifier.size(20.dp),
                                tint = style?.text ?: MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    Text(tr(title), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(if (themed) 42.dp else 36.dp))
                }
                }
                Column(Modifier.fillMaxWidth().weight(1f), content = content)
            }
          }
        }
}
