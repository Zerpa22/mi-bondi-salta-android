package com.nesktf.guemaps.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nesktf.guemaps.R
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.FlatBusLine

/**
 * Hoja inferior de selección de líneas: buscador de líneas y paradas, modos Activas / Ajustes / Todas
 * y la lista de categorías con sus subgrupos y líneas.
 *
 * Extraída de `MapScreen` (Etapa 3.0): la lógica sigue en `MapViewModel` y el estado en `MapUiState`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinePickerSheet(
    state: MapUiState,
    viewModel: MapViewModel,
    sheetState: SheetState,
    noOverscrollConnection: NestedScrollConnection,
    mapActions: MapActions
) {
    // Categorías que el usuario expandió o contrajo a mano. Mientras sea null se usa la expansión por
    // defecto (categorías con líneas elegidas; si no hay, la primera). Se reinicia al abrir la hoja.
    var userExpandedCategories by remember { mutableStateOf<Set<String>?>(null) }

    ModalBottomSheet(
        onDismissRequest = { viewModel.setLinePickerOpen(false) },
        sheetState = sheetState,
        modifier = Modifier.imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.line_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = if (state.selectedLines.size >= MapViewModel.MAX_SELECTED_LINES) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.line_picker_selected_count, state.selectedLines.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (state.selectedLines.size >= MapViewModel.MAX_SELECTED_LINES) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (state.errorMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = state.errorMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Search field
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = { Text(stringResource(R.string.map_search_placeholder)) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )

            if (state.isSyncingStops && state.syncProgressText != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.syncProgressText ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            if (state.isLoadingGroups) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (state.errorMessage != null && state.flatLines.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = state.errorMessage ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(onClick = { viewModel.loadBusGroups(forceNetwork = true) }) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            } else if (state.searchQuery.isNotBlank()) {
                if (state.filteredLines.isEmpty() && state.filteredStops.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.line_picker_empty_search, state.searchQuery),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .nestedScroll(noOverscrollConnection),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.filteredLines.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.line_picker_search_lines, state.filteredLines.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                            items(state.filteredLines) { line ->
                                val isSelected = state.selectedLines.any { it.codLinea == line.codLinea }
                                val colorHex = state.activeLines[line.codLinea]?.colorHex
                                BusLineItem(
                                    line = line,
                                    isSelected = isSelected,
                                    assignedColorHex = colorHex,
                                    onClick = { viewModel.toggleLineSelection(line) }
                                )
                            }
                        }

                        if (state.filteredStops.isNotEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.line_picker_search_stops, state.filteredStops.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                )
                            }
                            items(state.filteredStops) { (stop, line) ->
                                BusStopItem(
                                    stop = stop,
                                    line = line,
                                    onClick = {
                                        viewModel.addBusLineFromStop(stop)
                                        viewModel.setLinePickerOpen(false)
                                        mapActions.animateToLocation(stop.latitude, stop.longitude, 17.5)
                                    }
                                )
                            }
                        }
                    }
                }
            } else {
                // Modos del selector: Activas y Todas. Las categorías ya no son chips: son acordeones (abajo).
                val allCategories = state.categories
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    item {
                        FilterChip(
                            selected = state.selectedCategory == "ACTIVAS",
                            onClick = {
                                viewModel.selectCategory(
                                    if (state.selectedCategory == "ACTIVAS") null else "ACTIVAS"
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.DirectionsBus,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(stringResource(R.string.line_picker_tab_active, state.selectedLines.size)) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedCategory == null,
                            onClick = { viewModel.selectCategory(null) },
                            label = { Text(stringResource(R.string.line_picker_tab_all)) }
                        )
                    }
                }

                if (state.selectedCategory == "ACTIVAS") {
                    // Active Lines Tab: show active lines, ability to remove them, button to clear all
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.clearAllLines() },
                                enabled = state.selectedLines.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.action_clear), color = MaterialTheme.colorScheme.error)
                            }
                        }

                        if (state.selectedLines.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.line_picker_empty_active_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .nestedScroll(noOverscrollConnection),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(state.selectedLines, key = { "active_${it.codLinea}" }) { line ->
                                    val colorHex = state.activeLines[line.codLinea]?.colorHex ?: "#E50806"
                                    val lineAccentColor = try {
                                        Color(android.graphics.Color.parseColor(colorHex))
                                    } catch (_: Exception) {
                                        MaterialTheme.colorScheme.primary
                                    }
                                    Surface(
                                        color = lineAccentColor.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.5.dp, lineAccentColor),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(lineAccentColor)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = line.descripcion,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "${line.groupPath} • Línea ${line.codLinea}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.removeLine(line.codLinea) },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.map_remove_line),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Categorías como acordeones (URBANO, METROPOLITANO, TRONCALES...), cada una con sus
                    // subgrupos (Corredor 1, 2...) y líneas. Salen de los datos de la API, no se escriben a mano.
                    val expandedCategories = userExpandedCategories
                        ?: defaultExpandedCategoryNames(allCategories, state.selectedLines)

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .nestedScroll(noOverscrollConnection),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        allCategories.forEach { category ->
                            val isCategoryExpanded = expandedCategories.contains(category.name)

                            item(key = "category_${category.name}") {
                                SubgroupSectionHeader(
                                    title = category.name,
                                    count = categoryLineCount(category),
                                    isExpanded = isCategoryExpanded,
                                    onToggle = {
                                        userExpandedCategories = toggledNames(expandedCategories, category.name)
                                    }
                                )
                            }

                            if (isCategoryExpanded) {
                                // Líneas directas de la categoría (p. ej. TRONCALES)
                                items(category.directLines, key = { "dir_${category.name}_${it.codLinea}" }) { entry ->
                                    val flatLine = FlatBusLine(
                                        groupPath = category.name,
                                        codLinea = entry.codLinea,
                                        descripcion = entry.descripcion
                                    )
                                    val isSelected = state.selectedLines.any { it.codLinea == flatLine.codLinea }
                                    val colorHex = state.activeLines[flatLine.codLinea]?.colorHex
                                    BusLineItem(
                                        line = flatLine,
                                        isSelected = isSelected,
                                        assignedColorHex = colorHex,
                                        onClick = { viewModel.toggleLineSelection(flatLine) },
                                        modifier = Modifier.padding(start = 12.dp)
                                    )
                                }

                                // Subgrupos de la categoría (p. ej. Corredor 1, Corredor 2...)
                                category.subgroups.forEach { subgroup ->
                                    val subKey = "${category.name}::${subgroup.subgroupName}"
                                    val isExpanded = state.expandedSubgroups.contains(subKey)

                                    item(key = "header_$subKey") {
                                        SubgroupSectionHeader(
                                            title = subgroup.subgroupName,
                                            count = subgroup.lines.size,
                                            isExpanded = isExpanded,
                                            onToggle = { viewModel.toggleSubgroupExpanded(subKey) },
                                            modifier = Modifier.padding(start = 12.dp)
                                        )
                                    }

                                    if (isExpanded) {
                                        items(subgroup.lines, key = { "line_${subKey}_${it.codLinea}" }) { entry ->
                                            val flatLine = FlatBusLine(
                                                groupPath = "${category.name} > ${subgroup.subgroupName}",
                                                codLinea = entry.codLinea,
                                                descripcion = entry.descripcion
                                            )
                                            val isSelected = state.selectedLines.any { it.codLinea == flatLine.codLinea }
                                            val colorHex = state.activeLines[flatLine.codLinea]?.colorHex
                                            BusLineItem(
                                                line = flatLine,
                                                isSelected = isSelected,
                                                assignedColorHex = colorHex,
                                                onClick = { viewModel.toggleLineSelection(flatLine) },
                                                modifier = Modifier.padding(start = 24.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubgroupSectionHeader(
    title: String,
    count: Int,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Estilo de la app oficial SAETA: tarjeta blanca con sombra suave y flecha naranja rellena
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 3.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable { onToggle() }
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.line_picker_lines_count, count),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (isExpanded) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                contentDescription = if (isExpanded) stringResource(R.string.line_picker_action_collapse) else stringResource(R.string.line_picker_action_expand),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
        }
    }
}

@Composable
fun BusLineItem(
    line: FlatBusLine,
    isSelected: Boolean,
    assignedColorHex: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lineAccentColor = if (assignedColorHex != null) {
        try {
            Color(android.graphics.Color.parseColor(assignedColorHex))
        } catch (_: Exception) {
            MaterialTheme.colorScheme.primary
        }
    } else {
        MaterialTheme.colorScheme.primary
    }

    Surface(
        color = if (isSelected) lineAccentColor.copy(alpha = 0.12f) else Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        border = if (isSelected) BorderStroke(1.5.dp, lineAccentColor) else null,
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Column {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) lineAccentColor else Color.Transparent
                    ),
                contentAlignment = Alignment.Center
            ) {
                // Pin naranja como en la lista de líneas de la app oficial; tilde con el color de la línea al seleccionar
                Icon(
                    imageVector = if (isSelected) Icons.Default.Check else Icons.Default.Place,
                    contentDescription = null,
                    tint = if (isSelected) Color.White else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(if (isSelected) 18.dp else 26.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = line.descripcion,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .basicMarquee()
                    )
                    if (isSelected && assignedColorHex != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(lineAccentColor)
                        )
                    }
                }
                Text(
                    text = "${line.groupPath} • Línea ${line.codLinea}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!isSelected) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 62.dp, end = 14.dp),
                thickness = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant
            )
        }
        }
    }
}

@Composable
fun BusStopItem(
    stop: BusStopRecord,
    line: FlatBusLine?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Column {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Place,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stop.stopName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee()
                )
                Text(
                    text = line?.descripcion ?: "Línea ${stop.lineId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee()
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 62.dp, end = 14.dp),
            thickness = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        }
    }
}
