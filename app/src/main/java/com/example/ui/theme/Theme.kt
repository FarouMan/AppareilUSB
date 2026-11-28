package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val AbxDarkColorScheme = darkColorScheme(
    primary = AbxCyanPrimary,
    onPrimary = AbxOnCyanPrimary,
    primaryContainer = AbxCyanContainer,
    onPrimaryContainer = AbxOnCyanContainer,
    secondary = AbxEmeraldSecondary,
    onSecondary = AbxOnEmeraldSecondary,
    secondaryContainer = AbxEmeraldContainer,
    onSecondaryContainer = AbxOnEmeraldContainer,
    tertiary = AbxCobaltTertiary,
    onTertiary = AbxOnCobaltTertiary,
    tertiaryContainer = AbxCobaltContainer,
    onTertiaryContainer = AbxOnCobaltContainer,
    error = AbxErrorDark,
    background = AbxObsidianBg,
    surface = AbxObsidianSurface,
    surfaceVariant = AbxObsidianSurfaceVariant,
    onSurface = AbxOnSurfaceDark,
    onSurfaceVariant = AbxOnSurfaceVariantDark
)

private val AbxLightColorScheme = lightColorScheme(
    primary = AbxCyanLight,
    onPrimary = AbxOnCyanLight,
    primaryContainer = AbxCyanContainerLight,
    onPrimaryContainer = AbxOnCyanContainerLight,
    secondary = AbxEmeraldLight,
    onSecondary = AbxOnEmeraldLight,
    secondaryContainer = AbxEmeraldContainerLight,
    onSecondaryContainer = AbxOnEmeraldContainerLight,
    tertiary = AbxCobaltLight,
    onTertiary = AbxOnCobaltLight,
    tertiaryContainer = AbxCobaltContainerLight,
    onTertiaryContainer = AbxOnCobaltContainerLight,
    error = AbxErrorLight,
    background = AbxBgLight,
    surface = AbxSurfaceLight,
    surfaceVariant = AbxSurfaceVariantLight,
    onSurface = AbxOnSurfaceLight,
    onSurfaceVariant = AbxOnSurfaceVariantLight
)

val AbxShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AbxTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> AbxDarkColorScheme
        else -> AbxLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AbxShapes,
        content = content
    )
}

@Composable
fun KernPulseTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) = AbxTheme(darkTheme = darkTheme, dynamicColor = dynamicColor, content = content)
