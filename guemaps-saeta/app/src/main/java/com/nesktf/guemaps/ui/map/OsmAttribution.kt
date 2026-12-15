package com.nesktf.guemaps.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Atribución de OpenStreetMap, siempre visible sobre el mapa (la licencia de los datos del mapa la exige).
 * Al tocarla abre la página de copyright de OpenStreetMap en el navegador.
 */
@Composable
fun OsmAttribution(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
        shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
        modifier = modifier.clickable {
            try {
                uriHandler.openUri("https://www.openstreetmap.org/copyright")
            } catch (_: Exception) {
                // Sin navegador disponible: no pasa nada, la atribución sigue visible
            }
        }
    ) {
        Text(
            text = "© OpenStreetMap contributors",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
        )
    }
}
