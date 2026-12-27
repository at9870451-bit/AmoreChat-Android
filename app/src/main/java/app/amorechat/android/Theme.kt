package app.amorechat.android

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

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
    background = Color(0xFF000000), onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF1A1A1A), onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF242424), onSurfaceVariant = Color(0xFF9B9B9B),
    surfaceContainer = Color(0xFF1A1A1A), surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainerHigh = Color(0xFF242424), outline = Color(0xFF2E2E2E),
    outlineVariant = Color(0xFF242424), error = Color(0xFFFFB4AB),
)

/** Theme tokens override the stock palette; absent fields keep the original colours.
 *  Pure function of (theme, dark) so callers can remember() the scheme: a new
 *  ColorScheme identity on every recomposition would invalidate the whole tree. */
private fun paletteFor(t: ThemeConfig, dark: Boolean): androidx.compose.material3.ColorScheme {
    fun c(hex: String?, fallback: Color) = parseThemeColor(hex) ?: fallback
    if (AmorePink.isActive(t)) {
        // 蜜桃云朵 is a light theme by design: never follow system dark mode,
        // which would paint dark surfaces under the pink gradient. JSON fields
        // still win where present; containers/tints come from the pink tokens.
        // primary drives switches, sliders, radios and links (tint #FF5C9A).
        return LightPalette.copy(
            primary = c(t.accent, AmorePink.primary), onPrimary = Color.White,
            primaryContainer = Color(0xFFFFE0EE), onPrimaryContainer = AmorePink.text,
            secondary = AmorePink.iconPurple, onSecondary = AmorePink.text,
            secondaryContainer = Color(0xFFEDE9FE), onSecondaryContainer = AmorePink.text,
            tertiary = AmorePink.iconBlue, onTertiary = Color.White,
            tertiaryContainer = Color(0xFFDCEBFF), onTertiaryContainer = Color(0xFF4A6FE3),
            background = c(t.background, AmorePink.sheetBackground),
            onBackground = t.typography.color("fg", AmorePink.text),
            surface = c(t.cardBg, AmorePink.card),
            onSurface = t.typography.color("fg", AmorePink.text),
            surfaceVariant = Color(0xFFFFE3EF),
            onSurfaceVariant = t.typography.color("muted", AmorePink.muted),
            surfaceContainer = c(t.cardBg, AmorePink.card),
            surfaceContainerLow = AmorePink.sheetBackground,
            surfaceContainerHigh = Color(0xFFFFE3EF),
            outline = c(t.divider, AmorePink.dash),
            outlineVariant = Color(0xFFFFD3E4),
        )
    }
    if (AmoreYujie.isActive(t)) {
        // 御姐 · 玫瑰夜幕强制深色：深酒红/墨紫底、奶白字、金虚线。
        // primary 取金色，开关/滑杆/单选默认 tint 即金；酒红作 secondary 与
        // JSON buttons.primaryBg（accent），选中态/发送键走酒红。
        return DarkPalette.copy(
            primary = AmoreYujie.gold, onPrimary = Color(0xFF2A1408),
            primaryContainer = Color(0xFF4A1E33), onPrimaryContainer = AmoreYujie.text,
            secondary = c(t.accent, AmoreYujie.primary), onSecondary = AmoreYujie.text,
            secondaryContainer = Color(0xFF4B2A5A), onSecondaryContainer = AmoreYujie.text,
            tertiary = AmoreYujie.iconPurple, onTertiary = AmoreYujie.text,
            tertiaryContainer = Color(0xFF2E2140), onTertiaryContainer = AmoreYujie.text,
            background = c(t.background, AmoreYujie.sheetBackground),
            onBackground = t.typography.color("fg", AmoreYujie.text),
            surface = c(t.cardBg, AmoreYujie.card),
            onSurface = t.typography.color("fg", AmoreYujie.text),
            surfaceVariant = Color(0xFF3A1A2E),
            onSurfaceVariant = t.typography.color("muted", AmoreYujie.muted),
            surfaceContainer = c(t.cardBg, AmoreYujie.card),
            surfaceContainerLow = AmoreYujie.sheetBackground,
            surfaceContainerHigh = Color(0xFF3A1A2E),
            outline = c(t.divider, AmoreYujie.dash),
            outlineVariant = Color(0xFF5A3A2E),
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
    val mode = theme.appearanceMode(preferences.appearance)
    // Read Configuration on every composition so system mode follows uiMode changes.
    // 蜜桃云朵强制浅色、御姐 · 玫瑰夜幕强制深色，都不跟随系统/外观偏好。
    val dark = AmoreYujie.isActive(theme) ||
        (!AmorePink.isActive(theme) && appearanceIsDark(mode, isSystemInDarkTheme()))
    val density = LocalDensity.current
    // The app preference multiplies, rather than replaces, Android's accessibility size.
    CompositionLocalProvider(LocalDensity provides Density(
        density.density, density.fontScale * (if(o.enabled&&o.b("use_custom_font"))o.f("font_scale",1f).coerceIn(.8f,1.5f) else preferences.fontScale.coerceIn(0.85f, 1.5f)),
    )) {
        val context=androidx.compose.ui.platform.LocalContext.current
        val typeface=androidx.compose.runtime.remember(o,context) { operitTypeface(context,o) }
        val family=typeface?.let { androidx.compose.ui.text.font.FontFamily(it) }
        val scheme=remember(theme,dark) { paletteFor(theme,dark) }
        val typography=remember(family) { val base=androidx.compose.material3.Typography(); if(family==null)base else base.copy(
            displayLarge=base.displayLarge.copy(fontFamily=family),displayMedium=base.displayMedium.copy(fontFamily=family),
            displaySmall=base.displaySmall.copy(fontFamily=family),headlineLarge=base.headlineLarge.copy(fontFamily=family),
            headlineMedium=base.headlineMedium.copy(fontFamily=family),headlineSmall=base.headlineSmall.copy(fontFamily=family),
            bodyLarge=base.bodyLarge.copy(fontFamily=family),bodyMedium=base.bodyMedium.copy(fontFamily=family),
            bodySmall=base.bodySmall.copy(fontFamily=family),titleLarge=base.titleLarge.copy(fontFamily=family),
            titleMedium=base.titleMedium.copy(fontFamily=family),titleSmall=base.titleSmall.copy(fontFamily=family),
            labelLarge=base.labelLarge.copy(fontFamily=family),labelMedium=base.labelMedium.copy(fontFamily=family),labelSmall=base.labelSmall.copy(fontFamily=family)) }
        // 蜜桃云朵弹窗/菜单圆角：DropdownMenu 用 extraSmall、AlertDialog 用
        // large，粉主题时统一大圆角，不再是纯白直角矩形。
        val shapes=if(AmorePink.isActive(theme) || AmoreYujie.isActive(theme)) androidx.compose.material3.Shapes(
            extraSmall=androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            small=androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            medium=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            large=androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            extraLarge=androidx.compose.foundation.shape.RoundedCornerShape(32.dp),
        ) else androidx.compose.material3.Shapes()
        MaterialTheme(colorScheme = scheme, typography=typography, shapes=shapes, content = content)
    }
}
