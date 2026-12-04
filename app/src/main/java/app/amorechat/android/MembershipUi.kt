package app.amorechat.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MembershipDialog(vm: AmoreViewModel, account: Account, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var plans by remember { mutableStateOf<List<MembershipPlan>>(emptyList()) }
    var providers by remember { mutableStateOf<List<MembershipProvider>>(emptyList()) }
    var selected by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var orderNo by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        runCatching {
            val p = vm.membershipPlans()
            val q = vm.membershipProviders().filter { it.enabled }
            plans = p; providers = q; selected = q.firstOrNull()?.code.orEmpty()
        }.onFailure { error = it.message ?: "会员信息加载失败。" }
        busy = false
    }
    LaunchedEffect(orderNo) {
        if (orderNo.isBlank()) return@LaunchedEffect
        repeat(60) {
            delay(3_000)
            val order = runCatching { vm.membershipOrder(orderNo) }.getOrNull() ?: return@repeat
            if (order.isPaid) {
                notice = if (order.mode == "TIME") "支付成功，会员已按北京时间延长。" else "支付成功，Token 已发放。"
                vm.refreshAccount()
                orderNo = ""
                return@LaunchedEffect
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp, max = 640.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("会员与充值"), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(tr("关闭")) }
                }
                Text("Token 余额 ${tokenText(account.balance)}", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                account.membershipPlan?.let { plan ->
                    Text(if (account.membershipExpiresAt.isNullOrBlank()) plan else "$plan · 到期 ${beijingTime(account.membershipExpiresAt)}（北京时间）",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                }
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (providers.size > 1) {
                    Text(tr("支付方式"), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        providers.forEach { p ->
                            FilterChip(selected = selected == p.code, onClick = { selected = p.code },
                                label = { Text(p.name) })
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (plans.isEmpty() && !busy) item { Text(tr("后台暂未配置可购买套餐。"), fontSize = 13.sp) }
                    items(plans, key = { it.id }) { plan ->
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (!busy && selected.isNotBlank()) {
                                    busy = true; error = ""; notice = ""
                                    scope.launch {
                                        val result = runCatching { vm.createMembershipOrder(plan.id, selected) }
                                        result.onSuccess { order ->
                                            val url = order.payUrl
                                            if (url.isNullOrBlank()) {
                                                error = "支付链接无效。"
                                            } else {
                                                val opened = runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                                }.isSuccess
                                                if (!opened) error = "无法打开支付页面。"
                                                else {
                                                    notice = "已打开支付页；完成后会自动刷新。"
                                                    orderNo = order.orderNo
                                                }
                                            }
                                        }.onFailure { error = it.message ?: "下单失败。" }
                                        busy = false
                                    }
                                }
                            }) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(plan.name, fontWeight = FontWeight.SemiBold)
                                    if (plan.description.isNotBlank()) Text(plan.description, fontSize = 12.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(if (plan.isTime) "按到期时间 · ${plan.durationDays} 天" else "按 Token 量 · ${plan.quotaTokens} Token",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("¥" + String.format(Locale.ROOT, "%.2f", plan.priceCents / 100.0),
                                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    item {
                        Text("支付成功后按北京时间计算到期；按量套餐直接发放 Token。客户端只轮询订单状态。",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

internal fun beijingTime(value: String?): String {
    if (value.isNullOrBlank()) return "—"
    return runCatching {
        Instant.parse(value).atZone(ZoneId.of("Asia/Shanghai"))
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrDefault(value.replace("T", " ").removeSuffix("Z").take(16))
}
