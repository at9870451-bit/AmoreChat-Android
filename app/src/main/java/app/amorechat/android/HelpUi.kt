package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun HelpUi(vm: AmoreViewModel, state: AppState) {
    var feedback by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var cdnConsent by remember { mutableStateOf(false) }
    var verificationOrigin by remember { mutableStateOf<String?>(null) }
    var previewImage by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    // This page is reached by a user action; opening the chat does not fetch help.
    LaunchedEffect(Unit) { vm.loadHelp() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SectionCard(tr("服务端帮助")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.help.title.ifBlank { tr("帮助与反馈") }, style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(state.help.body.ifBlank { tr("帮助内容尚未加载，可点击下方重新获取。请求失败时会显示提示。") },
                        style = MaterialTheme.typography.bodyLarge)
                }
                OutlinedButton(onClick = vm::loadHelp, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Refresh, null); Spacer(Modifier.width(8.dp)); Text(tr("重新获取帮助"))
                }
                if (state.help.qqGroup.isNotBlank()) {
                    Text("交流群：${state.help.qqGroup}")
                    TextButton(onClick = { copyText(context, state.help.qqGroup, tr("交流群")) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("复制群号")) }
                }
                if (state.help.qqLink.isNotBlank()) TextButton(onClick = { openHttps(context, state.help.qqLink) },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("在浏览器打开帮助链接")) }
                state.help.images.forEachIndexed { index, url ->
                    TextButton(onClick = { previewImage = url }, modifier = Modifier.heightIn(min = 48.dp)) { Text("${tr("图片预览")} ${index + 1}") }
                }
                MutedNote(tr("帮助文字来自服务端。链接在点击后交给外部浏览器；图片只在点击预览后匿名获取，不发送账号、Cookie 或聊天，不跟随重定向。"))
            }
        }
        SectionCard(tr("手动反馈")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                MutedNote(tr("只提交你在下面填写的内容和联系方式。不自动附带聊天、附件、密码、API Key 或设备日志。请勿在反馈中粘贴敏感信息。"))
                OutlinedTextField(feedback, { feedback = it.take(4000) }, label = { Text(tr("问题或建议")) },
                    minLines = 4, maxLines = 10, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("${feedback.length}/4000") })
                OutlinedTextField(contact, { contact = it.take(160) }, label = { Text(tr("联系方式（选填）")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (state.account == null) MutedNote(tr("提交反馈需要先在账号管理中登录。填写的内容仅留在此页面，离开后不保留。"))
                Button(onClick = { confirm = true }, enabled = feedback.isNotBlank() && state.account != null && !state.accountBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("预览并提交反馈")) }
            }
        }
        SectionCard(tr("网络验证")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MutedNote(tr("仅在请求遇到 CDN 验证时使用。不会自动打开网页、自动过验证或重发原请求。"))
                OutlinedButton(onClick = { cdnConsent = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(tr("手动打开官方验证页面"))
                }
            }
        }
    }
    previewImage?.let { url -> PublicHelpImageDialog(url) { previewImage = null } }
    if (cdnConsent) AlertDialog(onDismissRequest = { cdnConsent = false }, title = { Text(tr("打开官方网络验证？")) },
        text = { Column {
            Text(tr("验证仅限所选 HTTPS 域名。请勿输入账号、密码或 API Key。"))
            DEFAULT_ENDPOINT_ORIGINS.forEach { origin ->
                TextButton(onClick = { cdnConsent = false; verificationOrigin = origin }) { Text(origin.removePrefix("https://")) }
            }
        } }, confirmButton = { TextButton(onClick = { cdnConsent = false }) { Text(tr("取消")) } })
    verificationOrigin?.let { CdnVerificationDialog(it) { verificationOrigin = null } }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(tr("确认发送反馈？")) }, text = {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("将通过当前账号向服务端发送以下内容，不包含聊天记录。"))
            Text(feedback.trim())
            Text("联系方式：${contact.trim().ifBlank { "未填写" }}")
        }
    }, confirmButton = {
        TextButton(onClick = { confirm = false; vm.submitFeedback(feedback.trim(), contact.trim()) },
            enabled = !state.accountBusy && state.account != null, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("确认发送")) }
    }, dismissButton = { TextButton(onClick = { confirm = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("返回修改")) } })
}

@Composable
internal fun PrivacyUi() {
    val sections = listOf(
        tr("聊天与本机数据") to tr("聊天正文、草稿、附件和本机头像保存在当前设备。登录不等于云备份，退出账号仍保留本机聊天；卸载或清除应用数据可能删除本机记录。请在数据管理中自行备份。"),
        tr("模型与数据发送") to tr("只有你点击发送、继续、重新生成、保存并重新生成或从用户消息重新执行时，才会请求所选模型。相关对话上下文、已选附件及思考或搜索选项会发给所选接口。服务端模型使用账号额度；自备 API 直连所配置的 HTTPS 服务商。服务商的数据处理和计费以其规则为准。"),
        tr("账号与凭据") to tr("注册、登录、账户刷新和手动反馈会连接账号服务。登录凭据及模型 API Key 由本机安全存储管理，不在模型编辑器回显。更换接口或模型必须重新输入密钥。不要向反馈或聊天粘贴密码和 API Key。"),
        tr("系统选择器与语音") to tr("附件与头像由系统选择器授权读取；拍照由你主动打开系统相机，只读取本次返回的照片。系统语音识别由已安装服务提供，可能按其设置联网；结果只追加草稿，绝不自动发送。PDF仅在本机提取文字，扫描件不假装OCR成功。"),
        tr("复制、分享与导出") to tr("文本选择由 Android 原生选择系统提供。只有你点击复制、分享或导出才将相应内容交给剪贴板、分享目标或所选文件位置。JSON 备份可能包含私人正文，不含账号登录凭据和 API Key；本机附件路径不能当作完整附件迁移。"),
        tr("帮助、链接与网络验证") to tr("帮助来自服务端；反馈只发送手动填写且经确认的内容和联系方式，不附聊天或日志。帮助链接仅在点击后由系统浏览器打开 HTTPS；图片仅在点击预览后匿名获取官方公开图片路径，不携带凭据、不跟随重定向。帮助页可经你确认打开受限 WebView，仅访问官方 HTTPS 健康检查及同源验证；禁止第三方请求、文件访问、原生桥接与 SSL 忽略，不提供自动验证码处理或 CDN 绕过。验证后需你点击保存，仅在当前进程内保留 guard / guarddata 和对应浏览器标识，不自动重试任何账号或聊天请求。"),
        tr("生成与后台限制") to tr("Android 不保证应用退到后台后持续生成。可随时点击停止；网络中断或进程终止后保留已存内容并标为中断。继续回复和重试均需你主动点击，可能重新计费。"),
        tr("文本显示与服务边界") to tr("消息支持原生选择、Markdown、代码高亮、表格和有限LaTeX；无法解析时保留原文。超长上下文会进行一次有界模型摘要，可能额外计费；摘要是有损、不可信背景，原文仍在本机。已撤下的本地Skills、外部生成媒体和上下文设置卡不会恢复。"),
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text("AmoreChat Android $APP_VERSION", style = MaterialTheme.typography.titleLarge)
        MutedNote(tr("默认可作为访客使用，没有强制登录页。"))
        sections.forEach { (title, body) ->
            SectionCard(title) { SelectionContainer { Text(body, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) } }
        }
    }
}

/** Exact same-origin public image paths only, never the authenticated API/CDN client. */
internal fun allowsPublicHelpImage(value: String): Boolean = runCatching {
    val u = java.net.URI(value)
    val origin = u.scheme + "://" + u.authority
    validEndpointOrigin(origin) != null && u.rawQuery == null && u.rawFragment == null &&
        u.rawPath.matches(Regex("/api/v1/public/(help-image|ad-image)/[0-9a-f-]{36}\\.(png|jpg)"))
}.getOrDefault(false)

@Composable
internal fun PublicHelpImageDialog(url: String, onClose: () -> Unit) {
    var image by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    DisposableEffect(url) { onDispose { image?.recycle(); image = null } }
    LaunchedEffect(url) {
        if (!allowsPublicHelpImage(url)) { failed = true; return@LaunchedEffect }
        val client = okhttp3.OkHttpClient.Builder().cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(18, java.util.concurrent.TimeUnit.SECONDS).build()
        val call = client.newCall(okhttp3.Request.Builder().url(url).get().header("Accept", "image/png,image/jpeg").header("Cache-Control", "no-store").build())
        try {
            image = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                call.execute().use { response ->
                    require(response.code == 200 && allowsPublicHelpImage(response.request.url.toString()))
                    require(response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase() in setOf("image/png", "image/jpeg"))
                    val body = requireNotNull(response.body); require(body.contentLength() <= 8 * 1024 * 1024)
                    val bytes = BackgroundRefresh.readBounded(body.byteStream(), 8 * 1024 * 1024)
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    require(bounds.outWidth in 1..12000 && bounds.outHeight in 1..12000 && bounds.outWidth.toLong() * bounds.outHeight <= 40_000_000)
                    val decode = android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = generateSequence(1) { it * 2 }.first { bounds.outWidth / it <= 2048 && bounds.outHeight / it <= 2048 }
                    }
                    requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decode))
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) { call.cancel(); throw error
        } catch (_: Exception) { failed = true
        } finally { call.cancel(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }
    AlertDialog(onDismissRequest = onClose, title = { T("图片预览") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MutedNote(tr("仅在点击后匿名获取官方公开图片，不发送账号或聊天，不跟随重定向。"))
            val bitmap = image
            when {
                bitmap != null -> androidx.compose.foundation.Image(bitmap = bitmap.asImageBitmap(), contentDescription = tr("图片预览"),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                failed -> T("图片获取失败，未重试。")
                else -> CircularProgressIndicator()
            }
        }
    }, confirmButton = { TextButton(onClick = onClose) { T("关闭") } })
}
