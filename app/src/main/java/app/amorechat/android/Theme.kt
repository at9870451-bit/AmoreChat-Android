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
    primary = Color(0xFF7AA6FC), onPrimary = Color(0xFF09245A),
    primaryContainer = Color(0xFF213357), onPrimaryContainer = Color(0xFFB5CEFF),
    background = Color(0xFF0F0F0F), onBackground = Color(0xFFF0F0F0),
    surface = Color(0xFF0F0F0F), onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF272727), onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceContainer = Color(0xFF272727), surfaceContainerLow = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF333333), outline = Color(0xFF424242),
    outlineVariant = Color(0xFF303030), error = Color(0xFFFFB4AB),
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
