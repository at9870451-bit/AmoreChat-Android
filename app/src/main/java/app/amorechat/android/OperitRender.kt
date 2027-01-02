/* Operit status bar / avatar adaptation; a3613c86176c555dce34e0274c997e3ffdc4ad3e.
 * LGPL-3.0-only. Modified AmoreChat 2026-12-12. */
package app.amorechat.android

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainHeight
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

internal val LocalOperitConfig=compositionLocalOf<ThemeConfig?>{null}
@Composable internal fun renderTheme():ThemeConfig = LocalOperitConfig.current ?: ThemeManager.config

@Suppress("DEPRECATION")
@Composable internal fun OperitSystemBars(config:ThemeConfig) {
    val view=LocalView.current;val o=config.operit
    val activity=view.context as? Activity ?: return
    val foreground=MaterialTheme.colorScheme.onSurface
    val style=AmoreStyles.forConfig(config, LocalAmoreDark.current)
    DisposableEffect(activity,o,style) {
        if(style != null) {
            // 角色主题 edge-to-edge：状态栏/导航栏全透明，根部渐变透出来；
            // 浅色主题系统图标深色（light bars），深色主题浅色。切走时恢复原值。
            val window=activity.window
            val controls=WindowCompat.getInsetsController(window,view)
            val oldStatus=window.statusBarColor;val oldNav=window.navigationBarColor
            val oldLightStatus=controls.isAppearanceLightStatusBars
            val oldLightNav=controls.isAppearanceLightNavigationBars
            window.statusBarColor=android.graphics.Color.TRANSPARENT
            window.navigationBarColor=android.graphics.Color.TRANSPARENT
            controls.isAppearanceLightStatusBars=!style.dark
            controls.isAppearanceLightNavigationBars=!style.dark
            controls.show(WindowInsetsCompat.Type.statusBars())
            controls.show(WindowInsetsCompat.Type.navigationBars())
            return@DisposableEffect onDispose {
                window.statusBarColor=oldStatus;window.navigationBarColor=oldNav
                controls.isAppearanceLightStatusBars=oldLightStatus
                controls.isAppearanceLightNavigationBars=oldLightNav
            }
        }
        if(!o.enabled)return@DisposableEffect onDispose { }
        val window=activity.window;val old=window.statusBarColor
        val controls=WindowCompat.getInsetsController(window,view)
        val oldLight=controls.isAppearanceLightStatusBars
        if(o.b("status_bar_hidden"))controls.hide(WindowInsetsCompat.Type.statusBars()) else controls.show(WindowInsetsCompat.Type.statusBars())
        if(o.b("status_bar_transparent"))window.statusBarColor=android.graphics.Color.TRANSPARENT
        else if(o.b("use_custom_status_bar_color"))o.i("custom_status_bar_color")?.let { window.statusBarColor=it }
        controls.isAppearanceLightStatusBars=if(o.b("force_app_bar_content_color_enabled"))o.s("app_bar_content_color_mode")=="dark" else foreground.red<.5f
        onDispose { window.statusBarColor=old;controls.isAppearanceLightStatusBars=oldLight;controls.show(WindowInsetsCompat.Type.statusBars()) }
    }
}
internal data class OperitMessageLayout(val enabled: Boolean, val showAvatar: Boolean, val showName: Boolean)

internal fun operitMessageLayout(user: Boolean, values: OperitValues) = OperitMessageLayout(
    enabled = values.enabled,
    showAvatar = values.enabled && values.b("bubble_show_avatar") &&
        (values.s("chat_style") == "bubble" || values.s(if (user) "custom_user_avatar_uri" else "custom_ai_avatar_uri").isNotBlank()),
    showName = values.enabled && values.b(if (user) "show_user_name" else "show_role_name"),
)

/** A lazy row is one message block, not a separate identity line. Reserve the avatar
 * width before measuring any body (including continuation slices / actions). Measure
 * the body loosely so a short bubble stays next to its avatar instead of filling a Row
 * weight or leaving the body only the 44dp that should have belonged to the avatar. */
@Composable
internal fun OperitMessageBlock(user: Boolean, state: AppState, firstBlock: Boolean,
                               modifier: Modifier = Modifier, config: ThemeConfig = renderTheme(),
                               content: @Composable () -> Unit) =
    OperitMessageBlock(user, firstBlock, state.account?.username, state.preferences.avatarPath,
        remember(state.preferences.contextJson) {
            ContextLibrary.decode(state.preferences.contextJson).selectedPersona?.name
        }, modifier, config, content)

/** Narrow-params block: a streaming publish must not recompose every visible
 *  row just because the whole AppState instance changed. */
@Composable
internal fun OperitMessageBlock(user: Boolean, firstBlock: Boolean, accountName: String?,
                               avatarPath: String, personaName: String?,
                               modifier: Modifier = Modifier, config: ThemeConfig = renderTheme(),
                               content: @Composable () -> Unit) {
    val policy = operitMessageLayout(user, config.operit)
    val side = if (user) "user" else "ai"
    if (!policy.enabled) {
        Box(modifier.fillMaxWidth(), contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart) { content() }
        return
    }
    Layout(modifier = modifier.fillMaxWidth(), content = {
        Box(Modifier.testTag("message.$side.body")) { content() }
        if (firstBlock && policy.showName) OperitMessageIdentity(user, accountName, personaName, config)
        if (firstBlock && policy.showAvatar) OperitMessageAvatar(user, avatarPath, config)
    }) { measurables, constraints ->
        val avatarWidth = if (policy.showAvatar) 36.dp.roundToPx().coerceAtMost(constraints.maxWidth) else 0
        val gap = if (policy.showAvatar) 8.dp.roundToPx().coerceAtMost((constraints.maxWidth - avatarWidth).coerceAtLeast(0)) else 0
        val bodyMax = (constraints.maxWidth - avatarWidth - gap).coerceAtLeast(0)
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxWidth = bodyMax)
        val body = measurables[0].measure(loose)
        var next = 1
        val name = if (firstBlock && policy.showName) measurables[next++].measure(loose) else null
        val avatar = if (firstBlock && policy.showAvatar) measurables[next].measure(
            constraints.copy(minWidth = avatarWidth, maxWidth = avatarWidth, minHeight = avatarWidth, maxHeight = avatarWidth)) else null
        val bodyTop = if (name != null) name.height + 5.dp.roundToPx() else 0
        val width = constraints.maxWidth
        val height = constraints.constrainHeight(bodyTop + maxOf(body.height, avatar?.height ?: 0))
        layout(width, height) {
            // Place by the painted body's width, not a weighted full-width content column.
            val bodyX = if (user) width - avatarWidth - gap - body.width else avatarWidth + gap
            body.place(bodyX, bodyTop)
            name?.place(if (user) width - avatarWidth - gap - name.width else avatarWidth + gap, 0)
            avatar?.place(if (user) width - avatarWidth else 0, bodyTop)
        }
    }
}

/** The name is part of the content column; it never creates its own transcript row. */
@Composable internal fun OperitMessageIdentity(user: Boolean, state: AppState, config: ThemeConfig = renderTheme()) =
    OperitMessageIdentity(user, state.account?.username,
        remember(state.preferences.contextJson) {
            ContextLibrary.decode(state.preferences.contextJson).selectedPersona?.name
        }, config)

@Composable internal fun OperitMessageIdentity(user: Boolean, accountName: String?, personaName: String?,
                                            config: ThemeConfig = renderTheme()) {
    if (!operitMessageLayout(user, config.operit).showName) return
    Text(if (user) accountName ?: "用户" else personaName ?: "助手",
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.testTag("message.${if (user) "user" else "ai"}.name"))
}

@Composable private fun OperitMessageAvatar(user: Boolean, avatarPath: String, config: ThemeConfig) {
    val o = config.operit
    val shape = if (o.s("avatar_shape") == "square") RoundedCornerShape(o.f("avatar_corner_radius").coerceIn(0f, 16f).dp) else CircleShape
    val uri = o.s(if (user) "custom_user_avatar_uri" else "custom_ai_avatar_uri")
    Box(Modifier.size(36.dp).clip(shape).background(MaterialTheme.colorScheme.secondaryContainer)
        .testTag("message.${if (user) "user" else "ai"}.avatar"), contentAlignment = Alignment.Center) {
        if (uri.isNotBlank()) ThemeImage(uri, Modifier.matchParentSize())
        else if (user && avatarPath.isNotBlank()) LocalAvatar(avatarPath, 36.dp, shape)
        else Text(if (user) "U" else "AI", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable internal fun operitMessageFont(side:String):androidx.compose.ui.text.font.FontFamily? {
    val context=androidx.compose.ui.platform.LocalContext.current
    val values=renderTheme().operit
    val face=remember(context,values,side) {
        operitTypeface(context,values,side) ?: operitTypeface(context,values)
    }
    return face?.let { androidx.compose.ui.text.font.FontFamily(it) }
}

private val operitDurations=mutableStateMapOf<String,Long>()
/** Measured generation time is session-local: imported records never get invented timings. */
@Composable internal fun OperitObserveGeneration(lastAssistantId: String?, generating: Boolean) {
    val id=lastAssistantId
    LaunchedEffect(id,generating) {
        if(id==null||!generating)return@LaunchedEffect
        val start=android.os.SystemClock.elapsedRealtime()
        try {
            while(true) {
                operitDurations[id]=android.os.SystemClock.elapsedRealtime()-start
                kotlinx.coroutines.delay(250)
            }
        } finally {
            operitDurations[id]=android.os.SystemClock.elapsedRealtime()-start
            if(operitDurations.size>256)operitDurations.keys.firstOrNull()?.let { operitDurations.remove(it) }
        }
    }
}
internal fun operitEstimatedTokens(text:String):Int = kotlin.math.ceil(text.sumOf {
    if(it.code in 0x2E80..0x9FFF)1.0 else .25
}).toInt()
@Composable internal fun OperitMessageMetadata(message:ChatMessage, generating: Boolean,
                                              modelName: String?, modelProvider: String?) {
    val o=renderTheme().operit;if(!o.enabled)return
    val parts=mutableListOf<String>()
    if(o.b("show_message_token_stats"))parts.add("约 ${operitEstimatedTokens(message.content)+operitEstimatedTokens(message.reasoning)} token")
    if(o.b("show_message_timestamp"))parts.add(remember(message.createdAt) {
        java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(message.createdAt))
    })
    if(o.b("show_status_tags"))parts.add(when(message.status) {
        "done"->"已完成";"failed","error"->"失败";"interrupted"->"已停止";else->if(generating)"生成中" else message.status
    })
    if(message.role!="user") {
        if(o.b("show_model_name"))parts.add("当前模型：${modelName ?: "未选择"}")
        if(o.b("show_model_provider"))parts.add("当前提供商："+(modelProvider ?: "未选择"))
        val millis=operitDurations[message.id]
        if(o.b("show_message_timing_stats"))parts.add(millis?.let { "本次 %.1f 秒".format(it/1000.0) } ?: "耗时未记录")
        if(o.b("show_message_token_speed"))parts.add(millis?.takeIf { it>0 }?.let {
            "约 %.1f token/s".format((operitEstimatedTokens(message.content)+operitEstimatedTokens(message.reasoning))*1000.0/it)
        } ?: "速度未记录")
    }
    if(parts.isNotEmpty())Text(parts.joinToString(" · "),style=MaterialTheme.typography.labelSmall,
        color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(vertical=4.dp))
}
