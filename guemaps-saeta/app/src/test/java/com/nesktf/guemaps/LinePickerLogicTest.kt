package com.nesktf.guemaps

import com.nesktf.guemaps.data.model.BusCategory
import com.nesktf.guemaps.data.model.BusEntry
import com.nesktf.guemaps.data.model.BusSubgroup
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.ui.map.categoryContainsLine
import com.nesktf.guemaps.ui.map.categoryLineCount
import com.nesktf.guemaps.ui.map.defaultExpandedCategoryNames
import com.nesktf.guemaps.ui.map.toggledNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests de la lógica de los acordeones por categoría del selector de líneas. */
class LinePickerLogicTest {

    // Catálogo con la misma forma que muestra la app oficial: URBANO > Corredor N > líneas,
    // y categorías con líneas directas (sin subgrupos).
    private val urbano = BusCategory(
        name = "URBANO",
        subgroups = listOf(
            BusSubgroup(
                "URBANO", "Corredor 1",
                listOf(BusEntry("101", "1A"), BusEntry("102", "1B"))
            ),
            BusSubgroup(
                "URBANO", "Corredor 5",
                listOf(
                    BusEntry("501", "5A Catolica"),
                    BusEntry("502", "5A Profesionales"),
                    BusEntry("503", "5A Samson"),
                    BusEntry("505", "5B"),
                    BusEntry("506", "5C")
                )
            )
        )
    )
    private val metropolitano = BusCategory(
        name = "METROPOLITANO",
        directLines = listOf(BusEntry("700", "Metro 1"))
    )
    private val troncales = BusCategory(
        name = "TRONCALES",
        directLines = listOf(BusEntry("800", "Troncal A"), BusEntry("801", "Troncal B")),
        subgroups = listOf(BusSubgroup("TRONCALES", "Anillo", listOf(BusEntry("810", "Anillo 1"))))
    )
    private val sumalao = BusCategory(name = "SUMALAO")
    private val trenes = BusCategory(
        name = "TRENES ARGENTINOS",
        directLines = listOf(BusEntry("900", "Tren a Campo Quijano"))
    )
    private val catalog = listOf(urbano, metropolitano, troncales, sumalao, trenes)

    private fun selected(vararg codLinea: String) =
        codLinea.map { FlatBusLine(groupPath = "x", codLinea = it, descripcion = "línea $it") }

    // ---- conteo ----

    @Test
    fun categoryLineCount_sumsSubgroupLines() {
        assertEquals(7, categoryLineCount(urbano))
    }

    @Test
    fun categoryLineCount_sumsDirectAndSubgroupLines() {
        assertEquals(3, categoryLineCount(troncales))
        assertEquals(1, categoryLineCount(metropolitano))
    }

    @Test
    fun categoryLineCount_emptyCategoryIsZero() {
        assertEquals(0, categoryLineCount(sumalao))
    }

    // ---- pertenencia ----

    @Test
    fun categoryContainsLine_findsLinesInSubgroups() {
        assertTrue(categoryContainsLine(urbano, "505"))
        assertTrue(categoryContainsLine(urbano, "101"))
    }

    @Test
    fun categoryContainsLine_findsDirectLines() {
        assertTrue(categoryContainsLine(metropolitano, "700"))
        assertTrue(categoryContainsLine(troncales, "801"))
        assertTrue(categoryContainsLine(troncales, "810"))
    }

    @Test
    fun categoryContainsLine_rejectsLinesOfOtherCategories() {
        assertFalse(categoryContainsLine(urbano, "700"))
        assertFalse(categoryContainsLine(sumalao, "700"))
        assertFalse(categoryContainsLine(metropolitano, "505"))
    }

    // ---- expansión por defecto ----

    @Test
    fun defaultExpanded_withoutSelection_opensOnlyFirstCategory() {
        assertEquals(setOf("URBANO"), defaultExpandedCategoryNames(catalog, emptyList()))
    }

    @Test
    fun defaultExpanded_opensTheCategoryOfASelectedLine() {
        assertEquals(setOf("TRONCALES"), defaultExpandedCategoryNames(catalog, selected("801")))
    }

    @Test
    fun defaultExpanded_opensEveryCategoryWithSelectedLines() {
        val result = defaultExpandedCategoryNames(catalog, selected("505", "900", "700"))
        assertEquals(setOf("URBANO", "METROPOLITANO", "TRENES ARGENTINOS"), result)
    }

    @Test
    fun defaultExpanded_doesNotDependOnSelectionOrder() {
        val a = defaultExpandedCategoryNames(catalog, selected("900", "505"))
        val b = defaultExpandedCategoryNames(catalog, selected("505", "900"))
        assertEquals(a, b)
    }

    @Test
    fun defaultExpanded_ignoresSelectedLinesMissingFromTheCatalog() {
        // Una línea restaurada que ya no figura en el catálogo no debe dejar todo cerrado
        assertEquals(setOf("URBANO"), defaultExpandedCategoryNames(catalog, selected("99999")))
    }

    @Test
    fun defaultExpanded_emptyCatalogIsEmpty() {
        assertTrue(defaultExpandedCategoryNames(emptyList(), selected("505")).isEmpty())
    }

    // ---- alternar ----

    @Test
    fun toggledNames_addsWhenAbsentAndRemovesWhenPresent() {
        val base = setOf("URBANO")
        val added = toggledNames(base, "SUMALAO")
        assertEquals(setOf("URBANO", "SUMALAO"), added)
        assertEquals(setOf("URBANO"), toggledNames(added, "SUMALAO"))
        assertEquals(emptySet<String>(), toggledNames(base, "URBANO"))
    }

    @Test
    fun toggledNames_doesNotMutateTheOriginalSet() {
        val base = setOf("URBANO", "TRONCALES")
        toggledNames(base, "URBANO")
        toggledNames(base, "SUMALAO")
        assertEquals(setOf("URBANO", "TRONCALES"), base)
    }
}
