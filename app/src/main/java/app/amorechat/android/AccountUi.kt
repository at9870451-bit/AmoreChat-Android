package app.amorechat.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun AccountUi(vm: AmoreViewModel, state: AppState) {
    var register by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var logout by remember { mutableStateOf(false) }
    var membership by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(state.account?.id) { password = ""; invite = "" }
    val account = state.account
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item(key = "status") {
            MutedNote(state.accountStatus)
            if (state.accountBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
        }
        if (account == null) {
            item(key = "mode") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !register, onClick = { register = false; password = "" }, enabled = !state.accountBusy,
                        label = { Text(tr("登录")) }, modifier = Modifier.heightIn(min = 48.dp))
                    FilterChip(selected = register, onClick = { register = true; password = "" }, enabled = !state.accountBusy,
                        label = { Text(tr("注册")) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            item(key = "credentials") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(username, { username = it }, label = { Text(tr("用户名")) }, singleLine = true,
                        enabled = !state.accountBusy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text(tr("密码")) }, singleLine = true,
                        enabled = !state.accountBusy, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = { ActionIcon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            if (visible) tr("隐藏密码") else tr("显示密码")) { visible = !visible } })
                    if (register) {
                        OutlinedTextField(invite, { invite = it }, label = { Text(tr("邀请码（选填）")) }, singleLine = true,
                            enabled = !state.accountBusy, modifier = Modifier.fillMaxWidth())
                        if (state.config.signupBonus > 0 || state.config.inviteBonus > 0) MutedNote(
                            "注册奖励 ${tokenText(state.config.signupBonus)} Token · 邀请奖励 ${tokenText(state.config.inviteBonus)} Token，以服务端结算为准。")
                    }
                    Button(onClick = {
                        vm.login(username.trim(), password, if (register) invite.trim() else "", register)
                        password = ""; visible = false
                    }, enabled = !state.accountBusy && username.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (register) tr("注册并登录") else tr("登录")) }
                    MutedNote(tr("账号用于服务端模型和 Token 额度。无需账号也可配置自己的模型。登录或退出不会移除本机聊天。密码不保存在界面状态中，也不随聊天导出。"))
                }
            }
        } else {
            item(key = "account") {
                SectionCard(tr("当前账号")) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LocalAvatar(state.preferences.avatarPath, 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(account.username, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            MutedNote("账户 ID ${account.id}" + if (!account.enabled) tr(" · 已停用") else "")
                        }
                    }
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MutedNote(tr("会员"))
                        Text(account.membershipPlan?.takeIf { it.isNotBlank() } ?: tr("未开通按时间会员"),
                            style = MaterialTheme.typography.titleMedium)
                        if (!account.membershipExpiresAt.isNullOrBlank()) MutedNote("到期：" + account.membershipExpiresAt.replace("T", " ").take(16) + "（北京时间）")
                        OutlinedButton(onClick = { membership = true }, enabled = !state.accountBusy,
                            modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Outlined.Star, null); Spacer(Modifier.width(6.dp)); Text(tr("会员与充值")) }
                        MutedNote(tr("Token 余额"))
                        Text(tokenText(account.balance), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                        MutedNote(tr("此处为服务端 Token 额度，本机 API 消耗由对应服务商计费。"))
                        OutlinedButton(onClick = vm::refreshAccount, enabled = !state.accountBusy,
                            modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Outlined.Refresh, null); Spacer(Modifier.width(6.dp)); Text(tr("刷新余额与流水")) }
                    }
                }
            }
            item(key = "invitation") {
                SectionCard(tr("邀请好友")) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("邀请码：${account.inviteCode.ifBlank { "暂无" }}")
                        MutedNote("已邀请 ${account.inviteCount} 人")
                        TextButton(onClick = { copyText(context, account.inviteCode, tr("邀请码")) }, enabled = account.inviteCode.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Outlined.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text(tr("复制邀请码")) }
                    }
                }
            }
            item(key = "ledger-title") { Text(tr("额度流水"), style = MaterialTheme.typography.titleMedium) }
            if (state.ledger.isEmpty()) item(key = "ledger-empty") { MutedNote(tr("暂无流水。可点击“刷新余额与流水”获取最新记录。")) }
            items(state.ledger, key = { "ledger-${it.id}" }) { entry ->
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) { Text(entry.reason.ifBlank { tr("额度变动") }); MutedNote(entry.createdAt) }
                        Column(horizontalAlignment = Alignment.End) {
                            Text((if (entry.delta > 0) "+" else "") + tokenText(entry.delta), color = MaterialTheme.colorScheme.primary)
                            MutedNote("余额 ${tokenText(entry.balanceAfter)}")
                        }
                    }
                }
            }
            item(key = "logout") {
                OutlinedButton(onClick = { logout = true }, enabled = !state.accountBusy && !state.generating,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(tr("退出登录"), color = MaterialTheme.colorScheme.error) }
                if (state.generating) MutedNote(tr("请先停止当前回复再退出账号。"))
            }
        }
    }
    if (membership && account != null) MembershipDialog(vm, account) { membership = false }
    if (logout) ConfirmAction(tr("退出登录？"), tr("本机会清除账号登录凭据；本机聊天、附件和自备 API 配置保留。"), tr("退出登录"),
        onDismiss = { logout = false }, destructive = true) { vm.logout(); logout = false }
}
