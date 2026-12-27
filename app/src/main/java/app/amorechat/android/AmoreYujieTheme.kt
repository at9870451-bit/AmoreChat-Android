package app.amorechat.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 御姐主题「御姐 · 玫瑰夜幕」，与蜜桃云朵并列、互斥（category 二选一）。
 * 颜色主体走 assets/theme-presets/amore-yujie.json；这里负责 JSON 表达不了的
 * 深酒红→墨紫渐变、金色细闪点、金虚线边框、图标圆与贴纸摆放。强制深色
 * （见 AmoreTheme）；切回蜜桃云朵后各页面原样恢复粉色。
 */
object AmoreYujie {
    const val CATEGORY = "amore-yujie"
    const val PRESET_ID = -4L

    val text = Color(0xFFFFF6E8)          // 奶白
    val muted = Color(0xFFC9B8A6)
    val primary = Color(0xFF8E2434)       // 酒红
    val gold = Color(0xFFC9A227)          // 金
    val accentText = gold
    val sheetBackground = Color(0xFF1E0F1C)
    val card = Color(0xFF2E1626)          // 深色卡（套用时再带透明度）
    val dash = gold
    val iconWine = Color(0xFF8E2434)
    val iconGold = Color(0xFFC9A227)
    val iconPurple = Color(0xFF4B2A5A)    // 墨紫
    val iconCycle = listOf(iconWine, iconGold, iconPurple)

    fun isActive(config: ThemeConfig): Boolean = config.themeCategory == CATEGORY

    /** Applied theme (not a studio draft preview). */
    val isActive: Boolean get() = isActive(ThemeManager.config)
}

/** Rendered theme, including a studio draft preview of the yujie preset. */
@Composable
internal fun amoreYujieActive(): Boolean = AmoreYujie.isActive(renderTheme())

/**
 * 深酒红→墨紫对角渐变 + 金色细闪点（间距 46dp、直径 2/3.5dp、低透明交替）。
 * 画刷与闪点 Path 在 drawWithCache 里按尺寸缓存，滚动/重组只重放绘制。
 */
@Composable
internal fun AmoreYujieBackground(modifier: Modifier = Modifier) {
    Box(modifier.semantics { hideFromAccessibility() }.drawWithCache {
        val gradient = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color(0xFF3A1220),
                0.45f to Color(0xFF2A0F24),
                0.78f to Color(0xFF1E0F2E),
                1f to Color(0xFF140A1E),
            ),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        )
        val wineGlow = Brush.radialGradient(
            colors = listOf(Color(0xFF8E2434).copy(alpha = 0.38f), Color.Transparent),
            center = Offset(size.width * 0.15f, 0f),
            radius = maxOf(size.width, size.height) * 0.8f,
        )
        val spacing = 46.dp.toPx()
        val sparkles = Path()
        var row = 0
        var y = spacing / 2f
        while (y < size.height + spacing) {
            var x = if (row % 2 == 0) spacing / 2f else spacing
            var col = 0
            while (x < size.width + spacing) {
                val diameter = (if ((row + col) % 3 == 0) 3.5.dp else 2.dp).toPx()
                sparkles.addOval(Rect(Offset(x - diameter / 2f, y - diameter / 2f), Size(diameter, diameter)))
                x += spacing
                col++
            }
            y += spacing
            row++
        }
        val sparkleColor = AmoreYujie.gold.copy(alpha = 0.5f)
        onDrawBehind {
            drawRect(gradient)
            drawRect(wineGlow)
            drawPath(sparkles, sparkleColor)
        }
    })
}

/** 金虚线边框：1.5dp、dash 7/5（与粉虚线同规格，换金色）。 */
internal fun Modifier.amoreYujieDashed(radius: Dp = 28.dp): Modifier = drawWithCache {
    val stroke = 1.5.dp.toPx()
    val inset = stroke / 2f
    val path = Path().apply {
        addRoundRect(
            RoundRect(
                rect = Rect(inset, inset, size.width - inset, size.height - inset),
                cornerRadius = CornerRadius(radius.toPx()),
            ),
        )
    }
    val effect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
    onDrawWithContent {
        drawContent()
        drawPath(path, AmoreYujie.dash, style = Stroke(width = stroke, pathEffect = effect))
    }
}

/** 深色半透明卡 + 金虚线边 + 酒红阴影。 */
internal fun Modifier.amoreYujieCard(radius: Dp = 28.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return shadow(6.dp, shape, clip = false,
            ambientColor = AmoreYujie.primary.copy(alpha = 0.45f),
            spotColor = AmoreYujie.primary.copy(alpha = 0.45f))
        .background(AmoreYujie.card.copy(alpha = 0.88f), shape)
        .amoreYujieDashed(radius)
}

/** 设置行分隔金虚线。 */
@Composable
internal fun AmoreYujieDashedLine(modifier: Modifier = Modifier) {
    Box(modifier.height(1.5.dp).drawWithCache {
        val effect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
        val y = size.height / 2f
        onDrawBehind {
            drawLine(AmoreYujie.dash.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y),
                strokeWidth = size.height, pathEffect = effect)
        }
    })
}

/** 图标圆前景：金底配深字，酒红/墨紫底配奶白。 */
private fun yujieIconForeground(index: Int): Color =
    if (kotlin.math.abs(index) % AmoreYujie.iconCycle.size == 1) Color(0xFF2A1408) else AmoreYujie.text

/** 设置页图标圆：直径 44dp，酒红/金/墨紫交替底色。 */
@Composable
internal fun AmoreYujieIconCircle(icon: ImageVector, index: Int) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(AmoreYujie.iconCycle[kotlin.math.abs(index) % AmoreYujie.iconCycle.size])
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = yujieIconForeground(index))
    }
}

/** 设置页文字图标圆（字体大小行「格式」字）：44dp 交替底色。 */
@Composable
internal fun AmoreYujieIconCircleText(label: String, index: Int) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(AmoreYujie.iconCycle[kotlin.math.abs(index) % AmoreYujie.iconCycle.size])
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = yujieIconForeground(index), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 菜单/设置行间分隔虚线：御姐金虚线、蜜桃粉虚线、其它主题不画。 */
@Composable
internal fun AmoreThemedMenuDivider() {
    when {
        amoreYujieActive() -> AmoreYujieDashedLine(Modifier.fillMaxWidth().padding(horizontal = 14.dp))
        amorePinkActive() -> AmorePinkDashedLine(Modifier.fillMaxWidth().padding(horizontal = 14.dp))
    }
}
