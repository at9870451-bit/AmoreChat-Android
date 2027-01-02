package app.amorechat.android

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** 当前有效深浅（AmoreTheme 按外观三档/角色主题算出后下发）；
 *  amoreStyle() 用它选 DeepSeek 浅/深变体，null = 不在 AmoreTheme 内。 */
internal val LocalAmoreDark = compositionLocalOf<Boolean?> { null }

private val LightPalette = lightColorScheme(
    primary = Color(0xFF3363D6), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8F0FF), onPrimaryContainer = Color(0xFF244CA8),
    background = Color.White, onBackground = Color(0xFF171717),
    surface = Color.White, onSurface = Color(0xFF171717),
    surfaceVariant = Color(0xFFF5F5F5), onSurfaceVariant = Color(0xFF707070),
    surfaceContainer = Color(0xFFF7F7F7), surfaceContainerLow = Color(0xFFF5F5F5),
    surfaceContainerHigh = Color(0xFFEDEDED), outline = Color(0xFFD9D9D9),
    outlineVariant = Color(0xFFE8E8E8), error = Color(0xFFBA1A1A),
)
private val DarkPalette = darkColorScheme(
    primary = Color(0xFF4D6BFE), onPrimary = Color.White,
    primaryContainer = Color(0xFF1D2B53), onPrimaryContainer = Color(0xFFD9E2FF),
    // DeepSeek 深色：背景 #111111，卡片/容器逐级略亮。
    background = Color(0xFF111111), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF1E1E1E), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF242424), onSurfaceVariant = Color(0xFFA6A6A6),
    surfaceContainer = Color(0xFF1E1E1E), surfaceContainerLow = Color(0xFF161616),
    surfaceContainerHigh = Color(0xFF2A2A2A), outline = Color(0xFF2E2E2E),
    outlineVariant = Color(0xFF2E2E2E), error = Color(0xFFFFB4AB),
)

/** Theme tokens override the stock palette; absent fields keep the original colours.
 *  Pure function of (theme, dark) so callers can remember() the scheme: a new
 *  ColorScheme identity on every recomposition would invalidate the whole tree. */
private fun paletteFor(t: ThemeConfig, dark: Boolean): androidx.compose.material3.ColorScheme {
    fun c(hex: String?, fallback: Color) = parseThemeColor(hex) ?: fallback
    AmoreStyles.forConfig(t, dark)?.let { style ->
        // 角色主题强制浅/深色（style.dark；DeepSeek 变体已按有效深浅选好），
        // 不跟随系统深色模式，避免深色
        // 表面压在浅色渐变上（或反之）。JSON 字段优先，容器/tint 取 token 表；
        // palettePrimary 驱动开关、滑杆、单选与链接 tint。
        val basePalette = if (style.dark) DarkPalette else LightPalette
        return basePalette.copy(
            primary = if (style.category == AmoreYujie.CATEGORY) style.palettePrimary
                else c(t.accent, style.palettePrimary),
            onPrimary = style.onPalettePrimary,
            primaryContainer = style.primaryContainer, onPrimaryContainer = style.text,
            secondary = if (style.dark && style.category == AmoreYujie.CATEGORY)
                c(t.accent, style.secondary) else style.secondary,
            onSecondary = style.onSecondary,
            secondaryContainer = style.secondaryContainer, onSecondaryContainer = style.text,
            tertiary = style.tertiary, onTertiary = style.onTertiary,
            tertiaryContainer = style.tertiaryContainer,
            onTertiaryContainer = style.onTertiaryContainer,
            background = c(t.background, style.sheetBackground),
            onBackground = t.typography.color("fg", style.text),
            surface = c(t.cardBg, style.card),
            onSurface = t.typography.color("fg", style.text),
            surfaceVariant = style.surfaceVariant,
            onSurfaceVariant = t.typography.color("muted", style.muted),
            surfaceContainer = c(t.cardBg, style.card),
            surfaceContainerLow = style.sheetBackground,
            surfaceContainerHigh = style.surfaceContainerHigh,
            outline = c(t.divider, style.dash),
            outlineVariant = style.outlineVariant,
        )
    }
    val base = if (dark) DarkPalette else LightPalette
    if (t.isDefault) return base
    val o=t.operit
    val primary=c(t.accent,base.primary)
    val secondary=if(o.enabled&&o.b("use_custom_colors"))c(o.color("custom_secondary_color"),base.secondary) else base.secondary
    fun foreground(color:Color):Color = when(o.s("on_color_mode")) {
        "light" -> Color.White;"dark" -> Color.Black
        else -> if(.299f*color.red+.587f*color.green+.114f*color.blue>.5f)Color.Black else Color.White
    }
    return base.copy(
        secondary=secondary,onSecondary=if(o.enabled&&o.b("use_custom_colors"))foreground(secondary) else base.onSecondary,
        primary = primary,
        primaryContainer=if(o.enabled&&o.b("use_custom_colors"))androidx.compose.ui.graphics.lerp(primary,if(dark)Color.Black else Color.White,if(dark).3f else .7f) else base.primaryContainer,
        secondaryContainer=if(o.enabled&&o.b("use_custom_colors"))androidx.compose.ui.graphics.lerp(secondary,if(dark)Color.Black else Color.White,if(dark).3f else .7f) else base.secondaryContainer,
        onPrimary = if(o.enabled&&o.b("use_custom_colors"))foreground(primary) else t.buttons.color("primaryFg", base.onPrimary),
        background = c(t.background, base.background),
        onBackground = t.typography.color("fg", c(t.cardFg, base.onBackground)),
        surface = c(t.cardBg, base.surface),
        surfaceContainer = c(t.cardBg, base.surfaceContainer),
        surfaceContainerLow = c(t.cardBg, base.surfaceContainerLow),
        surfaceContainerHigh = c(t.cardBg, base.surfaceContainerHigh),
        onSurface = t.typography.color("fg", c(t.cardFg, base.onSurface)),
        onSurfaceVariant = t.typography.color("muted", base.onSurfaceVariant),
        outline = c(t.divider, base.outline),
        outlineVariant = c(t.divider, base.outlineVariant),
    )
}

@Composable
fun AmoreTheme(preferences: Preferences, content: @Composable () -> Unit) {
    val theme = renderTheme()
    val o = theme.operit
    val baseStyle = AmoreStyles.forConfig(theme)
    val isDeepSeek = baseStyle?.category == "amore-deepseek"
    // DeepSeek 外观三档以 preferences.appearance 为准（浅色/深色/跟随系统），
    // 不被主题文档里的 Operit 显式模式盖掉；其余主题保持原口径。
    val mode = if (isDeepSeek) preferences.appearance
        else theme.appearanceMode(preferences.appearance)
    // Read Configuration on every composition so system mode follows uiMode changes.
    // 其余角色主题强制浅/深色（蜜桃/少年/国风/森系浅，御姐/赛博深），
    // 不跟随系统/外观偏好，防深浅污染；DeepSeek 按三档切浅/深变体。
    val dark = if (isDeepSeek) appearanceIsDark(mode, isSystemInDarkTheme())
        else baseStyle?.dark ?: appearanceIsDark(mode, isSystemInDarkTheme())
    // 浅色时把已存深色文档投影成白底浅蓝一套下发（renderTheme 全局生效），
    // 已存文档不改写，切回深色/系统深色即原样 #111111。
    val effectiveTheme = remember(theme, dark) {
        if (isDeepSeek && !dark) deepSeekLightConfig(theme) else theme
    }
    val density = LocalDensity.current
    val fontScale = density.fontScale * (if(o.enabled&&o.b("use_custom_font"))o.f("font_scale",1f).coerceIn(.8f,1.5f) else preferences.fontScale.coerceIn(0.85f, 1.5f))
    // The app preference multiplies, rather than replaces, Android's accessibility size.
    val scaledDensity = remember(density.density, fontScale) { Density(density.density, fontScale) }
    CompositionLocalProvider(LocalDensity provides scaledDensity,
        LocalAmoreDark provides dark, LocalOperitConfig provides effectiveTheme) {
        val context=androidx.compose.ui.platform.LocalContext.current
        val typeface=androidx.compose.runtime.remember(o,context) { operitTypeface(context,o) }
        val family=remember(typeface) { typeface?.let { androidx.compose.ui.text.font.FontFamily(it) } }
        val scheme=remember(effectiveTheme,dark) { paletteFor(effectiveTheme,dark) }
        val amoreVisual=AmoreStyles.forConfig(effectiveTheme,dark)?.visual
        val typography=remember(family,theme.themeCategory) { val base=androidx.compose.material3.Typography()
            // 角色主题标题字体：御姐/国风/骑士/血族/霸总衬线、赛博电竞等宽、
            // 阳光手写体；霸总大字距。正文保持易读字体不跟随。
            val titled=if(amoreVisual==null)base else base.copy(
            displayLarge=base.displayLarge.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            displayMedium=base.displayMedium.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            displaySmall=base.displaySmall.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            headlineLarge=base.headlineLarge.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            headlineMedium=base.headlineMedium.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            headlineSmall=base.headlineSmall.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            titleLarge=base.titleLarge.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            titleMedium=base.titleMedium.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing),
            titleSmall=base.titleSmall.copy(fontFamily=amoreVisual.titleFont,letterSpacing=amoreVisual.titleLetterSpacing))
            if(family==null)titled else titled.copy(
            displayLarge=base.displayLarge.copy(fontFamily=family),displayMedium=base.displayMedium.copy(fontFamily=family),
            displaySmall=base.displaySmall.copy(fontFamily=family),headlineLarge=base.headlineLarge.copy(fontFamily=family),
            headlineMedium=base.headlineMedium.copy(fontFamily=family),headlineSmall=base.headlineSmall.copy(fontFamily=family),
            bodyLarge=base.bodyLarge.copy(fontFamily=family),bodyMedium=base.bodyMedium.copy(fontFamily=family),
            bodySmall=base.bodySmall.copy(fontFamily=family),titleLarge=base.titleLarge.copy(fontFamily=family),
            titleMedium=base.titleMedium.copy(fontFamily=family),titleSmall=base.titleSmall.copy(fontFamily=family),
            labelLarge=base.labelLarge.copy(fontFamily=family),labelMedium=base.labelMedium.copy(fontFamily=family),labelSmall=base.labelSmall.copy(fontFamily=family)) }
        // 角色主题弹窗/菜单圆角：DropdownMenu 用 extraSmall、AlertDialog 用
        // large，粉主题时统一大圆角，不再是纯白直角矩形。
        val amoreStyleForShapes = AmoreStyles.forConfig(effectiveTheme,dark)
        // 弹窗/菜单形状跟随主题视觉语言（切角/叶形/盾形/尖拱…），不再统一大圆角。
        val shapes=remember(amoreStyleForShapes?.category) { if(amoreStyleForShapes!=null) androidx.compose.material3.Shapes(
            extraSmall=amoreStyleForShapes.amoreCornerShape(20.dp),
            small=amoreStyleForShapes.amoreCornerShape(20.dp),
            medium=amoreStyleForShapes.amoreCornerShape(24.dp),
            large=amoreStyleForShapes.amoreCornerShape(28.dp),
            extraLarge=amoreStyleForShapes.amoreCornerShape(32.dp),
        ) else androidx.compose.material3.Shapes() }
        MaterialTheme(colorScheme = scheme, typography=typography, shapes=shapes, content = content)
    }
}
