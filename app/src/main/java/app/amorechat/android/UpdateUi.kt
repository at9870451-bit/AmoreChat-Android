package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** The iOS release catalogue is intentionally not queried as an Android update feed. */
@Composable
internal fun UpdateUi() {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("AmoreChat Android", style = MaterialTheme.typography.headlineSmall)
        Text("${tr("Android 版本")} $APP_VERSION")
        MutedNote(tr("当前公开版本目录是 iOS 发布包，不能作为 Android 更新，也不会下载或安装 IPA。Android 新版本请以官网单独公布的 APK 为准。"))
        OutlinedButton(onClick = { openHttps(context, BACKEND_ORIGIN) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { T("打开官方网站") }
    }
}
