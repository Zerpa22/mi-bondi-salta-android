package com.nesktf.guemaps.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = SaetaDarkPrimary,
    onPrimary = SaetaDarkOnPrimary,
    primaryContainer = SaetaDarkPrimaryContainer,
    onPrimaryContainer = SaetaDarkOnPrimaryContainer,
    secondary = SaetaDarkSecondary,
    onSecondary = SaetaDarkOnSecondary,
    secondaryContainer = SaetaDarkSecondaryContainer,
    onSecondaryContainer = SaetaDarkOnSecondaryContainer,
    tertiary = SaetaDarkTertiary,
    onTertiary = SaetaDarkOnTertiary,
    tertiaryContainer = SaetaDarkTertiaryContainer,
    onTertiaryContainer = SaetaDarkOnTertiaryContainer,
    background = SaetaDarkBackground,
    onBackground = SaetaDarkOnBackground,
    surface = SaetaDarkSurface,
    onSurface = SaetaDarkOnSurface,
    surfaceVariant = SaetaDarkSurfaceVariant,
    onSurfaceVariant = SaetaDarkOnSurfaceVariant,
    outline = SaetaDarkOutline,
    outlineVariant = SaetaDarkOutlineVariant,
    inverseSurface = SaetaDarkInverseSurface,
    inverseOnSurface = SaetaDarkInverseOnSurface,
    inversePrimary = SaetaDarkInversePrimary,
    surfaceBright = SaetaDarkSurfaceBright,
    surfaceDim = SaetaDarkSurfaceDim,
    surfaceContainerLowest = SaetaDarkSurfaceContainerLowest,
    surfaceContainerLow = SaetaDarkSurfaceContainerLow,
    surfaceContainer = SaetaDarkSurfaceContainer,
    surfaceContainerHigh = SaetaDarkSurfaceContainerHigh,
    surfaceContainerHighest = SaetaDarkSurfaceContainerHighest
)

private val LightColorScheme = lightColorScheme(
    primary = SaetaLightPrimary,
    onPrimary = SaetaLightOnPrimary,
    primaryContainer = SaetaLightPrimaryContainer,
    onPrimaryContainer = SaetaLightOnPrimaryContainer,
    secondary = SaetaLightSecondary,
    onSecondary = SaetaLightOnSecondary,
    secondaryContainer = SaetaLightSecondaryContainer,
    onSecondaryContainer = SaetaLightOnSecondaryContainer,
    tertiary = SaetaLightTertiary,
    onTertiary = SaetaLightOnTertiary,
    tertiaryContainer = SaetaLightTertiaryContainer,
    onTertiaryContainer = SaetaLightOnTertiaryContainer,
    background = SaetaLightBackground,
    onBackground = SaetaLightOnBackground,
    surface = SaetaLightSurface,
    onSurface = SaetaLightOnSurface,
    surfaceVariant = SaetaLightSurfaceVariant,
    onSurfaceVariant = SaetaLightOnSurfaceVariant,
    outline = SaetaLightOutline,
    outlineVariant = SaetaLightOutlineVariant,
    inverseSurface = SaetaLightInverseSurface,
    inverseOnSurface = SaetaLightInverseOnSurface,
    inversePrimary = SaetaLightInversePrimary,
    surfaceBright = SaetaLightSurfaceBright,
    surfaceDim = SaetaLightSurfaceDim,
    surfaceContainerLowest = SaetaLightSurfaceContainerLowest,
    surfaceContainerLow = SaetaLightSurfaceContainerLow,
    surfaceContainer = SaetaLightSurfaceContainer,
    surfaceContainerHigh = SaetaLightSurfaceContainerHigh,
    surfaceContainerHighest = SaetaLightSurfaceContainerHighest
)

@Composable
fun GüemapsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Color dinámico (Android 12+) desactivado por defecto: la identidad visual SAETA es fija.
    // Para volver al comportamiento original basta con poner `true`.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}