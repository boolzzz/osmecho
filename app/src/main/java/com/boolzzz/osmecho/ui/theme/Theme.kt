package com.boolzzz.osmecho.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// LingQ-inspired semantic word status colors
val WordNewBgLight = Color(0xFFDCEEFF)
val WordNewTextLight = Color(0xFF0B5394)
val WordLearningBgLight = Color(0xFFFFF0C2)
val WordLearningTextLight = Color(0xFF8C5A00)
val WordKnownBgLight = Color(0xFFDDF5E8)
val WordKnownTextLight = Color(0xFF146C43)

val WordNewBgDark = Color(0xFF1B3A5C)
val WordNewTextDark = Color(0xFF8CC8FF)
val WordLearningBgDark = Color(0xFF4F3B12)
val WordLearningTextDark = Color(0xFFFFD670)
val WordKnownBgDark = Color(0xFF163D2B)
val WordKnownTextDark = Color(0xFF7BE0AD)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F4C5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBF2),
    onPrimaryContainer = Color(0xFF062C36),
    secondary = Color(0xFF2A9D8F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD4F3EE),
    onSecondaryContainer = Color(0xFF0A3D37),
    tertiary = Color(0xFFE76F51),
    background = Color(0xFFF6F8FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFE9EFF3),
    onBackground = Color(0xFF132026),
    onSurface = Color(0xFF132026),
    onSurfaceVariant = Color(0xFF4D606B)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF64DFDF),
    onPrimary = Color(0xFF052A33),
    primaryContainer = Color(0xFF124654),
    onPrimaryContainer = Color(0xFFCDEBF2),
    secondary = Color(0xFF56CFE1),
    onSecondary = Color(0xFF052A33),
    secondaryContainer = Color(0xFF16424A),
    onSecondaryContainer = Color(0xFFD4F3EE),
    tertiary = Color(0xFFF4A261),
    background = Color(0xFF0E1418),
    surface = Color(0xFF151E24),
    surfaceVariant = Color(0xFF202C34),
    onBackground = Color(0xFFE8F1F5),
    onSurface = Color(0xFFE8F1F5),
    onSurfaceVariant = Color(0xFF9EB0BA)
)

@Composable
fun OsmechoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
