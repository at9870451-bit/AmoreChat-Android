package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun ThemeStyle.glyph(fallback: ImageVector): ImageVector = when (text("glyph")) {
    "circle" -> Icons.Outlined.Circle
    "star" -> Icons.Outlined.StarBorder
    "heart" -> Icons.Outlined.FavoriteBorder
    "sparkle" -> Icons.Outlined.AutoAwesome
    else -> fallback
}

@Composable
internal fun ThemeInputField(value: String, onChange: (String) -> Unit, style: ThemeStyle, modifier: Modifier = Modifier,
                             focusChanged: (Boolean) -> Unit = {}, linesChanged: (Int) -> Unit = {},
                             drawInnerBackground: Boolean = true, minHeightDp: Float = 44f) {
    val colors = MaterialTheme.colorScheme
    val font = style.number("fontSize", 10f..36f) ?: 17.5f
    val lineHeight = style.number("lineSpacing", 0f..64f)?.let { font * 1.18f + it }
        ?: style.number("lineHeight", 1f..2.5f)?.let { font * it }
    val textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = font.sp, fontWeight = style.weight(),
        color = style.color("fg", colors.onSurface), textAlign = when (style.text("alignment")) {
            "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start
        },
        // 单行时文字与 placeholder 垂直居中：给确定行高并在 decorationBox 居中，
        // 避免 placeholder 偏上、与输入文字不在一条基线。
        lineHeight = (lineHeight ?: font * 1.25f).sp)
    BasicTextField(value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = minHeightDp.dp).onFocusChanged { focusChanged(it.isFocused) },
        textStyle = textStyle,
        cursorBrush = SolidColor(style.color("caret", colors.primary)), maxLines = 5,
        onTextLayout = { linesChanged(it.lineCount) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { inner ->
            val innerPaint = style.color("innerBg", Color.Transparent)
            val innerAlpha = if (drawInnerBackground) style.number("innerAlpha", 0f..1f) ?: 1f else 0f
            val innerBackground = if (drawInnerBackground && innerPaint.alpha * innerAlpha > 0f)
                Modifier.background(innerPaint.copy(alpha = innerPaint.alpha * innerAlpha), RoundedCornerShape(6.dp)) else Modifier
            Box(Modifier.fillMaxWidth().heightIn(min = minHeightDp.dp).then(innerBackground),
                contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(tr("发消息或按住说话"), Modifier.fillMaxWidth(),
                    style = textStyle.copy(color = style.color("placeholder", colors.onSurfaceVariant)),
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) { inner() }
                when (style.text("decoration")) {
                    "christmas" -> Row(Modifier.align(Alignment.TopEnd).padding(end = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("❄", color = style.color("caret", colors.primary), style = MaterialTheme.typography.labelSmall)
                        Text("✦", color = style.color("caret", colors.primary), style = MaterialTheme.typography.labelSmall)
                    }
                    "spring" -> Row(Modifier.align(Alignment.TopEnd).padding(end = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("✿", color = style.color("caret", colors.primary), style = MaterialTheme.typography.labelSmall)
                        Text("✧", color = style.color("caret", colors.primary), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        })
}

@Composable
internal fun ThemeControlButton(style: ThemeStyle, icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit,
                                paint: Color = Color.Transparent, tint: Color = MaterialTheme.colorScheme.onSurface,
                                stroke: Float = 1.4f, glyphSize: Float = 19f, hitSizeDp: Float = 44f,
                                capHit: Boolean = false) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val variant = when { !enabled -> style.child("disabled"); pressed -> style.child("pressed"); else -> ThemeStyle() }
    val look = variant.over(style)
    val opacity = variant.alpha ?: ((style.alpha ?: 1f) * when {
        !enabled -> style.number("disabledAlpha", 0f..1f) ?: 0.35f
        pressed -> style.number("pressedAlpha", 0f..1f) ?: 0.85f
        else -> 1f
    })
    // capHit（输入栏）：主题 minSize/iconSize 不得把按钮撑出胶囊行高，图标封顶框内。
    val hit = if (capHit) hitSizeDp
        else (style.number("minSize", 36f..64f) ?: hitSizeDp).coerceAtLeast(hitSizeDp)
    val rawSize = style.number("iconSize", 10f..32f) ?: style.number("size", 10f..32f) ?: glyphSize
    val size = if (capHit) minOf(rawSize, glyphSize, hit - 14f).coerceAtLeast(12f) else rawSize
    val visual = if (capHit) (hit - 4f).coerceAtLeast(size + 6f)
        else maxOf(28f, size + 6f, hit - 12f)
    val shape = RoundedCornerShape((style.radius ?: visual / 2f).dp)
    val width = style.number("borderWidth", 0f..8f) ?: stroke
    Box(Modifier.size(hit.dp).clickable(interactionSource = interactions, indication = null, enabled = enabled,
        role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(visual.dp).alpha(opacity).clip(shape).background(look.color("bg", paint))
            .then(if (width > 0) Modifier.border(width.dp, style.color("borderColor", tint), shape) else Modifier),
            contentAlignment = Alignment.Center) {
            Icon(style.glyph(icon), label, Modifier.size(size.dp), tint = look.color("icon", tint))
        }
    }
}

@Composable
internal fun ThemeModeChip(label: String, icon: ImageVector, on: Boolean, enabled: Boolean, theme: ThemeStyle,
                            button: ThemeStyle, onClick: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val dark = palette.background.luminance() < 0.5f
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    // Pink theme: 深度思考粉胶囊紫字 / 智能搜索蓝胶囊蓝字 must stay coloured
    // even when the model lacks the capability; only dim, do not repaint.
    val pink = amoreStyle() != null
    val look = when { !enabled && !pink -> button.child("disabled"); pressed -> button.child("pressed"); else -> ThemeStyle() }
    val selectedBg = if (dark) Color(0xFF222C42) else Color(0xFFD1E3FF)
    val selectedOutline = if (dark) Color(0xFF33456E) else Color(0xFF8CABED)
    val fg = theme.color(if (on) "onFg" else "fg", if (on) palette.primary else palette.onSurface)
    val iconColor = look.color("icon", theme.color(if (on) "onIcon" else "icon", button.color("icon", fg)))
    val bg = look.color("bg", theme.color(if (on) "onBg" else "bg", button.color("bg", if (on) selectedBg else Color.Transparent)))
    val stroke = theme.number("borderWidth", 0f..8f) ?: button.number("borderWidth", 0f..8f) ?: 0.8f
    val shape = RoundedCornerShape((theme.radius ?: button.radius ?: 50f).dp)
    val alpha = look.alpha ?: (if (!enabled) button.number("disabledAlpha", 0f..1f) ?: if (pink) 0.75f else 0.42f
        else if (pressed) button.number("pressedAlpha", 0f..1f) ?: 0.85f else 1f)
    Box(Modifier.heightIn(min = (button.number("minSize", 36f..64f) ?: 44f).coerceAtLeast(44f).dp)
        .semantics { selected = on }.clickable(interactions, null, enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Row(Modifier.alpha(alpha * (theme.alpha ?: button.alpha ?: 1f)).clip(shape).background(bg)
            .then(if (stroke > 0f) Modifier.border(stroke.dp, theme.color("borderColor", button.color("borderColor", if (on)
                selectedOutline else if (dark) Color(0xFF4D4D4D) else Color(0xFFCCCCCC))), shape) else Modifier)
            .heightIn(min = 34.dp).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy((theme.number("gap", 0f..64f) ?: 5f).coerceAtMost(20f).dp)) {
            Icon(button.glyph(icon), null, Modifier.size((button.number("iconSize", 10f..32f) ?: button.number("size", 10f..32f) ?: 16f).dp), tint = iconColor)
            Text(label, color = fg, style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.5.sp))
        }
    }
}
