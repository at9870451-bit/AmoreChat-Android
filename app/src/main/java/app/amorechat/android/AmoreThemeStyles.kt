package app.amorechat.android

import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 十四套内置「角色主题」的统一 token 表：蜜桃云朵 / 御姐 · 玫瑰夜幕 /
 * 少年·清风 / 国风·青竹 / 赛博·霓虹 / 森系·精灵 /
 * 霸总·夜幕 / 阳光·学长 / 公子·竹影 / 赛博·少年 /
 * 骑士·银辉 / 血族·夜宴 / 医生·温柔 / 电竞·少年。
 *
 * 颜色主体仍走 assets/theme-presets/<category>.json 的主题机制（气泡、
 * 输入栏、按钮等）；这里只收 JSON 表达不了的页面层 token：背景渐变+
 * 点缀、虚线边、图标圆、菜单/二级页配色、强制浅/深色与主图素材。
 * 蜜桃/御姐的数值与泛化前逐项一致（AmorePink/AmoreYujie 保留为别名
 * 入口），新主题只加一行数据，不再复制整套页面分支。
 */
internal class AmoreStyle(
    val category: String,
    val presetId: Long,
    /** 强制深色（御姐/赛博）；其余强制浅色，都不跟随系统/外观偏好。 */
    val dark: Boolean,
    val text: Color,
    val muted: Color,
    /** 选中胶囊/发送键等主色底。 */
    val primary: Color,
    /** 主色底上的字色。 */
    val selectedFg: Color,
    /** 强调文字/图标 tint（蜜桃深粉、御姐金、赛博青）。 */
    val accentText: Color,
    val sheetBackground: Color,
    val card: Color,
    val cardAlpha: Float,
    val dash: Color,
    val iconCycle: List<Color>,
    /** 图标圆前景与 iconCycle 同序。 */
    val iconForegrounds: List<Color>,
    /** 背景对角渐变停靠点。 */
    val gradientStops: List<Pair<Float, Color>>,
    /** 角落光晕色（已带透明度）与中心位置（宽高比例）。 */
    val glow: Color,
    val glowCenterX: Float,
    val glowCenterY: Float,
    val glowRadius: Float = 0.75f,
    val cardShadow: Color,
    /** 背景点缀：间距、大小点直径、颜色（已带透明度）。 */
    val dotSpacing: Dp,
    val dotSmall: Dp,
    val dotLarge: Dp,
    val dotColor: Color,
    // Material 配色补充（Theme.paletteFor 用）。
    val palettePrimary: Color,
    val onPalettePrimary: Color,
    val primaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val surfaceVariant: Color,
    val surfaceContainerHigh: Color,
    val outlineVariant: Color,
    /** 顶栏胶囊底（已带透明度）。 */
    val headerColor: Color,
    /** 抽屉搜索胶囊底透明度。 */
    val searchCardAlpha: Float,
    /** 抽屉选中行底。 */
    val selectedRow: Color,
    val scrim: Color,
    val scrimAlpha: Float,
    /** 聊天空状态主图 / 设置横幅图 / 小贴纸 / 设置页侧贴纸。 */
    @DrawableRes val heroRes: Int,
    @DrawableRes val bannerRes: Int,
    @DrawableRes val smallResA: Int,
    @DrawableRes val smallResB: Int,
    @DrawableRes val sideRes: Int,
    val sideWidth: Dp,
    val sideOffsetX: Dp = (-12).dp,
    @DrawableRes val titleResA: Int,
    @DrawableRes val titleResB: Int,
    val titleWidthA: Dp,
    val titleWidthB: Dp,
    val barAlpha: Float = 0.96f,
) {
    fun iconBackground(index: Int): Color =
        iconCycle[kotlin.math.abs(index) % iconCycle.size]

    fun iconForeground(index: Int): Color =
        iconForegrounds[kotlin.math.abs(index) % iconForegrounds.size]

    fun isActive(config: ThemeConfig): Boolean = config.themeCategory == category
}

internal object AmoreStyles {
    /** DeepSeek 深色（默认主题）：背景 #111111、深灰卡片、白字、蓝强调，鲸鱼主图。
     *  与 deepseekLight 同 category，外观三档（浅色/深色/跟随系统）按有效深浅二选一，
     *  见 forConfig(config, dark) 与 AmoreTheme 的 LocalAmoreDark。 */
    val deepseek = AmoreStyle(
        category = "amore-deepseek", presetId = -17L, dark = true,
        text = Color(0xFFFFFFFF), muted = Color(0xFFA6A6A6),
        primary = Color(0xFF4D6BFE), selectedFg = Color.White,
        accentText = Color(0xFFB9C8FF),
        sheetBackground = Color(0xFF111111), card = Color(0xFF1E1E1E), cardAlpha = 1f,
        dash = Color(0xFF2E2E2E),
        iconCycle = listOf(Color(0xFF232946), Color(0xFF2B3560), Color(0xFF232946)),
        iconForegrounds = listOf(Color.White, Color.White, Color.White),
        gradientStops = listOf(0f to Color(0xFF111111), 1f to Color(0xFF111111)),
        glow = Color(0xFF111111), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color.Black.copy(alpha = 0.4f),
        dotSpacing = 42.dp, dotSmall = 1.dp, dotLarge = 1.dp,
        dotColor = Color.Transparent,
        palettePrimary = Color(0xFF4D6BFE), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFF26315E),
        secondary = Color(0xFF8FA8FF), onSecondary = Color(0xFF111111),
        secondaryContainer = Color(0xFF1E2A52),
        tertiary = Color(0xFF8FA8FF), onTertiary = Color(0xFF111111),
        tertiaryContainer = Color(0xFF1E2A52), onTertiaryContainer = Color(0xFF8FA8FF),
        surfaceVariant = Color(0xFF242424), surfaceContainerHigh = Color(0xFF2A2A2A),
        outlineVariant = Color(0xFF2E2E2E),
        headerColor = Color(0xFF1E1E1E).copy(alpha = 0.55f), searchCardAlpha = 0.9f,
        // 抽屉选中行：DeepSeek 蓝色胶囊底（白字由 HistoryRow 按亮度选）。
        selectedRow = Color(0xFF2B3A6B),
        scrim = Color(0xFF000000), scrimAlpha = 0.55f,
        heroRes = R.drawable.amore_whale_fusion, bannerRes = R.drawable.amore_whale_fusion,
        smallResA = R.drawable.amore_whale_fusion, smallResB = R.drawable.amore_whale_fusion,
        sideRes = R.drawable.amore_whale_fusion, sideWidth = 48.dp,
        titleResA = R.drawable.amore_whale_fusion, titleResB = R.drawable.amore_whale_fusion, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.96f,
    )

    /** DeepSeek 浅色：白底、浅灰卡片、浅蓝用户气泡（JSON 投影见
     *  deepSeekLightConfig）、深字、蓝强调，鲸鱼主图与深色同一套。 */
    val deepseekLight = AmoreStyle(
        category = "amore-deepseek", presetId = -17L, dark = false,
        text = Color(0xFF171717), muted = Color(0xFF737373),
        primary = Color(0xFF4D6BFE), selectedFg = Color.White,
        accentText = Color(0xFF4D6BFE),
        sheetBackground = Color(0xFFFFFFFF), card = Color(0xFFF7F7F7), cardAlpha = 1f,
        dash = Color(0xFFE5E5E5),
        iconCycle = listOf(Color(0xFFE3EBFF), Color(0xFFE8F0FF), Color(0xFFE3EBFF)),
        iconForegrounds = listOf(Color(0xFF4D6BFE), Color(0xFF4D6BFE), Color(0xFF4D6BFE)),
        gradientStops = listOf(0f to Color(0xFFFFFFFF), 1f to Color(0xFFFFFFFF)),
        glow = Color(0xFFFFFFFF), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color.Black.copy(alpha = 0.08f),
        dotSpacing = 42.dp, dotSmall = 1.dp, dotLarge = 1.dp,
        dotColor = Color.Transparent,
        palettePrimary = Color(0xFF4D6BFE), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFE3EBFF),
        secondary = Color(0xFF4D6BFE), onSecondary = Color.White,
        secondaryContainer = Color(0xFFE3EBFF),
        tertiary = Color(0xFF4D6BFE), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFE3EBFF), onTertiaryContainer = Color(0xFF244CA8),
        surfaceVariant = Color(0xFFF5F5F5), surfaceContainerHigh = Color(0xFFEDEDED),
        outlineVariant = Color(0xFFEDEDED),
        headerColor = Color(0xFFFFFFFF).copy(alpha = 0.55f), searchCardAlpha = 0.9f,
        // 抽屉选中行：浅蓝底 + 蓝字（HistoryRow 按亮度选 primary）。
        selectedRow = Color(0xFFE3EBFF),
        scrim = Color(0xFF000000), scrimAlpha = 0.30f,
        heroRes = R.drawable.amore_whale_fusion, bannerRes = R.drawable.amore_whale_fusion,
        smallResA = R.drawable.amore_whale_fusion, smallResB = R.drawable.amore_whale_fusion,
        sideRes = R.drawable.amore_whale_fusion, sideWidth = 48.dp,
        titleResA = R.drawable.amore_whale_fusion, titleResB = R.drawable.amore_whale_fusion, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.96f,
    )

    val pink = AmoreStyle(
        category = AmorePink.CATEGORY, presetId = AmorePink.PRESET_ID, dark = false,
        text = AmorePink.text, muted = AmorePink.muted,
        primary = AmorePink.primary, selectedFg = Color.White,
        accentText = AmorePink.accentText,
        sheetBackground = AmorePink.sheetBackground, card = AmorePink.card, cardAlpha = 0.96f,
        dash = AmorePink.dash,
        iconCycle = AmorePink.iconCycle,
        iconForegrounds = listOf(Color.White, Color.White, Color.White),
        gradientStops = listOf(
            0f to Color(0xFFFFDCE9), 0.58f to Color(0xFFFCE7F3),
            0.84f to Color(0xFFF8E9F6), 1f to Color(0xFFE3F0FF),
        ),
        glow = Color(0xFFDCEEFF).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 1f, cardShadow = AmorePink.dash.copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.55f),
        palettePrimary = AmorePink.primary, onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFFFE0EE),
        secondary = AmorePink.iconPurple, onSecondary = AmorePink.text,
        secondaryContainer = Color(0xFFEDE9FE),
        tertiary = AmorePink.iconBlue, onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCEBFF), onTertiaryContainer = Color(0xFF4A6FE3),
        surfaceVariant = Color(0xFFFFE3EF), surfaceContainerHigh = Color(0xFFFFE3EF),
        outlineVariant = Color(0xFFFFD3E4),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.85f,
        selectedRow = Color(0xFFFFE0EE),
        scrim = Color(0xFF5B2333), scrimAlpha = 0.30f,
        heroRes = R.drawable.amore_girl_cloud, bannerRes = R.drawable.amore_girl_settings,
        smallResA = R.drawable.amore_bow_pink, smallResB = R.drawable.amore_strawberry_input,
        sideRes = R.drawable.amore_cat_left, sideWidth = 52.dp, sideOffsetX = (-14).dp,
        titleResA = R.drawable.amore_bow_pink, titleResB = R.drawable.amore_bow_blue, titleWidthA = 54.dp, titleWidthB = 38.dp,
    )

    val yujie = AmoreStyle(
        category = AmoreYujie.CATEGORY, presetId = AmoreYujie.PRESET_ID, dark = true,
        text = AmoreYujie.text, muted = AmoreYujie.muted,
        primary = AmoreYujie.primary, selectedFg = AmoreYujie.text,
        accentText = AmoreYujie.gold,
        sheetBackground = AmoreYujie.sheetBackground, card = AmoreYujie.card, cardAlpha = 0.88f,
        dash = AmoreYujie.dash,
        iconCycle = AmoreYujie.iconCycle,
        iconForegrounds = listOf(AmoreYujie.text, Color(0xFF2A1408), AmoreYujie.text),
        gradientStops = listOf(
            0f to Color(0xFF3A1220), 0.45f to Color(0xFF2A0F24),
            0.78f to Color(0xFF1E0F2E), 1f to Color(0xFF140A1E),
        ),
        glow = AmoreYujie.primary.copy(alpha = 0.38f), glowCenterX = 0.15f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = AmoreYujie.primary.copy(alpha = 0.45f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = AmoreYujie.gold.copy(alpha = 0.5f),
        palettePrimary = AmoreYujie.gold, onPalettePrimary = Color(0xFF2A1408),
        primaryContainer = Color(0xFF4A1E33),
        secondary = AmoreYujie.primary, onSecondary = AmoreYujie.text,
        secondaryContainer = Color(0xFF4B2A5A),
        tertiary = AmoreYujie.iconPurple, onTertiary = AmoreYujie.text,
        tertiaryContainer = Color(0xFF2E2140), onTertiaryContainer = AmoreYujie.text,
        surfaceVariant = Color(0xFF3A1A2E), surfaceContainerHigh = Color(0xFF3A1A2E),
        outlineVariant = Color(0xFF5A3A2E),
        headerColor = AmoreYujie.card.copy(alpha = 0.92f), searchCardAlpha = 0.88f,
        selectedRow = Color(0xFF4A1E33),
        scrim = Color(0xFF0D0614), scrimAlpha = 0.50f,
        heroRes = R.drawable.yujie_woman, bannerRes = R.drawable.yujie_woman,
        smallResA = R.drawable.yujie_rose, smallResB = R.drawable.yujie_lipstick,
        sideRes = R.drawable.yujie_cat, sideWidth = 40.dp, sideOffsetX = (-10).dp,
        titleResA = R.drawable.yujie_rose, titleResB = R.drawable.yujie_crown, titleWidthA = 36.dp, titleWidthB = 44.dp, barAlpha = 0.92f,
    )

    /** 少年·清风：蓝白清爽，浅色。 */
    val shaonian = AmoreStyle(
        category = "amore-shaonian", presetId = -5L, dark = false,
        text = Color(0xFF1E3A5F), muted = Color(0xFF6B87A3),
        primary = Color(0xFF2E9BFF), selectedFg = Color.White,
        accentText = Color(0xFF1D6FD1),
        sheetBackground = Color(0xFFF0F7FF), card = Color(0xFFF8FCFF), cardAlpha = 0.96f,
        dash = Color(0xFF7EC3F7),
        iconCycle = listOf(Color(0xFF7EC3F7), Color(0xFFA5B4FC), Color(0xFF6EE7C8)),
        iconForegrounds = listOf(Color.White, Color.White, Color(0xFF0E4A3A)),
        gradientStops = listOf(
            0f to Color(0xFFDCEEFF), 0.5f to Color(0xFFEAF4FF),
            0.82f to Color(0xFFF2F9FF), 1f to Color(0xFFE0F2FE),
        ),
        glow = Color(0xFFBFE3FF).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color(0xFF7EC3F7).copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.6f),
        palettePrimary = Color(0xFF2E9BFF), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFD9EDFF),
        secondary = Color(0xFFA5B4FC), onSecondary = Color(0xFF1E3A5F),
        secondaryContainer = Color(0xFFE4E7FF),
        tertiary = Color(0xFF6EE7C8), onTertiary = Color(0xFF0E4A3A),
        tertiaryContainer = Color(0xFFD9F7EC), onTertiaryContainer = Color(0xFF0E6B52),
        surfaceVariant = Color(0xFFDFF0FF), surfaceContainerHigh = Color(0xFFDFF0FF),
        outlineVariant = Color(0xFFC3DFF7),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFD9EDFF),
        scrim = Color(0xFF1E3A5F), scrimAlpha = 0.30f,
        heroRes = R.drawable.shaonian_boy, bannerRes = R.drawable.shaonian_boy,
        smallResA = R.drawable.shaonian_boy, smallResB = R.drawable.shaonian_boy,
        sideRes = R.drawable.shaonian_boy, sideWidth = 48.dp,
        titleResA = R.drawable.shaonian_boy, titleResB = R.drawable.shaonian_boy, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 国风·青竹：青绿宣纸，浅色。 */
    val guofeng = AmoreStyle(
        category = "amore-guofeng", presetId = -6L, dark = false,
        text = Color(0xFF1F3D33), muted = Color(0xFF6E8B7E),
        primary = Color(0xFF2F9E7E), selectedFg = Color.White,
        accentText = Color(0xFF1F7A5C),
        sheetBackground = Color(0xFFF4F7EE), card = Color(0xFFFFFDF5), cardAlpha = 0.96f,
        dash = Color(0xFF8FC1A9),
        iconCycle = listOf(Color(0xFF8FC1A9), Color(0xFFC9D6A3), Color(0xFF7FB5B5)),
        iconForegrounds = listOf(Color.White, Color(0xFF3D4A1F), Color.White),
        gradientStops = listOf(
            0f to Color(0xFFE3EFE0), 0.5f to Color(0xFFF1F5E6),
            0.82f to Color(0xFFFAF6E9), 1f to Color(0xFFE6F0E8),
        ),
        glow = Color(0xFFCFE6CF).copy(alpha = 0.55f), glowCenterX = 0f, glowCenterY = 0f, cardShadow = Color(0xFF8FC1A9).copy(alpha = 0.25f),
        dotSpacing = 44.dp, dotSmall = 4.dp, dotLarge = 7.dp,
        dotColor = Color.White.copy(alpha = 0.55f),
        palettePrimary = Color(0xFF2F9E7E), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFD9EFE2),
        secondary = Color(0xFFC9D6A3), onSecondary = Color(0xFF1F3D33),
        secondaryContainer = Color(0xFFEEF2DC),
        tertiary = Color(0xFF7FB5B5), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCEEEE), onTertiaryContainer = Color(0xFF2C5F5F),
        surfaceVariant = Color(0xFFE4EFE0), surfaceContainerHigh = Color(0xFFE4EFE0),
        outlineVariant = Color(0xFFC9DCC8),
        headerColor = Color(0xFFFFFDF5).copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFD9EFE2),
        scrim = Color(0xFF1F3D33), scrimAlpha = 0.30f,
        heroRes = R.drawable.guofeng_girl, bannerRes = R.drawable.guofeng_girl,
        smallResA = R.drawable.guofeng_girl, smallResB = R.drawable.guofeng_girl,
        sideRes = R.drawable.guofeng_girl, sideWidth = 48.dp,
        titleResA = R.drawable.guofeng_girl, titleResB = R.drawable.guofeng_girl, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 赛博·霓虹：深蓝紫霓虹，深色。 */
    val cyber = AmoreStyle(
        category = "amore-cyber", presetId = -7L, dark = true,
        text = Color(0xFFE8F4FF), muted = Color(0xFF9AA8D8),
        primary = Color(0xFF8B5CF6), selectedFg = Color.White,
        accentText = Color(0xFF22D3EE),
        sheetBackground = Color(0xFF0B1026), card = Color(0xFF161B38), cardAlpha = 0.9f,
        dash = Color(0xFF38BDF8),
        iconCycle = listOf(Color(0xFF8B5CF6), Color(0xFF06B6D4), Color(0xFFEC4899)),
        iconForegrounds = listOf(Color.White, Color(0xFF04222B), Color.White),
        gradientStops = listOf(
            0f to Color(0xFF0B1026), 0.45f to Color(0xFF141B3D),
            0.78f to Color(0xFF1E1040), 1f to Color(0xFF0A0F24),
        ),
        glow = Color(0xFF7C3AED).copy(alpha = 0.38f), glowCenterX = 0.85f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = Color(0xFF8B5CF6).copy(alpha = 0.45f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = Color(0xFF22D3EE).copy(alpha = 0.5f),
        palettePrimary = Color(0xFF8B5CF6), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFF1E2A5A),
        secondary = Color(0xFF8B5CF6), onSecondary = Color.White,
        secondaryContainer = Color(0xFF2A1B5E),
        tertiary = Color(0xFFEC4899), onTertiary = Color.White,
        tertiaryContainer = Color(0xFF3D1638), onTertiaryContainer = Color(0xFFFBCFE8),
        surfaceVariant = Color(0xFF1E2547), surfaceContainerHigh = Color(0xFF1E2547),
        outlineVariant = Color(0xFF2E3A6E),
        headerColor = Color(0xFF161B38).copy(alpha = 0.92f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFF1E2A5A),
        scrim = Color(0xFF050816), scrimAlpha = 0.55f,
        heroRes = R.drawable.cyber_girl, bannerRes = R.drawable.cyber_girl,
        smallResA = R.drawable.cyber_girl, smallResB = R.drawable.cyber_girl,
        sideRes = R.drawable.cyber_girl, sideWidth = 48.dp,
        titleResA = R.drawable.cyber_girl, titleResB = R.drawable.cyber_girl, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.92f,
    )

    /** 森系·精灵：森绿奶油，浅色。 */
    val senxi = AmoreStyle(
        category = "amore-senxi", presetId = -8L, dark = false,
        text = Color(0xFF2E4A34), muted = Color(0xFF7A947F),
        primary = Color(0xFF5FA86B), selectedFg = Color.White,
        accentText = Color(0xFF3E7D4E),
        sheetBackground = Color(0xFFF5F8EC), card = Color(0xFFFCFFF4), cardAlpha = 0.96f,
        dash = Color(0xFFA8C686),
        iconCycle = listOf(Color(0xFFA8C686), Color(0xFFF2D38A), Color(0xFF8FC1A9)),
        iconForegrounds = listOf(Color.White, Color(0xFF5A4310), Color.White),
        gradientStops = listOf(
            0f to Color(0xFFE2F0D8), 0.5f to Color(0xFFF0F6E0),
            0.82f to Color(0xFFFFF8E1), 1f to Color(0xFFE8F3DC),
        ),
        glow = Color(0xFFFFE9B8).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 1f, cardShadow = Color(0xFFA8C686).copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.6f),
        palettePrimary = Color(0xFF5FA86B), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFDDEED2),
        secondary = Color(0xFFF2D38A), onSecondary = Color(0xFF2E4A34),
        secondaryContainer = Color(0xFFFBF0D2),
        tertiary = Color(0xFF8FC1A9), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDFF0E4), onTertiaryContainer = Color(0xFF2C5F45),
        surfaceVariant = Color(0xFFE6F0D6), surfaceContainerHigh = Color(0xFFE6F0D6),
        outlineVariant = Color(0xFFCFE0B8),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFDDEED2),
        scrim = Color(0xFF2E4A34), scrimAlpha = 0.30f,
        heroRes = R.drawable.senxi_elf, bannerRes = R.drawable.senxi_elf,
        smallResA = R.drawable.senxi_elf, smallResB = R.drawable.senxi_elf,
        sideRes = R.drawable.senxi_elf, sideWidth = 48.dp,
        titleResA = R.drawable.senxi_elf, titleResB = R.drawable.senxi_elf, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 霸总·夜幕：黑金深色，强制深色。 */
    val bazong = AmoreStyle(
        category = "amore-bazong", presetId = -9L, dark = true,
        text = Color(0xFFF5EAD6), muted = Color(0xFFB8A88F),
        primary = Color(0xFFC9A227), selectedFg = Color(0xFF1A1408),
        accentText = Color(0xFFE3C565),
        sheetBackground = Color(0xFF12100C), card = Color(0xFF1C1913), cardAlpha = 0.92f,
        dash = Color(0xFFC9A227),
        iconCycle = listOf(Color(0xFFD4AF37), Color(0xFF6B1F2A), Color(0xFF3A3428)),
        iconForegrounds = listOf(Color(0xFF1A1408), Color(0xFFF5EAD6), Color(0xFFE3C565)),
        gradientStops = listOf(
            0f to Color(0xFF0A0908), 0.45f to Color(0xFF14110B),
            0.78f to Color(0xFF1E1810), 1f to Color(0xFF0D0B09),
        ),
        glow = Color(0xFFC9A227).copy(alpha = 0.30f), glowCenterX = 0.85f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = Color(0xFFC9A227).copy(alpha = 0.40f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = Color(0xFFC9A227).copy(alpha = 0.5f),
        palettePrimary = Color(0xFFC9A227), onPalettePrimary = Color(0xFF1A1408),
        primaryContainer = Color(0xFF3A2F14),
        secondary = Color(0xFF8C2B39), onSecondary = Color(0xFFF5EAD6),
        secondaryContainer = Color(0xFF3D1620),
        tertiary = Color(0xFFD4AF37), onTertiary = Color(0xFF1A1408),
        tertiaryContainer = Color(0xFF2A2110), onTertiaryContainer = Color(0xFFF5EAD6),
        surfaceVariant = Color(0xFF26211A), surfaceContainerHigh = Color(0xFF26211A),
        outlineVariant = Color(0xFF4A3F28),
        headerColor = Color(0xFF1C1913).copy(alpha = 0.92f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFF3A2F14),
        scrim = Color(0xFF000000), scrimAlpha = 0.55f,
        heroRes = R.drawable.bazong_man, bannerRes = R.drawable.bazong_man,
        smallResA = R.drawable.bazong_man, smallResB = R.drawable.bazong_man,
        sideRes = R.drawable.bazong_man, sideWidth = 48.dp,
        titleResA = R.drawable.bazong_man, titleResB = R.drawable.bazong_man, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.92f,
    )

    /** 阳光·学长：暖黄奶油，强制浅色。 */
    val yangguang = AmoreStyle(
        category = "amore-yangguang", presetId = -10L, dark = false,
        text = Color(0xFF5A3D1E), muted = Color(0xFFA98A63),
        primary = Color(0xFFE8890C), selectedFg = Color.White,
        accentText = Color(0xFFC26A08),
        sheetBackground = Color(0xFFFFF8EC), card = Color(0xFFFFFDF6), cardAlpha = 0.96f,
        dash = Color(0xFFF2C572),
        iconCycle = listOf(Color(0xFFFFD98A), Color(0xFFFFB27D), Color(0xFFA8D8A8)),
        iconForegrounds = listOf(Color(0xFF7A4A12), Color(0xFF7A3A12), Color(0xFF2E5A34)),
        gradientStops = listOf(
            0f to Color(0xFFFFF3D6), 0.5f to Color(0xFFFFF8EC),
            0.82f to Color(0xFFFFFDF4), 1f to Color(0xFFFFEFD0),
        ),
        glow = Color(0xFFFFE3A8).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color(0xFFF2C572).copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.6f),
        palettePrimary = Color(0xFFE8890C), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFFDE8C8),
        secondary = Color(0xFFFFB27D), onSecondary = Color(0xFF5A3D1E),
        secondaryContainer = Color(0xFFFFEFD8),
        tertiary = Color(0xFFA8D8A8), onTertiary = Color(0xFF2E5A34),
        tertiaryContainer = Color(0xFFE4F0D2), onTertiaryContainer = Color(0xFF4E7A3A),
        surfaceVariant = Color(0xFFFFF0D2), surfaceContainerHigh = Color(0xFFFFF0D2),
        outlineVariant = Color(0xFFF2DDB4),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFFDE8C8),
        scrim = Color(0xFF5A3D1E), scrimAlpha = 0.30f,
        heroRes = R.drawable.yangguang_boy, bannerRes = R.drawable.yangguang_boy,
        smallResA = R.drawable.yangguang_boy, smallResB = R.drawable.yangguang_boy,
        sideRes = R.drawable.yangguang_boy, sideWidth = 48.dp,
        titleResA = R.drawable.yangguang_boy, titleResB = R.drawable.yangguang_boy, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 公子·竹影：墨绿宣纸，强制浅色。 */
    val gongzi = AmoreStyle(
        category = "amore-gongzi", presetId = -11L, dark = false,
        text = Color(0xFF22392E), muted = Color(0xFF71877A),
        primary = Color(0xFF2E5E4E), selectedFg = Color(0xFFF7F3E8),
        accentText = Color(0xFF2E5E4E),
        sheetBackground = Color(0xFFF6F1E3), card = Color(0xFFFDFBF2), cardAlpha = 0.96f,
        dash = Color(0xFF7A9B84),
        iconCycle = listOf(Color(0xFF5E8570), Color(0xFFC9B98A), Color(0xFF8AA8A5)),
        iconForegrounds = listOf(Color.White, Color(0xFF4A3D1E), Color.White),
        gradientStops = listOf(
            0f to Color(0xFFE9EFE2), 0.5f to Color(0xFFF4EFE0),
            0.82f to Color(0xFFFAF5E8), 1f to Color(0xFFE4EBDD),
        ),
        glow = Color(0xFFD8E4CC).copy(alpha = 0.55f), glowCenterX = 0f, glowCenterY = 0f, cardShadow = Color(0xFF7A9B84).copy(alpha = 0.25f),
        dotSpacing = 44.dp, dotSmall = 4.dp, dotLarge = 7.dp,
        dotColor = Color.White.copy(alpha = 0.55f),
        palettePrimary = Color(0xFF2E5E4E), onPalettePrimary = Color(0xFFF7F3E8),
        primaryContainer = Color(0xFFDCEAD8),
        secondary = Color(0xFFC9B98A), onSecondary = Color(0xFF22392E),
        secondaryContainer = Color(0xFFEEEBD2),
        tertiary = Color(0xFF8AA8A5), onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCE8E6), onTertiaryContainer = Color(0xFF2E5E57),
        surfaceVariant = Color(0xFFE7EDDC), surfaceContainerHigh = Color(0xFFE7EDDC),
        outlineVariant = Color(0xFFCBD8C2),
        headerColor = Color(0xFFFDFBF2).copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFDCEAD8),
        scrim = Color(0xFF22392E), scrimAlpha = 0.30f,
        heroRes = R.drawable.gongzi_man, bannerRes = R.drawable.gongzi_man,
        smallResA = R.drawable.gongzi_man, smallResB = R.drawable.gongzi_man,
        sideRes = R.drawable.gongzi_man, sideWidth = 48.dp,
        titleResA = R.drawable.gongzi_man, titleResB = R.drawable.gongzi_man, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 赛博·少年：深蓝霓虹，强制深色。 */
    val cyberboy = AmoreStyle(
        category = "amore-cyberboy", presetId = -12L, dark = true,
        text = Color(0xFFE6F2FF), muted = Color(0xFF8FA8CC),
        primary = Color(0xFF1D7CFF), selectedFg = Color.White,
        accentText = Color(0xFF38BDF8),
        sheetBackground = Color(0xFF060D24), card = Color(0xFF0C1733), cardAlpha = 0.9f,
        dash = Color(0xFF38BDF8),
        iconCycle = listOf(Color(0xFF2563EB), Color(0xFF06B6D4), Color(0xFF1E40AF)),
        iconForegrounds = listOf(Color.White, Color(0xFF04222B), Color(0xFFE6F2FF)),
        gradientStops = listOf(
            0f to Color(0xFF050A1F), 0.45f to Color(0xFF0A1638),
            0.78f to Color(0xFF0D1F4D), 1f to Color(0xFF060D24),
        ),
        glow = Color(0xFF2563EB).copy(alpha = 0.38f), glowCenterX = 0.85f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = Color(0xFF2563EB).copy(alpha = 0.45f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = Color(0xFF38BDF8).copy(alpha = 0.5f),
        palettePrimary = Color(0xFF1D7CFF), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFF12306E),
        secondary = Color(0xFF2563EB), onSecondary = Color.White,
        secondaryContainer = Color(0xFF0B2A5E),
        tertiary = Color(0xFF22D3EE), onTertiary = Color(0xFF04222B),
        tertiaryContainer = Color(0xFF0A2E3D), onTertiaryContainer = Color(0xFFA5F3FC),
        surfaceVariant = Color(0xFF14264D), surfaceContainerHigh = Color(0xFF14264D),
        outlineVariant = Color(0xFF1E3A6E),
        headerColor = Color(0xFF0C1733).copy(alpha = 0.92f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFF12306E),
        scrim = Color(0xFF03081A), scrimAlpha = 0.55f,
        heroRes = R.drawable.cyber_boy, bannerRes = R.drawable.cyber_boy,
        smallResA = R.drawable.cyber_boy, smallResB = R.drawable.cyber_boy,
        sideRes = R.drawable.cyber_boy, sideWidth = 48.dp,
        titleResA = R.drawable.cyber_boy, titleResB = R.drawable.cyber_boy, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.92f,
    )


    /** 骑士·银辉：银蓝，强制浅色。 */
    val knight = AmoreStyle(
        category = "amore-knight", presetId = -13L, dark = false,
        text = Color(0xFF22344D), muted = Color(0xFF6E8199),
        primary = Color(0xFF3D6FB8), selectedFg = Color.White,
        accentText = Color(0xFF2F5D9E),
        sheetBackground = Color(0xFFEFF4FB), card = Color(0xFFFBFDFF), cardAlpha = 0.96f,
        dash = Color(0xFF9DB8D9),
        iconCycle = listOf(Color(0xFF8FB0D9), Color(0xFFC7D3E6), Color(0xFFE8C87A)),
        iconForegrounds = listOf(Color.White, Color(0xFF33475F), Color(0xFF6B5210)),
        gradientStops = listOf(
            0f to Color(0xFFE4ECF7), 0.5f to Color(0xFFF2F6FC),
            0.82f to Color(0xFFFAFCFF), 1f to Color(0xFFDCE8F5),
        ),
        glow = Color(0xFFD6E4F5).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color(0xFF9DB8D9).copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.6f),
        palettePrimary = Color(0xFF3D6FB8), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFDCE8F5),
        secondary = Color(0xFFC7D3E6), onSecondary = Color(0xFF22344D),
        secondaryContainer = Color(0xFFE4EAF4),
        tertiary = Color(0xFFE8C87A), onTertiary = Color(0xFF6B5210),
        tertiaryContainer = Color(0xFFFBF0D2), onTertiaryContainer = Color(0xFF8A6D1F),
        surfaceVariant = Color(0xFFE1EBF7), surfaceContainerHigh = Color(0xFFE1EBF7),
        outlineVariant = Color(0xFFC3D4EA),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFDCE8F5),
        scrim = Color(0xFF22344D), scrimAlpha = 0.30f,
        heroRes = R.drawable.knight_man, bannerRes = R.drawable.knight_man,
        smallResA = R.drawable.knight_man, smallResB = R.drawable.knight_man,
        sideRes = R.drawable.knight_man, sideWidth = 48.dp,
        titleResA = R.drawable.knight_man, titleResB = R.drawable.knight_man, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 血族·夜宴：暗红黑，强制深色。 */
    val vampire = AmoreStyle(
        category = "amore-vampire", presetId = -14L, dark = true,
        text = Color(0xFFF3E2E4), muted = Color(0xFFB08A92),
        primary = Color(0xFFA31621), selectedFg = Color(0xFFF3E2E4),
        accentText = Color(0xFFE5484D),
        sheetBackground = Color(0xFF17080C), card = Color(0xFF211016), cardAlpha = 0.92f,
        dash = Color(0xFF8C2B39),
        iconCycle = listOf(Color(0xFF7A1220), Color(0xFFC9A227), Color(0xFF2B2126)),
        iconForegrounds = listOf(Color(0xFFF3E2E4), Color(0xFF241A08), Color(0xFFE8B4B8)),
        gradientStops = listOf(
            0f to Color(0xFF160709), 0.45f to Color(0xFF200A10),
            0.78f to Color(0xFF2A0E16), 1f to Color(0xFF0B0407),
        ),
        glow = Color(0xFFA31621).copy(alpha = 0.34f), glowCenterX = 0.15f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = Color(0xFFA31621).copy(alpha = 0.45f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = Color(0xFFC9A227).copy(alpha = 0.5f),
        palettePrimary = Color(0xFFA31621), onPalettePrimary = Color(0xFFF3E2E4),
        primaryContainer = Color(0xFF3D1620),
        secondary = Color(0xFFC9A227), onSecondary = Color(0xFF241A08),
        secondaryContainer = Color(0xFF2A2110),
        tertiary = Color(0xFFE5484D), onTertiary = Color(0xFF2A060A),
        tertiaryContainer = Color(0xFF3D1016), onTertiaryContainer = Color(0xFFF3C2C6),
        surfaceVariant = Color(0xFF2E1A20), surfaceContainerHigh = Color(0xFF2E1A20),
        outlineVariant = Color(0xFF4A2630),
        headerColor = Color(0xFF211016).copy(alpha = 0.92f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFF3D1620),
        scrim = Color(0xFF080204), scrimAlpha = 0.55f,
        heroRes = R.drawable.vampire_man, bannerRes = R.drawable.vampire_man,
        smallResA = R.drawable.vampire_man, smallResB = R.drawable.vampire_man,
        sideRes = R.drawable.vampire_man, sideWidth = 48.dp,
        titleResA = R.drawable.vampire_man, titleResB = R.drawable.vampire_man, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.92f,
    )

    /** 医生·温柔：白青，强制浅色。 */
    val doctor = AmoreStyle(
        category = "amore-doctor", presetId = -15L, dark = false,
        text = Color(0xFF1E3A3A), muted = Color(0xFF6E8B8B),
        primary = Color(0xFF159A8C), selectedFg = Color.White,
        accentText = Color(0xFF0E7C70),
        sheetBackground = Color(0xFFF0F8F7), card = Color(0xFFFFFFFF), cardAlpha = 0.96f,
        dash = Color(0xFF8FCFC4),
        iconCycle = listOf(Color(0xFF7FCFC2), Color(0xFFA8D8EA), Color(0xFFCDEAC0)),
        iconForegrounds = listOf(Color.White, Color(0xFF1E4A5A), Color(0xFF33512A)),
        gradientStops = listOf(
            0f to Color(0xFFE2F4F1), 0.5f to Color(0xFFF2FAF8),
            0.82f to Color(0xFFFFFFFF), 1f to Color(0xFFE0F2F7),
        ),
        glow = Color(0xFFD2EFE9).copy(alpha = 0.55f), glowCenterX = 1f, glowCenterY = 0f, cardShadow = Color(0xFF8FCFC4).copy(alpha = 0.25f),
        dotSpacing = 42.dp, dotSmall = 5.dp, dotLarge = 8.dp,
        dotColor = Color.White.copy(alpha = 0.6f),
        palettePrimary = Color(0xFF159A8C), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFFD2EFE9),
        secondary = Color(0xFFA8D8EA), onSecondary = Color(0xFF1E3A3A),
        secondaryContainer = Color(0xFFDCEFF7),
        tertiary = Color(0xFFA8D8A8), onTertiary = Color(0xFF33512A),
        tertiaryContainer = Color(0xFFE4F0D2), onTertiaryContainer = Color(0xFF4E7A3A),
        surfaceVariant = Color(0xFFE0F2EF), surfaceContainerHigh = Color(0xFFE0F2EF),
        outlineVariant = Color(0xFFC2E2DA),
        headerColor = Color.White.copy(alpha = 0.94f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFFD2EFE9),
        scrim = Color(0xFF1E3A3A), scrimAlpha = 0.30f,
        heroRes = R.drawable.doctor_man, bannerRes = R.drawable.doctor_man,
        smallResA = R.drawable.doctor_man, smallResB = R.drawable.doctor_man,
        sideRes = R.drawable.doctor_man, sideWidth = 48.dp,
        titleResA = R.drawable.doctor_man, titleResB = R.drawable.doctor_man, titleWidthA = 40.dp, titleWidthB = 40.dp,
    )

    /** 电竞·少年：紫蓝，强制深色。 */
    val esports = AmoreStyle(
        category = "amore-esports", presetId = -16L, dark = true,
        text = Color(0xFFECE9FF), muted = Color(0xFF9A93C9),
        primary = Color(0xFF7C3AED), selectedFg = Color.White,
        accentText = Color(0xFF38BDF8),
        sheetBackground = Color(0xFF100C2A), card = Color(0xFF1A1440), cardAlpha = 0.9f,
        dash = Color(0xFF6D5DF6),
        iconCycle = listOf(Color(0xFF7C3AED), Color(0xFF2563EB), Color(0xFFEC4899)),
        iconForegrounds = listOf(Color.White, Color.White, Color.White),
        gradientStops = listOf(
            0f to Color(0xFF0D0A26), 0.45f to Color(0xFF171038),
            0.78f to Color(0xFF1E1450), 1f to Color(0xFF0A0820),
        ),
        glow = Color(0xFF7C3AED).copy(alpha = 0.38f), glowCenterX = 0.85f, glowCenterY = 0f, glowRadius = 0.8f, cardShadow = Color(0xFF7C3AED).copy(alpha = 0.45f),
        dotSpacing = 46.dp, dotSmall = 2.dp, dotLarge = 3.5.dp,
        dotColor = Color(0xFF38BDF8).copy(alpha = 0.5f),
        palettePrimary = Color(0xFF7C3AED), onPalettePrimary = Color.White,
        primaryContainer = Color(0xFF2A1B5E),
        secondary = Color(0xFF2563EB), onSecondary = Color.White,
        secondaryContainer = Color(0xFF0B2A5E),
        tertiary = Color(0xFFEC4899), onTertiary = Color.White,
        tertiaryContainer = Color(0xFF3D1638), onTertiaryContainer = Color(0xFFFBCFE8),
        surfaceVariant = Color(0xFF241A52), surfaceContainerHigh = Color(0xFF241A52),
        outlineVariant = Color(0xFF352A6E),
        headerColor = Color(0xFF1A1440).copy(alpha = 0.92f), searchCardAlpha = 0.9f,
        selectedRow = Color(0xFF2A1B5E),
        scrim = Color(0xFF05041A), scrimAlpha = 0.55f,
        heroRes = R.drawable.esports_boy, bannerRes = R.drawable.esports_boy,
        smallResA = R.drawable.esports_boy, smallResB = R.drawable.esports_boy,
        sideRes = R.drawable.esports_boy, sideWidth = 48.dp,
        titleResA = R.drawable.esports_boy, titleResB = R.drawable.esports_boy, titleWidthA = 40.dp, titleWidthB = 40.dp, barAlpha = 0.92f,
    )

    val all: List<AmoreStyle> = listOf(deepseek, pink, yujie, shaonian, guofeng, cyber, senxi, bazong, yangguang, gongzi, cyberboy, knight, vampire, doctor, esports)

    /** DeepSeek 按有效深浅选变体（dark=null 时默认深色，兼容非组合调用方）；
     *  其余角色主题仍强制自身浅/深色，不受外观三档影响。 */
    fun forConfig(config: ThemeConfig, dark: Boolean? = null): AmoreStyle? =
        if (config.themeCategory == "amore-deepseek") deepSeek(dark != false)
        else all.firstOrNull { it.category == config.themeCategory }

    fun deepSeek(dark: Boolean): AmoreStyle = if (dark) deepseek else deepseekLight

    /** Applied theme (not a studio draft preview); DeepSeek 为深色变体，
     *  组合内请用 amoreStyle() 拿当前有效变体。 */
    val current: AmoreStyle? get() = forConfig(ThemeManager.config)
}

/** Rendered theme style, including a studio draft preview. Null = 非角色主题。 */
@Composable
internal fun amoreStyle(): AmoreStyle? =
    AmoreStyles.forConfig(renderTheme(), LocalAmoreDark.current)

/**
 * 每套主题的独立视觉语言（不再是同一张虚线卡换色）：背景纹理 / 卡片边框 /
 * 气泡与卡片形状 / 图标形状 / tab 形状 / 标题字体至少三处结构差异。
 * 蜜桃虚线波点圆气泡；御姐实线金边微圆衬线；赛博霓虹描边切角等宽；
 * 国风宣纸墨迹无边框留白；森系叶形圆角；骑士银蓝盾形；血族哥特尖拱；
 * 阳光笔记本横线；霸总黑金极简大字距；少年蓝白细线；公子墨绿竖排点缀；
 * 医生白青十字极简；电竞紫蓝斜切发光；赛博少年蓝霓虹斜切。
 */
internal enum class AmoreTexture { DOTS, SPARKLE, GRID, DIAGONAL, RULED, BAMBOO, LEAVES, LATTICE, CROSS, SLASH, INK }
internal enum class AmoreBorder { DASHED, SOLID, DOUBLE, NEON, THIN, NONE }
internal enum class AmoreShapeKind { ROUND, SOFT_SQUARE, MINIMAL, NOTEBOOK, INK, LEAF, CUT, SLANT, SHIELD, ARCH }

internal class AmoreVisual(
    val texture: AmoreTexture,
    val border: AmoreBorder,
    val shape: AmoreShapeKind,
    val iconShape: AmoreShapeKind,
    val tabShape: AmoreShapeKind,
    val titleFont: FontFamily,
    val titleLetterSpacing: TextUnit = 0.sp,
    val borderWidth: Dp = 1.2.dp,
)

internal val AmoreStyle.visual: AmoreVisual
    get() = when (category) {
        "amore-deepseek" -> AmoreVisual(AmoreTexture.DOTS, AmoreBorder.THIN,
            AmoreShapeKind.ROUND, AmoreShapeKind.ROUND, AmoreShapeKind.ROUND,
            FontFamily.SansSerif, 0.sp, 0.8.dp)
        "amore-yujie" -> AmoreVisual(AmoreTexture.SPARKLE, AmoreBorder.DOUBLE,
            AmoreShapeKind.SOFT_SQUARE, AmoreShapeKind.ROUND, AmoreShapeKind.SOFT_SQUARE,
            FontFamily.Serif, 0.5.sp, 1.2.dp)
        "amore-shaonian" -> AmoreVisual(AmoreTexture.DIAGONAL, AmoreBorder.THIN,
            AmoreShapeKind.ROUND, AmoreShapeKind.ROUND, AmoreShapeKind.ROUND,
            FontFamily.SansSerif, 0.sp, 0.8.dp)
        "amore-guofeng" -> AmoreVisual(AmoreTexture.BAMBOO, AmoreBorder.NONE,
            AmoreShapeKind.INK, AmoreShapeKind.LEAF, AmoreShapeKind.INK,
            FontFamily.Serif, 1.sp)
        "amore-cyber" -> AmoreVisual(AmoreTexture.GRID, AmoreBorder.NEON,
            AmoreShapeKind.CUT, AmoreShapeKind.CUT, AmoreShapeKind.CUT,
            FontFamily.Monospace, 0.5.sp, 1.4.dp)
        "amore-senxi" -> AmoreVisual(AmoreTexture.LEAVES, AmoreBorder.SOLID,
            AmoreShapeKind.LEAF, AmoreShapeKind.LEAF, AmoreShapeKind.LEAF,
            FontFamily.Serif, 0.sp, 1.dp)
        "amore-bazong" -> AmoreVisual(AmoreTexture.SPARKLE, AmoreBorder.SOLID,
            AmoreShapeKind.MINIMAL, AmoreShapeKind.SOFT_SQUARE, AmoreShapeKind.MINIMAL,
            FontFamily.Serif, 2.sp, 1.dp)
        "amore-yangguang" -> AmoreVisual(AmoreTexture.RULED, AmoreBorder.DASHED,
            AmoreShapeKind.NOTEBOOK, AmoreShapeKind.ROUND, AmoreShapeKind.NOTEBOOK,
            FontFamily.Cursive, 0.sp, 1.2.dp)
        "amore-gongzi" -> AmoreVisual(AmoreTexture.BAMBOO, AmoreBorder.NONE,
            AmoreShapeKind.INK, AmoreShapeKind.LEAF, AmoreShapeKind.SOFT_SQUARE,
            FontFamily.Serif, 1.5.sp)
        "amore-cyberboy" -> AmoreVisual(AmoreTexture.GRID, AmoreBorder.NEON,
            AmoreShapeKind.SLANT, AmoreShapeKind.CUT, AmoreShapeKind.SLANT,
            FontFamily.Monospace, 0.5.sp, 1.4.dp)
        "amore-knight" -> AmoreVisual(AmoreTexture.LATTICE, AmoreBorder.DOUBLE,
            AmoreShapeKind.SHIELD, AmoreShapeKind.SHIELD, AmoreShapeKind.SHIELD,
            FontFamily.Serif, 0.5.sp, 1.2.dp)
        "amore-vampire" -> AmoreVisual(AmoreTexture.INK, AmoreBorder.SOLID,
            AmoreShapeKind.ARCH, AmoreShapeKind.ARCH, AmoreShapeKind.ARCH,
            FontFamily.Serif, 1.sp, 1.2.dp)
        "amore-doctor" -> AmoreVisual(AmoreTexture.CROSS, AmoreBorder.THIN,
            AmoreShapeKind.SOFT_SQUARE, AmoreShapeKind.SOFT_SQUARE, AmoreShapeKind.SOFT_SQUARE,
            FontFamily.SansSerif, 0.sp, 0.8.dp)
        "amore-esports" -> AmoreVisual(AmoreTexture.SLASH, AmoreBorder.NEON,
            AmoreShapeKind.SLANT, AmoreShapeKind.SLANT, AmoreShapeKind.SLANT,
            FontFamily.Monospace, 0.5.sp, 1.4.dp)
        else -> AmoreVisual(AmoreTexture.DOTS, AmoreBorder.DASHED, // 蜜桃云朵
            AmoreShapeKind.ROUND, AmoreShapeKind.ROUND, AmoreShapeKind.ROUND,
            FontFamily.SansSerif, 0.sp, 1.5.dp)
    }

/** 按主题形状语言生成 Shape：气泡/卡片/tab/图标共用，radius 为基准圆角。 */
internal fun AmoreStyle.amoreShape(radius: Dp, kind: AmoreShapeKind = visual.shape): Shape =
    when (kind) {
        AmoreShapeKind.ROUND -> RoundedCornerShape(radius)
        AmoreShapeKind.SOFT_SQUARE -> RoundedCornerShape(radius * 0.45f)
        AmoreShapeKind.MINIMAL -> RoundedCornerShape(minOf(radius, 4.dp))
        AmoreShapeKind.NOTEBOOK -> RoundedCornerShape(
            topStart = radius * 0.5f, topEnd = radius,
            bottomEnd = radius * 0.5f, bottomStart = radius)
        AmoreShapeKind.INK -> RoundedCornerShape(
            topStart = radius * 1.5f, topEnd = radius * 0.55f,
            bottomEnd = radius * 1.5f, bottomStart = radius * 0.55f)
        AmoreShapeKind.LEAF -> RoundedCornerShape(
            topStart = radius * 1.6f, topEnd = radius * 0.22f,
            bottomEnd = radius * 1.6f, bottomStart = radius * 0.22f)
        AmoreShapeKind.CUT -> GenericShape { size, _ ->
            val c = minOf(size.minDimension * 0.30f, size.width * 0.16f)
            moveTo(c, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height - c)
            lineTo(size.width - c, size.height); lineTo(0f, size.height); lineTo(0f, c)
            close()
        }
        AmoreShapeKind.SLANT -> GenericShape { size, _ ->
            val s = minOf(size.width * 0.09f, size.height * 0.42f)
            moveTo(s, 0f); lineTo(size.width, 0f)
            lineTo(size.width - s, size.height); lineTo(0f, size.height)
            close()
        }
        AmoreShapeKind.SHIELD -> GenericShape { size, _ ->
            val w = size.width; val h = size.height
            val depth = minOf(h * 0.18f, w * 0.12f)
            val corner = minOf(w * 0.07f, h * 0.18f)
            moveTo(corner, 0f); lineTo(w - corner, 0f)
            quadraticTo(w, 0f, w, corner)
            lineTo(w, h - depth)
            quadraticTo(w, h - depth * 0.25f, w / 2f, h)
            quadraticTo(0f, h - depth * 0.25f, 0f, h - depth)
            lineTo(0f, corner)
            quadraticTo(0f, 0f, corner, 0f)
            close()
        }
        AmoreShapeKind.ARCH -> GenericShape { size, _ ->
            val w = size.width; val h = size.height
            val rise = minOf(h * 0.26f, w * 0.16f)
            val corner = minOf(w * 0.06f, h * 0.16f)
            moveTo(0f, h - corner)
            quadraticTo(0f, h, corner, h)
            lineTo(w - corner, h)
            quadraticTo(w, h, w, h - corner)
            lineTo(w, rise)
            quadraticTo(w, rise * 0.35f, w / 2f, 0f)
            quadraticTo(0f, rise * 0.35f, 0f, rise)
            close()
        }
    }

/** MaterialTheme.shapes 只接受 CornerBasedShape：异形主题用相近的切角/圆角代替。 */
internal fun AmoreStyle.amoreCornerShape(radius: Dp): CornerBasedShape = when (visual.shape) {
    AmoreShapeKind.CUT, AmoreShapeKind.SLANT -> CutCornerShape(
        topStart = radius * 0.6f, topEnd = 0.dp, bottomEnd = radius * 0.6f, bottomStart = 0.dp)
    AmoreShapeKind.SHIELD -> RoundedCornerShape(
        topStart = radius * 0.3f, topEnd = radius * 0.3f, bottomEnd = radius, bottomStart = radius)
    AmoreShapeKind.ARCH -> RoundedCornerShape(
        topStart = radius, topEnd = radius, bottomEnd = radius * 0.3f, bottomStart = radius * 0.3f)
    else -> amoreShape(radius) as CornerBasedShape
}

/**
 * 主题背景：对角渐变 + 角落光晕 + 每主题独立纹理（波点/网格/横线/竹节/
 * 叶形/菱格/十字/斜切线/墨晕/金闪）。纹理 Path 在 drawWithCache 里按
 * 尺寸构建一次并缓存，滚动/重组只重放绘制。
 */
@Composable
internal fun AmoreThemedBackground(style: AmoreStyle, modifier: Modifier = Modifier,
                                   windowAligned: Boolean = true) {
    // Draw in window coordinates: every page shows the same slice of one gradient, so
    // overlays leave no seam and the keyboard does not rescale the wallpaper.
    val root = androidx.compose.ui.platform.LocalView.current.rootView
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.semantics { hideFromAccessibility() }
        .onGloballyPositioned { if (windowAligned) origin = it.positionInWindow() }
        .clipToBounds()
        .drawWithCache {
        val full = if (windowAligned) Size(maxOf(root.width.toFloat(), size.width),
            maxOf(root.height.toFloat(), size.height)) else size
        val gradient = Brush.linearGradient(
            colorStops = style.gradientStops.toTypedArray(),
            start = Offset.Zero,
            end = Offset(full.width, full.height),
        )
        val glow = Brush.radialGradient(
            colors = listOf(style.glow, Color.Transparent),
            center = Offset(full.width * style.glowCenterX, full.height * style.glowCenterY),
            radius = maxOf(full.width, full.height) * style.glowRadius,
        )
        val texture = buildTexturePath(style, full)
        onDrawBehind {
            translate(-origin.x, -origin.y) {
                drawRect(gradient, size = full)
                drawRect(glow, size = full)
                val (path, filled, strokeWidth, alphaScale) = texture
                val color = style.dotColor.copy(alpha = style.dotColor.alpha * alphaScale)
                if (filled) drawPath(path, color)
                else drawPath(path, color, style = Stroke(width = strokeWidth))
            }
        }
    })
}

/** 纹理 Path 构建：返回 (path, 是否填充, 描边宽 px, 透明度系数)。 */
private fun androidx.compose.ui.unit.Density.buildTexturePath(
    style: AmoreStyle, full: Size,
): TextureSpec {
    val path = Path()
    fun grid(spacingDp: Float, block: (Float, Float, Int, Int) -> Unit) {
        val spacing = spacingDp.dp.toPx()
        var row = 0; var y = spacing / 2f
        while (y < full.height + spacing) {
            var col = 0
            var x = if (row % 2 == 0) spacing / 2f else spacing
            while (x < full.width + spacing) { block(x, y, row, col); x += spacing; col++ }
            y += spacing; row++
        }
    }
    return when (style.visual.texture) {
        AmoreTexture.DOTS -> {
            val spacing = style.dotSpacing.toPx()
            var row = 0; var y = spacing / 2f
            while (y < full.height + spacing) {
                var col = 0
                var x = if (row % 2 == 0) spacing / 2f else spacing
                while (x < full.width + spacing) {
                    val d = (if ((row + col) % 3 == 0) style.dotLarge else style.dotSmall).toPx()
                    path.addOval(Rect(Offset(x - d / 2f, y - d / 2f), Size(d, d)))
                    x += spacing; col++
                }
                y += spacing; row++
            }
            TextureSpec(path, true, 0f, 1f)
        }
        AmoreTexture.SPARKLE -> {
            grid(64f) { x, y, row, col ->
                if ((row + col) % 2 != 0) return@grid
                val r = (if ((row * 3 + col) % 4 == 0) 5.dp else 3.dp).toPx()
                path.moveTo(x, y - r); path.lineTo(x + r * 0.35f, y - r * 0.35f)
                path.lineTo(x + r, y); path.lineTo(x + r * 0.35f, y + r * 0.35f)
                path.lineTo(x, y + r); path.lineTo(x - r * 0.35f, y + r * 0.35f)
                path.lineTo(x - r, y); path.lineTo(x - r * 0.35f, y - r * 0.35f)
                path.close()
            }
            TextureSpec(path, true, 0f, 0.9f)
        }
        AmoreTexture.GRID -> {
            val s = 36.dp.toPx()
            var x = s; while (x < full.width) { path.moveTo(x, 0f); path.lineTo(x, full.height); x += s }
            var y = s; while (y < full.height) { path.moveTo(0f, y); path.lineTo(full.width, y); y += s }
            TextureSpec(path, false, 1.dp.toPx(), 0.32f)
        }
        AmoreTexture.DIAGONAL -> {
            val s = 46.dp.toPx()
            var d = -full.height
            while (d < full.width) { path.moveTo(d, full.height); path.lineTo(d + full.height, 0f); d += s }
            TextureSpec(path, false, 1.dp.toPx(), 0.30f)
        }
        AmoreTexture.RULED -> {
            val s = 34.dp.toPx()
            var y = s; while (y < full.height) { path.moveTo(0f, y); path.lineTo(full.width, y); y += s }
            val margin = 38.dp.toPx()
            path.moveTo(margin, 0f); path.lineTo(margin, full.height)
            TextureSpec(path, false, 1.dp.toPx(), 0.55f)
        }
        AmoreTexture.BAMBOO -> {
            // 竖排竹节：竖线 + 错落的节横纹（公子/国风的竖排点缀）。
            val s = 76.dp.toPx()
            var x = s * 0.7f; var col = 0
            while (x < full.width + s) {
                path.moveTo(x, 0f); path.lineTo(x, full.height)
                var y = (col % 3) * 90.dp.toPx() + 70.dp.toPx()
                while (y < full.height) {
                    path.moveTo(x - 5.dp.toPx(), y); path.lineTo(x + 5.dp.toPx(), y)
                    y += 180.dp.toPx()
                }
                x += s; col++
            }
            TextureSpec(path, false, 1.1.dp.toPx(), 0.34f)
        }
        AmoreTexture.LEAVES -> {
            grid(58f) { x, y, row, col ->
                if ((row + col) % 2 != 0) return@grid
                val len = 11.dp.toPx(); val wid = 4.5.dp.toPx()
                val angle = if ((row + col) % 4 == 0) -0.7f else 0.7f
                val cos = kotlin.math.cos(angle); val sin = kotlin.math.sin(angle)
                fun pt(lx: Float, ly: Float) = Offset(x + lx * cos - ly * sin, y + lx * sin + ly * cos)
                val tip = pt(len, 0f); val tail = pt(-len, 0f)
                val sideA = pt(0f, wid); val sideB = pt(0f, -wid)
                path.moveTo(tail.x, tail.y)
                path.quadraticTo(sideA.x, sideA.y, tip.x, tip.y)
                path.quadraticTo(sideB.x, sideB.y, tail.x, tail.y)
                path.close()
            }
            TextureSpec(path, true, 0f, 0.55f)
        }
        AmoreTexture.LATTICE -> {
            val s = 42.dp.toPx()
            var d = -full.height
            while (d < full.width + full.height) {
                path.moveTo(d, full.height); path.lineTo(d + full.height, 0f)
                path.moveTo(d, 0f); path.lineTo(d + full.height, full.height)
                d += s
            }
            TextureSpec(path, false, 0.9.dp.toPx(), 0.26f)
        }
        AmoreTexture.CROSS -> {
            grid(56f) { x, y, row, col ->
                if ((row + col) % 2 != 0) return@grid
                val r = 5.dp.toPx()
                path.moveTo(x - r, y); path.lineTo(x + r, y)
                path.moveTo(x, y - r); path.lineTo(x, y + r)
            }
            TextureSpec(path, false, 2.dp.toPx(), 0.5f)
        }
        AmoreTexture.SLASH -> {
            grid(52f) { x, y, row, col ->
                val len = 13.dp.toPx()
                path.moveTo(x - len * 0.4f, y + len * 0.5f)
                path.lineTo(x + len * 0.4f, y - len * 0.5f)
                if ((row + col) % 3 == 0) {
                    path.moveTo(x + 6.dp.toPx(), y + len * 0.5f)
                    path.lineTo(x + 6.dp.toPx() + len * 0.8f, y - len * 0.5f)
                }
            }
            TextureSpec(path, false, 1.6.dp.toPx(), 0.5f)
        }
        AmoreTexture.INK -> {
            grid(150f) { x, y, row, col ->
                val r = (if ((row + col) % 2 == 0) 52.dp else 34.dp).toPx()
                path.addOval(Rect(Offset(x - r, y - r * 0.7f), Size(r * 2f, r * 1.4f)))
            }
            TextureSpec(path, true, 0f, 0.16f)
        }
    }
}

private data class TextureSpec(val path: Path, val filled: Boolean,
                               val strokeWidth: Float, val alphaScale: Float)

/**
 * 主题边框（旧名 amoreThemedDashed 保留给全部调用点）：按视觉语言画
 * 虚线/实线/双线金边/霓虹发光/细线/无边框，轮廓跟随主题形状。
 * 国风/公子 NONE = 宣纸留白，不画边。
 */
internal fun Modifier.amoreThemedDashed(style: AmoreStyle, radius: Dp = 28.dp,
                                       kind: AmoreShapeKind = style.visual.shape): Modifier {
    val visual = style.visual
    if (visual.border == AmoreBorder.NONE) return this
    return drawWithCache {
        val stroke = visual.borderWidth.toPx()
        fun outlinePath(inset: Float): Path {
            val shape = style.amoreShape(radius, kind)
            val outline = shape.createOutline(
                Size((size.width - inset * 2).coerceAtLeast(0f),
                     (size.height - inset * 2).coerceAtLeast(0f)),
                layoutDirection, this)
            val local = Path()
            when (outline) {
                is Outline.Generic -> local.addPath(outline.path)
                is Outline.Rounded -> local.addRoundRect(outline.roundRect)
                is Outline.Rectangle -> local.addRect(outline.rect)
            }
            return Path().apply { addPath(local, Offset(inset, inset)) }
        }
        val main = outlinePath(stroke / 2f)
        val inner = if (visual.border == AmoreBorder.DOUBLE) outlinePath(3.5.dp.toPx()) else null
        val dashEffect = if (visual.border == AmoreBorder.DASHED)
            PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx())) else null
        onDrawWithContent {
            drawContent()
            when (visual.border) {
                AmoreBorder.NEON -> {
                    drawPath(main, style.dash.copy(alpha = 0.28f),
                        style = Stroke(width = stroke * 3.2f))
                    drawPath(main, style.dash, style = Stroke(width = stroke))
                }
                AmoreBorder.THIN -> drawPath(main, style.dash.copy(alpha = 0.85f),
                    style = Stroke(width = stroke))
                else -> {
                    drawPath(main, style.dash,
                        style = Stroke(width = stroke, pathEffect = dashEffect))
                    inner?.let {
                        drawPath(it, style.dash.copy(alpha = 0.65f),
                            style = Stroke(width = 0.7.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** 主题卡片：玻璃质感（半透明毛玻璃+白高光描边+阴影，背景透出）+ 主题边框。 */
internal fun Modifier.amoreThemedCard(style: AmoreStyle, radius: Dp = 28.dp): Modifier =
    amoreGlass(style, radius, elevation = if (style.visual.border == AmoreBorder.NONE) 5.dp else 6.dp)
        .amoreThemedDashed(style, radius)

/** 分隔线：虚线主题画虚线、双线主题画双线、霓虹画发光线、无边框主题画淡墨线。 */
@Composable
internal fun AmoreThemedDashedLine(style: AmoreStyle, modifier: Modifier = Modifier) {
    Box(modifier.height(4.dp).drawWithCache {
        val dashEffect = if (style.visual.border == AmoreBorder.DASHED)
            PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx())) else null
        onDrawBehind {
            val y = size.height / 2f
            when (style.visual.border) {
                AmoreBorder.DOUBLE -> {
                    drawLine(style.dash.copy(alpha = 0.8f), Offset(0f, y - 1.2.dp.toPx()),
                        Offset(size.width, y - 1.2.dp.toPx()), 1.dp.toPx())
                    drawLine(style.dash.copy(alpha = 0.5f), Offset(0f, y + 1.2.dp.toPx()),
                        Offset(size.width, y + 1.2.dp.toPx()), 0.7.dp.toPx())
                }
                AmoreBorder.NEON -> {
                    drawLine(style.dash.copy(alpha = 0.3f), Offset(0f, y),
                        Offset(size.width, y), 3.5.dp.toPx())
                    drawLine(style.dash, Offset(0f, y), Offset(size.width, y), 1.2.dp.toPx())
                }
                AmoreBorder.NONE -> drawLine(style.dash.copy(alpha = 0.35f), Offset(0f, y),
                    Offset(size.width, y), 1.dp.toPx())
                else -> drawLine(style.dash.copy(alpha = 0.7f), Offset(0f, y),
                    Offset(size.width, y), 1.5.dp.toPx(), pathEffect = dashEffect)
            }
        }
    })
}

/** 设置页图标：直径 44dp，形状按主题（圆/叶/盾/尖拱/切角/斜切/微圆方），三色交替底。 */
@Composable
internal fun AmoreThemedIconCircle(style: AmoreStyle, icon: ImageVector, index: Int) {
    Box(
        Modifier.size(44.dp)
            .amoreGlass(style.iconBackground(index), 22.dp, style.dark,
                style.amoreShape(22.dp, style.visual.iconShape), elevation = 4.dp)
            .amoreThemedDashed(style, 22.dp, style.visual.iconShape)
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = style.iconForeground(index))
    }
}

/** 设置页文字图标（字体大小行「格式」字）：44dp 交替底色，形状同上。 */
@Composable
internal fun AmoreThemedIconCircleText(style: AmoreStyle, label: String, index: Int) {
    Box(
        Modifier.size(44.dp)
            .amoreGlass(style.iconBackground(index), 22.dp, style.dark,
                style.amoreShape(22.dp, style.visual.iconShape), elevation = 4.dp)
            .amoreThemedDashed(style, 22.dp, style.visual.iconShape)
            .semantics { hideFromAccessibility() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = style.iconForeground(index), fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = style.visual.titleFont)
    }
}

/** 菜单/设置行间分隔虚线：角色主题画虚线，其它主题不画。 */
@Composable
internal fun AmoreThemedMenuDivider() {
    amoreStyle()?.let { style ->
        AmoreThemedDashedLine(style, Modifier.fillMaxWidth().padding(horizontal = 14.dp))
    }
}
