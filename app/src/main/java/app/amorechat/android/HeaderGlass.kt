package app.amorechat.android

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A local backdrop sample, never a full-width toolbar fill. The captured source
 * excludes this header, so sampling cannot record itself or accumulate opacity. */
@Composable
internal fun HeaderGlassSurface(backdrop: OperitBackdrop, dark: Boolean, tint: Color,
                                modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val amore = amoreStyle()
    val shape = amore?.amoreShape(22.dp, amore.visual.tabShape) ?: RoundedCornerShape(22.dp)
    // fix47 顶栏毛玻璃：所有主题（含 DeepSeek 灰黑/蜜桃）都采样顶栏下方
    // 滚动的消息做模糊 + 半透明主题色，消息滚到顶栏下仍隐约可见；
    // 主题只保留形状与虚线边，不再实心盖住。API<31 无 RenderEffect 时
    // 退化为同等半透明底（仍透出下方消息，只是无模糊）。
    val glassTint = amore?.headerColor ?: tint
    var position by remember { mutableStateOf(Offset.Zero) }
    val effect = remember {
        if (Build.VERSION.SDK_INT >= 31) runCatching { HeaderBlur31.create() }.getOrNull() else null
    }
    Box(modifier.clip(shape)
        .then(amore?.let { Modifier.amoreThemedDashed(it, 22.dp, it.visual.tabShape) }
            ?: Modifier.border(0.65.dp,
                if (dark) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f), shape))) {
        // Android 12+ blurs only this sampled background, never icons or content.
        // Older releases retain the same translucent fill without GPU blur.
        Canvas(Modifier.matchParentSize().onGloballyPositioned { position = it.positionInRoot() }
            .graphicsLayer { renderEffect = effect; alpha = 0.84f }) {
            val delta = backdrop.origin - position
            with(drawContext.canvas) {
                save()
                try { translate(delta.x, delta.y); drawLayer(backdrop.layer) }
                finally { restore() }
            }
        }
        Canvas(Modifier.matchParentSize()) {
            // 半透明主题底：alpha 封顶 0.55，下方消息透出；顶部高光保留玻璃感。
            if (glassTint.alpha > 0f) drawRect(glassTint.copy(
                alpha = glassTint.alpha.coerceAtMost(0.55f)))
            else drawRect(if (dark) Color.White.copy(alpha = 0.075f) else Color.Black.copy(alpha = 0.025f))
            drawRect(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = if (dark) 0.06f else 0.18f), Color.Transparent)))
        }
        content()
    }
}

@android.annotation.TargetApi(31)
private object HeaderBlur31 {
    fun create(): RenderEffect = android.graphics.RenderEffect.createBlurEffect(
        12f, 12f, android.graphics.Shader.TileMode.CLAMP).asComposeRenderEffect()
}

/** Explicit 44dp target, transparent until pressed; the group owns its glass. */
@Composable
internal fun HeaderGlassAction(label: String, tag: String, enabled: Boolean = true,
                               onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    Box(Modifier.size(44.dp).testTag(tag).clip(CircleShape)
        .semantics { contentDescription = label }
        .clickable(interactionSource = interactions, indication = null, enabled = enabled,
            role = Role.Button, onClick = onClick)
        .background(if (pressed) Color.White.copy(alpha = 0.09f) else Color.Transparent)
        .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        contentAlignment = Alignment.Center, content = content)
}

@Composable
internal fun NewConversationGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val scale = size.minDimension / 24f
        val outline = Path().apply {
            moveTo(12f * scale, 2.8f * scale)
            cubicTo(6.2f * scale, 2.8f * scale, 2.8f * scale, 6.6f * scale, 2.8f * scale, 11.8f * scale)
            cubicTo(2.8f * scale, 14.3f * scale, 3.7f * scale, 16.3f * scale, 5.2f * scale, 17.8f * scale)
            lineTo(3.4f * scale, 21.1f * scale)
            lineTo(9.1f * scale, 19.9f * scale)
            cubicTo(16f * scale, 21.7f * scale, 21.2f * scale, 17.5f * scale, 21.2f * scale, 11.8f * scale)
            cubicTo(21.2f * scale, 6.6f * scale, 17.8f * scale, 2.8f * scale, 12f * scale, 2.8f * scale)
            close()
        }
        drawPath(outline, color, style = Stroke(1.65f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val line = 1.65f * scale
        drawLine(color, Offset(8.6f * scale, 11.5f * scale), Offset(15.4f * scale, 11.5f * scale), line, StrokeCap.Round)
        drawLine(color, Offset(12f * scale, 8.1f * scale), Offset(12f * scale, 14.9f * scale), line, StrokeCap.Round)
    }
}
