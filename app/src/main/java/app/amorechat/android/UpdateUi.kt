package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Only the Android repository's PUBLIC release API, never a user's GitHub credentials or an IPA. */
@Composable
internal fun UpdateUi() {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var status by remember { mutableStateOf("尚未检查") }
    var busy by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf("") }
    suspend fun check() {
        if(busy)return
        busy=true;status="正在连接 GitHub…"
        try {
            val result=withContext(Dispatchers.IO) {
                val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .callTimeout(15,TimeUnit.SECONDS).build()
                try { client.newCall(Request.Builder().url("https://api.github.com/repos/at9870451-bit/AmoreChat-Android/releases/latest")
                    .header("Accept","application/vnd.github+json").header("User-Agent","AmoreChat-Android").build()).execute().use { r ->
                    if(r.code==404)return@withContext "尚无公开正式发布版本。" to ""
                    if(r.code!=200)return@withContext "版本查询暂不可用，请稍后重试。" to ""
                    val raw=BackgroundRefresh.readBounded(requireNotNull(r.body).byteStream(),65536)
                    val json=JSONObject(raw.toString(Charsets.UTF_8));val tag=json.getString("tag_name");val url=json.getString("html_url")
                    require(url.startsWith("https://github.com/at9870451-bit/AmoreChat-Android/releases/") && tag.length<80)
                    val latest=tag.removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
                    val current=APP_VERSION.split('.').mapNotNull { it.toIntOrNull() }
                    val newer=(0 until maxOf(latest.size,current.size)).firstOrNull { latest.getOrElse(it){0}!=current.getOrElse(it){0} }?.let { latest.getOrElse(it){0}>current.getOrElse(it){0} } ?: false
                    (if(newer)"发现新版本 $tag" else "当前为最新公开发布版本（$tag）。") to url
                } }finally { client.dispatcher.executorService.shutdown();client.connectionPool.evictAll() }
            }
            status=result.first;release=result.second
        }catch(_:Exception){status="无法联网检查更新，请稍后重试。";release=""}finally{busy=false}
    }
    LaunchedEffect(Unit){check()}
    Column(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
        Text("AmoreChat Android",style=MaterialTheme.typography.headlineSmall)
        Text("${tr("Android 版本")} $APP_VERSION")
        MutedNote(tr(status))
        Button(onClick={scope.launch{check()}},enabled=!busy){Text(tr("重新检查"))}
        if(release.isNotBlank())OutlinedButton(onClick={openHttps(context,release)}){Text(tr("打开版本发布页"))}
        MutedNote(tr("只查询本项目公开 GitHub Release，不会自动下载或替换应用。"))
        MutedNote(tr("私有仓库未公开的版本不可匿名查询；不会读取你的 GitHub 登录或密钥。"))
    }
}
