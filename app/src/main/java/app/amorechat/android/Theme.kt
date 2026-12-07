package app.amorechat.android

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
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

/** Theme tokens override the stock palette; absent fields keep the original colours. */
@Composable
private fun basePalette(dark: Boolean): androidx.compose.material3.ColorScheme {
    val base = if (dark) DarkPalette else LightPalette
    val t = ThemeManager.config
    if (t.isDefault) return base
    fun c(hex: String?, fallback: Color) = parseThemeColor(hex) ?: fallback
    return base.copy(
        primary = c(t.accent, base.primary),
        onPrimary = t.buttons.color("primaryFg", base.onPrimary),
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
    val dark = when (preferences.appearance) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val density = LocalDensity.current
    // The app preference multiplies, rather than replaces, Android's accessibility size.
    CompositionLocalProvider(LocalDensity provides Density(
        density.density, density.fontScale * preferences.fontScale.coerceIn(0.85f, 1.5f),
    )) {
        MaterialTheme(colorScheme = basePalette(dark), content = content)
    }
}
