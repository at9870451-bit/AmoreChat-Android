package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 玻璃质感（雪夜桌面参考）：毛玻璃半透明底 + 顶部高光 + 白描边 + 柔和阴影，
 * 背景（主题渐变/壁纸图）从底下透出。
 *
 * minSdk=26，真 backdrop blur 需要捕获背景层（OperitGlass 已在 API33+ 对
 * 气泡/抽屉做 RuntimeShader 折射+模糊）；通用卡片/图标/tab 若直接对自身
 * 内容加 RenderEffect 会把文字一起糊掉，故这里用半透明色+高光描边+阴影
 * 模拟，文字保持清晰。tint 取主题色，alpha 按明暗分档保证不糊字：
 * 浅色主题底更白更实，深色主题底更透但描边更亮。
 */
internal fun Modifier.amoreGlass(
    tint: Color,
    radius: Dp,
    dark: Boolean = false,
    shape: Shape = RoundedCornerShape(radius),
    elevation: Dp = 6.dp,
): Modifier {
    val top = lerp(tint, Color.White, if (dark) 0.16f else 0.55f)
        .copy(alpha = if (dark) 0.52f else 0.62f)
    val bottom = tint.copy(alpha = if (dark) 0.42f else 0.48f)
    val edge = Color.White.copy(alpha = if (dark) 0.42f else 0.72f)
    return shadow(elevation, shape, clip = false,
            ambientColor = tint.copy(alpha = 0.18f), spotColor = tint.copy(alpha = 0.18f))
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)), shape)
        .border(1.dp, edge, shape)
        .drawWithContent {
            drawContent()
            // 顶部内高光弧线：仅在圆角矩形形状下绘制，避免异形主题描边错位。
            if (shape is RoundedCornerShape) {
                val inset = 1.2.dp.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = if (dark) 0.34f else 0.55f),
                            Color.Transparent),
                        startY = 0f, endY = size.height * 0.55f),
                    topLeft = Offset(inset, inset),
                    size = Size((size.width - inset * 2).coerceAtLeast(0f),
                        (size.height - inset * 2).coerceAtLeast(0f)),
                    cornerRadius = CornerRadius(radius.toPx()),
                    style = Stroke(width = 1.1.dp.toPx()))
            }
        }
}

/** 主题玻璃：tint=主题卡色，形状跟随主题视觉语言（圆/叶/盾/切角…）。 */
internal fun Modifier.amoreGlass(style: AmoreStyle, radius: Dp,
                                 kind: AmoreShapeKind = style.visual.shape,
                                 elevation: Dp = 6.dp): Modifier =
    amoreGlass(style.card, radius, style.dark, style.amoreShape(radius, kind), elevation)

/** 无主题（自定义/AI 主题）玻璃：tint 由调用方给（卡色/主色）。 */
internal fun Modifier.amoreGlassOr(tint: Color, radius: Dp, dark: Boolean): Modifier =
    amoreGlass(tint, radius, dark)
