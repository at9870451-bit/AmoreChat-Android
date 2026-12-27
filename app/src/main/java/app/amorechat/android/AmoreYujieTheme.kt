package app.amorechat.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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

/** 深酒红→墨紫渐变 + 金色细闪点（通用实现见 AmoreThemedBackground，数值不变）。 */
@Composable
internal fun AmoreYujieBackground(modifier: Modifier = Modifier) =
    AmoreThemedBackground(AmoreStyles.yujie, modifier)

/** 金虚线边框：1.5dp、dash 7/5（与粉虚线同规格，换金色）。 */
internal fun Modifier.amoreYujieDashed(radius: Dp = 28.dp): Modifier =
    amoreThemedDashed(AmoreStyles.yujie, radius)

/** 深色半透明卡 + 金虚线边 + 酒红阴影。 */
internal fun Modifier.amoreYujieCard(radius: Dp = 28.dp): Modifier =
    amoreThemedCard(AmoreStyles.yujie, radius)

/** 设置行分隔金虚线。 */
@Composable
internal fun AmoreYujieDashedLine(modifier: Modifier = Modifier) =
    AmoreThemedDashedLine(AmoreStyles.yujie, modifier)

/** 设置页图标圆：直径 44dp，酒红/金/墨紫交替底色。 */
@Composable
internal fun AmoreYujieIconCircle(icon: ImageVector, index: Int) =
    AmoreThemedIconCircle(AmoreStyles.yujie, icon, index)

/** 设置页文字图标圆（字体大小行「格式」字）：44dp 交替底色。 */
@Composable
internal fun AmoreYujieIconCircleText(label: String, index: Int) =
    AmoreThemedIconCircleText(AmoreStyles.yujie, label, index)
