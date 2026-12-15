package com.nesktf.guemaps.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Mantiene blancos los íconos de la barra de estado mientras este composable esté en pantalla.
 *
 * Hace falta porque la barra superior SAETA es azul tanto en modo claro como oscuro, y el tema pone
 * íconos oscuros en modo claro (pensados para pantallas sin barra azul, como la de carga).
 * Al salir de la composición se restaura el valor que corresponde al tema.
 */
@Composable
fun WhiteStatusBarIcons() {
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme()
    if (!view.isInEditMode) {
        DisposableEffect(view, darkTheme) {
            val window = (view.context as? Activity)?.window
            if (window == null) {
                onDispose { }
            } else {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = false
                onDispose {
                    controller.isAppearanceLightStatusBars = !darkTheme
                }
            }
        }
    }
}
