package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.model.ThemePreference

private val DarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color(0xFF042030),
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = OnCyanContainer,
    secondary = PhosphorEmerald,
    onSecondary = Color(0xFF02261C),
    secondaryContainer = DeepEmeraldContainer,
    onSecondaryContainer = OnEmeraldContainer,
    tertiary = SignalAmber,
    onTertiary = Color(0xFF2B1B02),
    tertiaryContainer = DeepAmberContainer,
    onTertiaryContainer = OnAmberContainer,
    error = CoralError,
    onError = Color(0xFF32080B),
    errorContainer = DeepErrorContainer,
    onErrorContainer = OnErrorContainer,
    background = ObsidianBackground,
    onBackground = SlateTextPrimary,
    surface = ObsidianSurface,
    onSurface = SlateTextPrimary,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = ObsidianSurfaceLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceVariant,
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF1E293B)
)

internal val AmoledColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color(0xFF042030),
    primaryContainer = DeepCyanContainer,
    onPrimaryContainer = OnCyanContainer,
    secondary = PhosphorEmerald,
    onSecondary = Color(0xFF02261C),
    secondaryContainer = DeepEmeraldContainer,
    onSecondaryContainer = OnEmeraldContainer,
    tertiary = SignalAmber,
    onTertiary = Color(0xFF2B1B02),
    tertiaryContainer = DeepAmberContainer,
    onTertiaryContainer = OnAmberContainer,
    error = CoralError,
    onError = Color(0xFF32080B),
    errorContainer = DeepErrorContainer,
    onErrorContainer = OnErrorContainer,
    background = AmoledBackground,
    onBackground = AmoledOnSurface,
    surface = AmoledSurface,
    onSurface = AmoledOnSurface,
    surfaceVariant = AmoledSurfaceVariant,
    onSurfaceVariant = AmoledOnSurfaceVariant,
    surfaceContainerLowest = AmoledBackground,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurfaceContainer,
    surfaceContainerHigh = AmoledSurfaceHigh,
    surfaceContainerHighest = AmoledSurfaceVariant,
    outline = AmoledOutline,
    outlineVariant = AmoledOutlineVariant
)

private val LightColorScheme = lightColorScheme(
    primary = LightCyanPrimary,
    onPrimary = Color.White,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = LightOnCyanContainer,
    secondary = LightEmeraldSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightEmeraldContainer,
    onSecondaryContainer = LightOnEmeraldContainer,
    tertiary = LightAmberTertiary,
    onTertiary = Color.White,
    tertiaryContainer = LightAmberContainer,
    onTertiaryContainer = LightOnAmberContainer,
    error = LightError,
    onError = Color.White,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer,
    background = DaylightBackground,
    onBackground = DaylightTextPrimary,
    surface = DaylightSurface,
    onSurface = DaylightTextPrimary,
    surfaceVariant = DaylightSurfaceVariant,
    onSurfaceVariant = DaylightTextSecondary,
    surfaceContainerLowest = DaylightSurface,
    surfaceContainerLow = DaylightSurfaceLow,
    surfaceContainer = DaylightSurfaceContainer,
    surfaceContainerHigh = DaylightSurfaceHigh,
    surfaceContainerHighest = DaylightSurfaceVariant,
    outline = DaylightOutline,
    outlineVariant = Color(0xFFE2E8F0)
)

internal fun ColorScheme.asPitchBlackAmoled(): ColorScheme = copy(
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF080A0E),
    surfaceContainerHigh = Color(0xFF10141C),
    surfaceContainerHighest = Color(0xFF181D27),
    surfaceVariant = Color(0xFF141821),
    onSurfaceVariant = Color(0xFFC2CDDC),
    outline = Color(0xFF3A4454),
    outlineVariant = Color(0xFF232C3A)
)

val HzPulseShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun HzPulseTheme(
    themePreference: ThemePreference = ThemePreference.SYSTEM,
    useDynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themePreference) {
        ThemePreference.DARK, ThemePreference.AMOLED -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> systemDark
    }
    val isAmoled = themePreference == ThemePreference.AMOLED
    val context = LocalContext.current
    val supportsDynamic = useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val colorScheme = remember(context, supportsDynamic, isDark, isAmoled) {
        when {
            supportsDynamic && isAmoled -> dynamicDarkColorScheme(context).asPitchBlackAmoled()
            supportsDynamic && isDark -> dynamicDarkColorScheme(context)
            supportsDynamic && !isDark -> dynamicLightColorScheme(context)
            isAmoled -> AmoledColorScheme
            isDark -> DarkColorScheme
            else -> LightColorScheme
        }
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        val bgArgb = colorScheme.background.toArgb()
        LaunchedEffect(view, isDark, bgArgb) {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                window.decorView.setBackgroundColor(bgArgb)
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !isDark
                insetsController.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = HzPulseTypography,
        shapes = HzPulseShapes,
        content = content
    )
}
