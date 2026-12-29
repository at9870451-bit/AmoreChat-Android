package app.amorechat.android

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private val CheckRed = Color(0xFFF0565B)

/** 查小手机动画（照视频）：请求卡→拿走手机全屏→顶部操作横幅+触摸圈。 */
@Composable
fun PhoneCheckOverlay(state: AppState, vm: AmoreViewModel) {
    if (state.phoneCheckPersonaId.isBlank() || state.phoneCheckStage == 0) return
    val name = state.phoneCheckPersonaName.ifBlank { "TA" }
    when (state.phoneCheckStage) {
        1 -> PhoneCheckRequest(name, onGive = { vm.resolvePhoneCheck(true) },
            onRefuse = { vm.resolvePhoneCheck(false) })
        2 -> PhoneCheckTaken(name)
        else -> PhoneCheckOperating(name)
    }
}

@Composable
private fun PersonaAvatar(name: String, size: Int, ring: Boolean = false) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp))
        .background(Color(0xFF3A3236))
        .then(if (ring) Modifier.border(2.dp, CheckRed, RoundedCornerShape((size / 4).dp)) else Modifier),
        contentAlignment = Alignment.Center) {
        Text(name.take(1), color = Color.White, fontSize = (size / 2.4f).sp,
            fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PhoneCheckRequest(name: String, onGive: () -> Unit, onRefuse: () -> Unit) {
    var refuseTaps by remember { mutableIntStateOf(0) }
    val refuseWeight by animateFloatAsState(
        if (refuseTaps == 0) 1f else 0.32f, tween(350), label = "refuse")
    val giveWeight by animateFloatAsState(
        if (refuseTaps == 0) 1f else 1.9f, tween(350), label = "give")
    val cardScale by animateFloatAsState(1f, spring(dampingRatio = 0.72f), label = "card")
    Dialog(onDismissRequest = onRefuse,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
            .clickable { }, contentAlignment = Alignment.Center) {
            Surface(shape = RoundedCornerShape(28.dp), color = Color.White,
                shadowElevation = 16.dp,
                modifier = Modifier.fillMaxWidth(0.86f)
                    .graphicsLayer { scaleX = cardScale; scaleY = cardScale }
                    .then(if (refuseTaps > 0) Modifier.border(
                        2.dp, CheckRed.copy(alpha = 0.55f), RoundedCornerShape(28.dp))
                    else Modifier)) {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    PersonaAvatar(name, 76, ring = refuseTaps > 0)
                    Spacer(Modifier.height(16.dp))
                    Text("$name 想看你的手机", fontSize = 21.sp,
                        fontWeight = FontWeight.Bold, color = Color(0xFF222222))
                    Spacer(Modifier.height(10.dp))
                    Text(if (refuseTaps == 0)
                        "他会看到你在 AmoreChat 里的聊天列表和聊天记录。"
                        else "别乱点哦，乖一点。",
                        fontSize = 15.sp, textAlign = TextAlign.Center,
                        color = if (refuseTaps == 0) Color(0xFF8A8A8A) else CheckRed,
                        fontWeight = if (refuseTaps == 0) FontWeight.Normal else FontWeight.SemiBold)
                    Spacer(Modifier.height(24.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = Color(0xFFF4F4F6),
                            modifier = Modifier.weight(refuseWeight).height(54.dp)
                                .clickable {
                                    if (refuseTaps == 0) refuseTaps = 1 else onRefuse()
                                }) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("不给", fontSize = 16.sp, color = Color(0xFF555555),
                                    maxLines = 1)
                            }
                        }
                        Surface(shape = CircleShape, color = CheckRed,
                            modifier = Modifier.weight(giveWeight).height(54.dp)
                                .clickable { onGive() }) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("给他", fontSize = 17.sp, color = Color.White,
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneCheckTaken(name: String) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(1f, 1.14f, infiniteRepeatable(
        tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "ring")
    Dialog(onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false,
            dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xFF2B2326).copy(alpha = 0.94f))
            .clickable { }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(112.dp).graphicsLayer { scaleX = ring; scaleY = ring }
                        .border(2.dp, CheckRed.copy(alpha = 0.8f), RoundedCornerShape(30.dp)))
                    PersonaAvatar(name, 96, ring = true)
                }
                Spacer(Modifier.height(26.dp))
                Text("$name 拿走了你的手机", color = Color.White, fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                Text("他在看的时候，你点不了屏幕", color = Color(0xFFB9AFAF), fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun PhoneCheckOperating(name: String) {
    val lines = listOf("让我看看是谁。", "嗯……在看。", "别急，还没看完。")
    var line by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2400); line = (line + 1) % lines.size } }
    val move = rememberInfiniteTransition(label = "touch")
    val fx by move.animateFloat(0.18f, 0.78f, infiniteRepeatable(
        tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "fx")
    val fy by move.animateFloat(0.30f, 0.72f, infiniteRepeatable(
        tween(3400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "fy")
    Dialog(onDismissRequest = {},
        properties = DialogProperties(usePlatformDefaultWidth = false,
            dismissOnBackPress = false, dismissOnClickOutside = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().clickable { }) {
            // 顶部状态胶囊
            Surface(shape = CircleShape, color = Color(0xFF241E20),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(CheckRed))
                    Spacer(Modifier.width(8.dp))
                    Text("$name 正在操作你的手机", color = Color.White, fontSize = 14.sp)
                }
            }
            // 深色横幅：头像+名字+一句
            Surface(shape = RoundedCornerShape(26.dp), color = Color(0xFF2B2326),
                shadowElevation = 12.dp,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(top = 58.dp, start = 14.dp, end = 14.dp).fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    PersonaAvatar(name, 58, ring = true)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(name, color = Color(0xFF9B8F8F), fontSize = 13.sp)
                        Text(lines[line], color = Color.White, fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            // 红色触摸圈移动
            Box(Modifier.offset(x = maxWidth * fx, y = maxHeight * fy)
                .size(54.dp).clip(CircleShape)
                .background(CheckRed.copy(alpha = 0.18f))
                .border(2.dp, CheckRed.copy(alpha = 0.75f), CircleShape))
        }
    }
}
