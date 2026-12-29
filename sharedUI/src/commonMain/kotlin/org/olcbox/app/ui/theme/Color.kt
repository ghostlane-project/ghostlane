package org.olcbox.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// ProofKit Cypherpunk palette (site tokens → M3 roles). Dark is the brand's own
// look and what everyone has until they choose; the light one below is the same
// app on a pale ground. ContrastTest holds both.
internal val OlcboxDarkColorScheme = darkColorScheme(
    primary = Color(0xFF6675FF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1A1E3D),
    onPrimaryContainer = Color(0xFF8190FF),
    inversePrimary = Color(0xFF6675FF),
    secondary = Color(0xFF969EB4),
    onSecondary = Color(0xFF07080D),
    secondaryContainer = Color(0xFF161822),
    onSecondaryContainer = Color(0xFFE8ECF2),
    tertiary = Color(0xFFB5F23D),
    onTertiary = Color(0xFF0C1300),
    tertiaryContainer = Color(0xFF232B10),
    onTertiaryContainer = Color(0xFFB5F23D),
    background = Color(0xFF07080D),
    onBackground = Color(0xFFE8ECF2),
    surface = Color(0xFF07080D),
    onSurface = Color(0xFFE8ECF2),
    surfaceVariant = Color(0xFF161822),
    onSurfaceVariant = Color(0xFF969EB4),
    surfaceContainerLowest = Color(0xFF05060A),
    surfaceContainerLow = Color(0xFF0A0C14),
    surfaceContainer = Color(0xFF0F1117),
    surfaceContainerHigh = Color(0xFF161822),
    surfaceContainerHighest = Color(0xFF1D2030),
    inverseSurface = Color(0xFFE8ECF2),
    inverseOnSurface = Color(0xFF07080D),
    outline = Color(0xFF2A2D42),
    outlineVariant = Color(0xFF1E2030),
    error = Color(0xFFF43F5E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFF3D141C),
    onErrorContainer = Color(0xFFFF9FB0),
    scrim = Color(0xFF000000)
)

internal val OlcboxLightColorScheme = lightColorScheme(
    primary = Color(0xFF4A57E0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3E6FF),
    onPrimaryContainer = Color(0xFF2F3BB8),
    inversePrimary = Color(0xFF8190FF),
    secondary = Color(0xFF4A5166),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAEDF4),
    onSecondaryContainer = Color(0xFF12141C),
    tertiary = Color(0xFFB5F23D),
    onTertiary = Color(0xFF0C1300),
    tertiaryContainer = Color(0xFFE6F7C2),
    onTertiaryContainer = Color(0xFF2F4B00),
    background = Color(0xFFF4F5F9),
    onBackground = Color(0xFF12141C),
    surface = Color(0xFFF4F5F9),
    onSurface = Color(0xFF12141C),
    surfaceVariant = Color(0xFFEAEDF4),
    onSurfaceVariant = Color(0xFF4A5166),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE6E9F1),
    inverseSurface = Color(0xFF12141C),
    inverseOnSurface = Color(0xFFF4F5F9),
    outline = Color(0xFFC3C9D9),
    outlineVariant = Color(0xFFDCE0EA),
    error = Color(0xFFC21D3D),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE0E5),
    onErrorContainer = Color(0xFF8A0F27),
    scrim = Color(0xFF000000)
)

internal fun lookColorScheme(dark: Boolean): ColorScheme = if (dark) OlcboxDarkColorScheme else OlcboxLightColorScheme
