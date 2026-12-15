package com.nesktf.guemaps.ui.map

import com.nesktf.guemaps.data.model.BusCategory
import com.nesktf.guemaps.data.model.FlatBusLine

/*
 * Lógica de los acordeones por categoría del selector de líneas (URBANO, METROPOLITANO, TRONCALES...).
 * Son funciones puras, sin Compose ni Android, para poder probarlas con tests unitarios.
 * Las categorías salen de los datos de la API (`BusGroupNode.extractCategories`): no se escriben a mano.
 */

/** Cantidad total de líneas de una categoría: las directas más las de todos sus subgrupos. */
fun categoryLineCount(category: BusCategory): Int =
    category.directLines.size + category.subgroups.sumOf { it.lines.size }

/** Indica si la categoría contiene la línea con ese código (directa o dentro de un subgrupo). */
fun categoryContainsLine(category: BusCategory, codLinea: String): Boolean =
    category.directLines.any { it.codLinea == codLinea } ||
        category.subgroups.any { subgroup -> subgroup.lines.any { it.codLinea == codLinea } }

/**
 * Categorías que se muestran expandidas mientras el usuario no toque ningún acordeón:
 * las que contienen alguna de las líneas seleccionadas y, si no hay ninguna, la primera categoría
 * (la app oficial abre URBANO al entrar).
 */
fun defaultExpandedCategoryNames(
    categories: List<BusCategory>,
    selectedLines: List<FlatBusLine>
): Set<String> {
    if (categories.isEmpty()) return emptySet()
    val withSelectedLines = categories.filter { category ->
        selectedLines.any { categoryContainsLine(category, it.codLinea) }
    }
    return if (withSelectedLines.isNotEmpty()) {
        withSelectedLines.map { it.name }.toSet()
    } else {
        setOf(categories.first().name)
    }
}

/** Copia del conjunto con [name] agregado si no estaba, o quitado si estaba. No modifica el original. */
fun toggledNames(names: Set<String>, name: String): Set<String> =
    if (name in names) names - name else names + name
