package app.amorechat.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PersonalizationUi(vm: AmoreViewModel, state: AppState) {
    var error by remember { mutableStateOf("") }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.setAvatar(uri) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.setAvatar(uri) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SectionCard(tr("本机头像")) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LocalAvatar(state.preferences.avatarPath, 76.dp)
                Text(state.account?.username ?: tr("访客"), style = MaterialTheme.typography.titleMedium)
                MutedNote(tr("头像只保存在当前设备，不上传到账号服务。"))
                OutlinedButton(onClick = {
                    runCatching { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        .onFailure { error = tr("无法打开照片选择器，可改用图片文件。") }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("从照片选择")) }
                TextButton(onClick = {
                    runCatching { file.launch(arrayOf("image/*")) }.onFailure { error = tr("无法打开系统文件选择器。") }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("选择图片文件")) }
                if (state.preferences.avatarPath.isNotBlank()) TextButton(onClick = { vm.preferences { it.copy(avatarPath = "") } },
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(tr("恢复默认头像")) }
            }
        }
        SectionCard(tr("阅读偏好")) {
            CapabilitySwitch(tr("思考内容自动折叠"), tr("回复结束后折叠思考过程；点击消息中的“思考过程”可重新展开。"),
                state.preferences.foldReasoning) { enabled -> vm.preferences { it.copy(foldReasoning = enabled) } }
            CapabilitySwitch(tr("主题动态背景"), tr("按主题飘落/闪烁的轻量背景，关闭后只留渐变。"),
                state.preferences.themeAmbient) { enabled -> vm.preferences { it.copy(themeAmbient = enabled) } }
        }
        MutedNote(tr("模型思考与搜索开关在聊天输入栏中控制；仅在当前模型声明支持时可用。"))
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}
