package com.boolzzz.osmecho.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// LingQ-inspired semantic word status colors
val WordNewBgLight = Color(0xFFDEEDFF)
val WordNewTextLight = Color(0xFF0B5394)
val WordLearningBgLight = Color(0xFFFFEDB8)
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
    primary = Color(0xFF086B66),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDF4F0),
    onPrimaryContainer = Color(0xFF064E49),
    secondary = Color(0xFF37655F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDF4F0),
    onSecondaryContainer = Color(0xFF064E49),
    tertiary = Color(0xFF805701),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFEDB8),
    onTertiaryContainer = Color(0xFF513900),
    background = Color(0xFFF7F9F9),
    onBackground = Color(0xFF182523),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF182523),
    surfaceVariant = Color(0xFFECF2F1),
    onSurfaceVariant = Color(0xFF61716E),
    surfaceTint = Color(0xFF086B66),
    surfaceDim = Color(0xFFDCE5E3),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F9F9),
    surfaceContainer = Color(0xFFF2F6F5),
    surfaceContainerHigh = Color(0xFFECF2F1),
    surfaceContainerHighest = Color(0xFFE5EEEC),
    outline = Color(0xFF718380),
    outlineVariant = Color(0xFFE1E8E6),
    error = Color(0xFFB42318),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE4DF),
    onErrorContainer = Color(0xFF7C1612),
    inverseSurface = Color(0xFF203532),
    inverseOnSurface = Color(0xFFF7F9F9),
    inversePrimary = Color(0xFF85DCD0),
    scrim = Color(0xFF000000)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF83DCCE),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF124B45),
    onPrimaryContainer = Color(0xFFC4FAF1),
    secondary = Color(0xFFA4CEC5),
    onSecondary = Color(0xFF0B3833),
    secondaryContainer = Color(0xFF214A44),
    onSecondaryContainer = Color(0xFFC6F6EF),
    tertiary = Color(0xFFF2C66A),
    onTertiary = Color(0xFF442B00),
    tertiaryContainer = Color(0xFF503D14),
    onTertiaryContainer = Color(0xFFFFEDB8),
    background = Color(0xFF0D1615),
    onBackground = Color(0xFFE4EEEB),
    surface = Color(0xFF14211F),
    onSurface = Color(0xFFE4EEEB),
    surfaceVariant = Color(0xFF233532),
    onSurfaceVariant = Color(0xFFA6BBB6),
    surfaceTint = Color(0xFF83DCCE),
    surfaceDim = Color(0xFF0D1615),
    surfaceBright = Color(0xFF304340),
    surfaceContainerLowest = Color(0xFF0A1211),
    surfaceContainerLow = Color(0xFF14211F),
    surfaceContainer = Color(0xFF192825),
    surfaceContainerHigh = Color(0xFF20322F),
    surfaceContainerHighest = Color(0xFF293D39),
    outline = Color(0xFF829993),
    outlineVariant = Color(0xFF304541),
    error = Color(0xFFFFB4A9),
    onError = Color(0xFF690D08),
    errorContainer = Color(0xFF751C17),
    onErrorContainer = Color(0xFFFFE4DF),
    inverseSurface = Color(0xFFE0EDEA),
    inverseOnSurface = Color(0xFF162522),
    inversePrimary = Color(0xFF086B66),
    scrim = Color(0xFF000000)
)

private val ReadingType = Typography(
    headlineSmall = TextStyle(fontSize = 25.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun OsmechoTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = ReadingType, content = content)
}