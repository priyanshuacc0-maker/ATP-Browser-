package com.horizon.browser.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Monochrome-refined palette with a crisp emerald accent reserved strictly for
 * live data-savings indicators and active low-bandwidth optimization badges.
 */
object HorizonColors {
    // Accent emerald (light & dark tuned for WCAG AA contrast)
    val EmeraldLight = Color(0xFF047857)
    val EmeraldLightContainer = Color(0xFFD1FAE5)
    val EmeraldLightOnContainer = Color(0xFF064E3B)

    val EmeraldDark = Color(0xFF34D399)
    val EmeraldDarkContainer = Color(0xFF064E3B)
    val EmeraldDarkOnContainer = Color(0xFFA7F3D0)

    // Light monochrome surfaces
    val LightBackground = Color(0xFFFAFAFA)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceVariant = Color(0xFFF2F2F2)
    val LightSurfaceContainerLow = Color(0xFFF5F5F5)
    val LightSurfaceContainer = Color(0xFFEEEEEE)
    val LightSurfaceContainerHigh = Color(0xFFE6E6E6)
    val LightOnSurface = Color(0xFF111111)
    val LightOnSurfaceVariant = Color(0xFF555555)
    val LightOutline = Color(0xFFD4D4D4)
    val LightOutlineVariant = Color(0xFFE5E5E5)

    // Dark monochrome surfaces (true OLED-leaning charcoal)
    val DarkBackground = Color(0xFF0A0A0A)
    val DarkSurface = Color(0xFF111111)
    val DarkSurfaceVariant = Color(0xFF1C1C1C)
    val DarkSurfaceContainerLow = Color(0xFF161616)
    val DarkSurfaceContainer = Color(0xFF1F1F1F)
    val DarkSurfaceContainerHigh = Color(0xFF292929)
    val DarkOnSurface = Color(0xFFF5F5F5)
    val DarkOnSurfaceVariant = Color(0xFFA3A3A3)
    val DarkOutline = Color(0xFF3A3A3A)
    val DarkOutlineVariant = Color(0xFF262626)

    // Status neutrals
    val AmberLight = Color(0xFFB45309)
    val AmberDark = Color(0xFFFBBF24)
    val ErrorLight = Color(0xFFB91C1C)
    val ErrorDark = Color(0xFFF87171)
}

data class HorizonExtendedColors(
    val savingsAccent: Color,
    val savingsContainer: Color,
    val onSavingsContainer: Color,
    val warningAccent: Color,
    val hairline: Color,
    val isDark: Boolean,
)

private val LightExtendedColors = HorizonExtendedColors(
    savingsAccent = HorizonColors.EmeraldLight,
    savingsContainer = HorizonColors.EmeraldLightContainer,
    onSavingsContainer = HorizonColors.EmeraldLightOnContainer,
    warningAccent = HorizonColors.AmberLight,
    hairline = HorizonColors.LightOutlineVariant,
    isDark = false,
)

private val DarkExtendedColors = HorizonExtendedColors(
    savingsAccent = HorizonColors.EmeraldDark,
    savingsContainer = HorizonColors.EmeraldDarkContainer,
    onSavingsContainer = HorizonColors.EmeraldDarkOnContainer,
    warningAccent = HorizonColors.AmberDark,
    hairline = HorizonColors.DarkOutlineVariant,
    isDark = true,
)

val LocalHorizonColors = staticCompositionLocalOf { LightExtendedColors }

private val HorizonLightColorScheme = lightColorScheme(
    primary = HorizonColors.LightOnSurface,
    onPrimary = HorizonColors.LightSurface,
    primaryContainer = HorizonColors.LightSurfaceContainerHigh,
    onPrimaryContainer = HorizonColors.LightOnSurface,
    secondary = HorizonColors.EmeraldLight,
    onSecondary = Color.White,
    secondaryContainer = HorizonColors.EmeraldLightContainer,
    onSecondaryContainer = HorizonColors.EmeraldLightOnContainer,
    tertiary = HorizonColors.LightOnSurfaceVariant,
    onTertiary = HorizonColors.LightSurface,
    background = HorizonColors.LightBackground,
    onBackground = HorizonColors.LightOnSurface,
    surface = HorizonColors.LightSurface,
    onSurface = HorizonColors.LightOnSurface,
    surfaceVariant = HorizonColors.LightSurfaceVariant,
    onSurfaceVariant = HorizonColors.LightOnSurfaceVariant,
    surfaceContainerLowest = HorizonColors.LightSurface,
    surfaceContainerLow = HorizonColors.LightSurfaceContainerLow,
    surfaceContainer = HorizonColors.LightSurfaceContainer,
    surfaceContainerHigh = HorizonColors.LightSurfaceContainerHigh,
    surfaceContainerHighest = Color(0xFFDCDCDC),
    outline = HorizonColors.LightOutline,
    outlineVariant = HorizonColors.LightOutlineVariant,
    error = HorizonColors.ErrorLight,
    onError = Color.White,
)

private val HorizonDarkColorScheme = darkColorScheme(
    primary = HorizonColors.DarkOnSurface,
    onPrimary = HorizonColors.DarkBackground,
    primaryContainer = HorizonColors.DarkSurfaceContainerHigh,
    onPrimaryContainer = HorizonColors.DarkOnSurface,
    secondary = HorizonColors.EmeraldDark,
    onSecondary = HorizonColors.DarkBackground,
    secondaryContainer = HorizonColors.EmeraldDarkContainer,
    onSecondaryContainer = HorizonColors.EmeraldDarkOnContainer,
    tertiary = HorizonColors.DarkOnSurfaceVariant,
    onTertiary = HorizonColors.DarkBackground,
    background = HorizonColors.DarkBackground,
    onBackground = HorizonColors.DarkOnSurface,
    surface = HorizonColors.DarkSurface,
    onSurface = HorizonColors.DarkOnSurface,
    surfaceVariant = HorizonColors.DarkSurfaceVariant,
    onSurfaceVariant = HorizonColors.DarkOnSurfaceVariant,
    surfaceContainerLowest = HorizonColors.DarkBackground,
    surfaceContainerLow = HorizonColors.DarkSurfaceContainerLow,
    surfaceContainer = HorizonColors.DarkSurfaceContainer,
    surfaceContainerHigh = HorizonColors.DarkSurfaceContainerHigh,
    surfaceContainerHighest = Color(0xFF333333),
    outline = HorizonColors.DarkOutline,
    outlineVariant = HorizonColors.DarkOutlineVariant,
    error = HorizonColors.ErrorDark,
    onError = HorizonColors.DarkBackground,
)

private val HorizonTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-1.0).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.5).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.2.sp,
    ),
)

private val HorizonShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

object HorizonThemeTokens {
    val extended: HorizonExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalHorizonColors.current
}

@Composable
fun HorizonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) HorizonDarkColorScheme else HorizonLightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.Transparent.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.Transparent.toArgb()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalHorizonColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = HorizonTypography,
            shapes = HorizonShapes,
            content = content,
        )
    }
}
