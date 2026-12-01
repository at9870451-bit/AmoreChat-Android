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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun HelpUi(vm: AmoreViewModel, state: AppState) {
    var feedback by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var cdnConsent by remember { mutableStateOf(false) }
    var cdnOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // This page is reached by a user action; opening the chat does not fetch help.
    LaunchedEffect(Unit) { vm.loadHelp() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SectionCard("服务端帮助") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.help.title.ifBlank { "帮助与反馈" }, style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(state.help.body.ifBlank { "帮助内容尚未加载，可点击下方重新获取。请求失败时会显示提示。" },
                        style = MaterialTheme.typography.bodyLarge)
                }
                OutlinedButton(onClick = vm::loadHelp, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.Refresh, null); Spacer(Modifier.width(8.dp)); Text("重新获取帮助")
                }
                if (state.help.qqGroup.isNotBlank()) {
                    Text("交流群：${state.help.qqGroup}")
                    TextButton(onClick = { copyText(context, state.help.qqGroup, "交流群") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("复制群号") }
                }
                if (state.help.qqLink.isNotBlank()) TextButton(onClick = { openHttps(context, state.help.qqLink) },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("在浏览器打开帮助链接") }
                state.help.images.forEachIndexed { index, url ->
                    TextButton(onClick = { openHttps(context, url) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("在浏览器查看帮助图片 ${index + 1}") }
                }
                MutedNote("帮助文字来自服务端。链接与图片仅在你点击时交给外部浏览器，不自动加载网页或远程图片。")
            }
        }
        SectionCard("手动反馈") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                MutedNote("只提交你在下面填写的内容和联系方式。不自动附带聊天、附件、密码、API Key 或设备日志。请勿在反馈中粘贴敏感信息。")
                OutlinedTextField(feedback, { feedback = it.take(4000) }, label = { Text("问题或建议") },
                    minLines = 4, maxLines = 10, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("${feedback.length}/4000") })
                OutlinedTextField(contact, { contact = it.take(200) }, label = { Text("联系方式（选填）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (state.account == null) MutedNote("提交反馈需要先在账号管理中登录。填写的内容仅留在此页面，离开后不保留。")
                Button(onClick = { confirm = true }, enabled = feedback.isNotBlank() && state.account != null && !state.accountBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("预览并提交反馈") }
            }
        }
        SectionCard("网络验证") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MutedNote("仅在请求遇到 CDN 验证时使用。不会自动打开网页、自动过验证或重发原请求。")
                OutlinedButton(onClick = { cdnConsent = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("手动打开官方验证页面")
                }
            }
        }
    }
    if (cdnConsent) ConfirmAction("打开官方网络验证？", "将用受限 WebView 访问 https://www.daykai.asia/api/v1/public/health。只允许同一 HTTPS 源，不携带登录凭据或 API Key，不开放文件、第三方 Cookie 或原生桥接。验证需你亲自完成；完成后只保存本次 guard / guarddata 与验证浏览器标识到内存，关闭应用后失效。", "打开",
        onDismiss = { cdnConsent = false }) { cdnConsent = false; cdnOpen = true }
    if (cdnOpen) CdnVerificationDialog { cdnOpen = false }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("确认发送反馈？") }, text = {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("将通过当前账号向服务端发送以下内容，不包含聊天记录。")
            Text(feedback.trim())
            Text("联系方式：${contact.trim().ifBlank { "未填写" }}")
        }
    }, confirmButton = {
        TextButton(onClick = { confirm = false; vm.submitFeedback(feedback.trim(), contact.trim()) },
            enabled = !state.accountBusy && state.account != null, modifier = Modifier.heightIn(min = 48.dp)) { Text("确认发送") }
    }, dismissButton = { TextButton(onClick = { confirm = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("返回修改") } })
}

@Composable
internal fun PrivacyUi() {
    val sections = listOf(
        "聊天与本机数据" to "聊天正文、草稿、附件和本机头像保存在当前设备。登录不等于云备份，退出账号仍保留本机聊天；卸载或清除应用数据可能删除本机记录。请在数据管理中自行备份。",
        "模型与数据发送" to "只有你点击发送、继续、重新生成或从用户消息重新执行时，才会请求所选模型。相关对话上下文、已选附件及思考或搜索选项会发给所选接口。服务端模型使用账号额度；自备 API 直连所配置的 HTTPS 服务商。服务商的数据处理和计费以其规则为准。",
        "账号与凭据" to "注册、登录、账户刷新和手动反馈会连接账号服务。登录凭据及模型 API Key 由本机安全存储管理，不在模型编辑器回显。更换接口或模型必须重新输入密钥。不要向反馈或聊天粘贴密码和 API Key。",
        "系统选择器与语音" to "附件与头像由 Android 文件选择器或照片选择器授权读取，不请求整个媒体库。系统语音识别由设备所安装的识别服务提供，可能按其设置联网；识别结果仅追加到草稿，绝不自动发送。此版未提供相机拍摄或独立录音。",
        "复制、分享与导出" to "文本选择由 Android 原生选择系统提供。只有你点击复制、分享或导出才将相应内容交给剪贴板、分享目标或所选文件位置。JSON 备份可能包含私人正文，不含账号登录凭据和 API Key；本机附件路径不能当作完整附件迁移。",
        "帮助、链接与网络验证" to "帮助来自服务端；反馈只发送手动填写且经确认的内容和联系方式，不附聊天或日志。远程帮助图片和链接仅在点击后由系统浏览器打开 HTTPS 链接。帮助页可经你确认打开受限 WebView，仅访问官方 HTTPS 健康检查及同源验证；禁止第三方请求、文件访问、原生桥接与 SSL 忽略，不提供自动验证码处理或 CDN 绕过。验证后需你点击保存，仅在当前进程内保留 guard / guarddata 和对应浏览器标识，不自动重试任何账号或聊天请求。",
        "生成与后台限制" to "Android 不保证应用退到后台后持续生成。可随时点击停止；网络中断或进程终止后保留已存内容并标为中断。继续回复和重试均需你主动点击，可能重新计费。",
        "文本显示与服务边界" to "0.1.0 使用原生可选择文本及基础围栏代码块展示，不宣称完整 Markdown、公式或 LaTeX 支持。AI 输出由真实接口提供，可能有误；请核实重要信息。本版不包含 Skills、外部媒体管理或上下文设置面板。",
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text("AmoreChat Android $APP_VERSION", style = MaterialTheme.typography.titleLarge)
        MutedNote("默认可作为访客使用，没有强制登录页。")
        sections.forEach { (title, body) ->
            SectionCard(title) { SelectionContainer { Text(body, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) } }
        }
    }
}
