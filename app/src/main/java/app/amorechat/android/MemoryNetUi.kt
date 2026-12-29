package app.amorechat.android

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 记忆网图卡片（聊天里 AI 发 [[记忆网]] 标记时出现，点开看 HTML 网图）。 */
@Composable
internal fun MemoryNetCard(sessions: List<ChatSession>, personaName: String?, personaId: String? = null,
                           modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true },
        modifier = modifier.heightIn(min = 48.dp)) {
        Text("记忆网图")
    }
    if (open) MemoryNetDialog(sessions, personaName, personaId) { open = false }
}

/** 全屏 HTML 记忆网图：本机生成、无外链、禁文件访问。 */
@Composable
internal fun MemoryNetDialog(sessions: List<ChatSession>, personaName: String?, personaId: String? = null,
                             onClose: () -> Unit) {
    val html by produceState<String?>(null, sessions, personaName, personaId) {
        value = withContext(Dispatchers.Default) {
            MemoryNet.html(sessions, personaName.orEmpty(), personaId = personaId)
        }
    }
    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF232B36), contentColor = Color.White) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("记忆网", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(12.dp))
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                        Text("关闭")
                    }
                }
                val page = html
                if (page == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView, url: String) = true
                            }
                            loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
                        }
                    })
                }
            }
        }
    }
}
